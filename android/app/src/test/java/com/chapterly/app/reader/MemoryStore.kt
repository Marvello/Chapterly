package com.chapterly.app.reader

import kotlinx.coroutines.sync.Mutex

/** In-memory [ReaderStore] for tests (web lib/reader/testStore.ts). */
open class MemoryStore : ReaderStore {
    var library: List<LibraryNovel>? = null
    val tocs = mutableMapOf<Long, List<TocEntry>>()
    val chapters = mutableMapOf<Long, StoredChapter>()
    val outbox = mutableMapOf<Long, OutboxEntry>()
    val pins = mutableSetOf<Long>()
    var account: Account? = null
    var clean: Int? = null

    val history = mutableListOf<SyncRun>()

    override val syncLock = Mutex()
    override suspend fun runs() = history.toList()
    override suspend fun logRun(run: SyncRun) { history.add(0, run) }
    override suspend fun getLibrary() = library
    override suspend fun setLibrary(lib: List<LibraryNovel>) { library = lib }
    override suspend fun applyPosition(p: ReaderPosition) {
        library = library?.map { if (it.id != p.novelId) it else it.copy(progressChapterId = p.chapterId, progressIdx = p.idx,
            progressFraction = p.fraction, readAt = p.readAt) }
    }
    override suspend fun getToc(novelId: Long) = tocs[novelId]
    override suspend fun setToc(novelId: Long, toc: List<TocEntry>) { tocs[novelId] = toc }
    override suspend fun cachedChapterIds(novelId: Long) = chapters.values.filter { it.novelId == novelId }.map { it.id }.toSet()
    override suspend fun getChapter(id: Long) = chapters[id]
    override suspend fun putChapters(list: List<StoredChapter>) { list.forEach { chapters[it.id] = it } }
    override suspend fun deleteChapters(ids: List<Long>) { ids.forEach { chapters.remove(it) } }
    override suspend fun outbox() = outbox.values.toList()
    override suspend fun getOutbox(novelId: Long) = outbox[novelId]
    override suspend fun queue(e: OutboxEntry) { outbox[e.pos.novelId] = mergeOutbox(outbox[e.pos.novelId], e) }
    override suspend fun clearOutbox(novelId: Long, readAt: String) { if (outbox[novelId]?.readAt == readAt) outbox.remove(novelId) }
    override suspend fun pins() = pins.toSet()
    override suspend fun setPin(novelId: Long, on: Boolean) { if (on) pins += novelId else pins -= novelId }
    override suspend fun deleteNovel(novelId: Long) {
        chapters.values.removeAll { it.novelId == novelId }; tocs.remove(novelId); outbox.remove(novelId); pins -= novelId
    }
    override suspend fun getAccount() = account
    override suspend fun setAccount(a: Account) { account = a }
    override suspend fun cleanVersion() = clean
    override suspend fun resetChapters(cleanVersion: Int) { chapters.clear(); clean = cleanVersion }
}
