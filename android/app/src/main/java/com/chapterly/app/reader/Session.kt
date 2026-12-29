package com.chapterly.app.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * A signed-in user's reader: the phone's store, the server API, and the sync loop (web lib/reader/client.ts +
 * ReaderApp). `rev` bumps after every sync and on leaving the reader, so screens re-read the store.
 */
class Session(
    val store: ReaderStore,
    val api: ReaderApi,
    parent: CoroutineScope,
    private val uid: () -> Long?,
    private val onSignedOut: () -> Unit,
) {
    // Own job: sign-out cancels it before wiping the store, so no sync writes the old user's data into a new DB.
    private val job = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(parent.coroutineContext + job)

    private val _rev = MutableStateFlow(0)
    val rev: StateFlow<Int> = _rev.asStateFlow()

    /** The server answered the last sync (a self-hosted server can be down while the phone is online). */
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val lock = Mutex()
    private var queued: Boolean? = null // a follow-up run is wanted; true = full

    fun bump() { _rev.value++ }

    /** One sync at a time; calls during a run share one follow-up run (full if any wanted full). */
    fun sync(flushOnly: Boolean = false) {
        if (lock.isLocked) {
            queued = (queued ?: false) || !flushOnly
            return
        }
        scope.launch { lock.withLock { runLoop(full = !flushOnly) } }
    }

    /** Waits for a full sync (pull-to-refresh, after a manage action); also runs what was asked for meanwhile. */
    suspend fun syncNow() = lock.withLock { runLoop(full = true) }

    // All on the main thread: no suspension between the `queued` check and the unlock, so no request is lost.
    private suspend fun runLoop(full: Boolean) {
        var f = full
        while (true) {
            runOnce(!f)
            f = queued ?: break
            queued = null
        }
    }

    /** Stops syncing and waits for a running pass to end (before the store is wiped). */
    suspend fun stop() = job.cancelAndJoin()

    /** Leaving the signed-in screens: stop without waiting. */
    fun close() = job.cancel()

    private suspend fun runOnce(flushOnly: Boolean) {
        try {
            val r = if (flushOnly) syncOnce(store, api, flushOnly = true) else loggedSync(store, api, background = false)
            if (stampUnsent()) syncOnce(store, api, flushOnly = true) // the library call just set the uid cookie
            _online.value = true
            _notice.value = when {
                r.storageFull -> "Phone storage is full, so downloading stopped."
                r.progressError != null -> "Reading progress couldn't be saved to the server (${r.progressError}); it will retry."
                else -> null
            }
        } catch (e: AuthException) {
            onSignedOut()
            return
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val down = unreachable(e)
            _online.value = !down
            _notice.value = if (down) null else "Sync failed; it will retry when you come back."
        }
        bump()
    }

    /** Progress queued before the uid was known (first open after sign-in) gets it now; true if any did. */
    private suspend fun stampUnsent(): Boolean {
        val uid = uid() ?: return false
        val unstamped = store.outbox().filter { it.uid == null }
        unstamped.forEach { store.queue(it.copy(uid = uid)) }
        return unstamped.isNotEmpty()
    }

    /** Queue a reading position (stamped with the signed-in user, as the server refuses anyone else's). */
    suspend fun queue(pos: Position, force: Boolean) =
        store.queue(OutboxEntry(pos, Instant.now().toString(), force, uid()))

    suspend fun library() = localLibrary(store)

    /** Work that must outlive the screen that started it (saving the spot when the reader closes). */
    fun launch(block: suspend () -> Unit) { scope.launch { block() } }
}
