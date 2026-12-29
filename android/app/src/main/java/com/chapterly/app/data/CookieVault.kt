package com.chapterly.app.data

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The saved session cookies, AES-256-GCM encrypted with a key that never leaves the Android Keystore. Anything
 * unreadable (key lost, corrupt) counts as signed out; if encrypting fails, the cookies stay in memory only.
 */
class CookieVault(private val prefs: SharedPreferences, key: () -> SecretKey = ::keystoreKey) {
    private val key by lazy(key)

    fun load(): Set<String> {
        prefs.getStringSet(PLAIN, null)?.toSet()?.let { old -> // builds before 2026-12-29 saved them in clear
            save(old)
            prefs.edit { remove(PLAIN) }
            return old
        }
        val stored = prefs.getString(ENCRYPTED, null) ?: return emptySet()
        return try {
            val b = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, b, 0, IV)) }
            String(cipher.doFinal(b, IV, b.size - IV)).split('\n').filter { it.isNotEmpty() }.toSet()
        } catch (e: Exception) { // Keystore failures are partly unchecked (ProviderException)
            Log.w("CookieVault", "saved session unreadable: ${e.javaClass.simpleName}")
            emptySet()
        }
    }

    fun save(cookies: Set<String>) {
        val value = try {
            val cipher = Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, key) }
            Base64.encodeToString(cipher.iv + cipher.doFinal(cookies.joinToString("\n").toByteArray()), Base64.NO_WRAP)
        } catch (e: Exception) {
            Log.w("CookieVault", "session not saved: ${e.javaClass.simpleName}")
            null
        }
        prefs.edit { putString(ENCRYPTED, value) } // null removes the old one
    }

    private companion object {
        const val PLAIN = "cookies"
        const val ENCRYPTED = "cookies_encrypted"
        const val AES = "AES/GCM/NoPadding"
        const val IV = 12
    }
}

private fun keystoreKey(): SecretKey {
    val alias = "chapterly_session"
    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null)?.let { return it as SecretKey }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
    }.generateKey()
}
