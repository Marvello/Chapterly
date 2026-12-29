package com.chapterly.app.data

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyStoreException
import javax.crypto.KeyGenerator

// The Keystore itself needs a phone; the key is injected here.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CookieVaultTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("vault", 0)
    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val key = newKey()
    private val cookies = setOf("https://a.io/\tauthjs.session-token=secret; path=/", "https://a.io/\tchapterly-uid=7")

    @Test fun roundTripsWithoutPlainText() {
        CookieVault(prefs) { key }.save(cookies)
        assertFalse(prefs.all.toString().contains("secret"))
        assertEquals(cookies, CookieVault(prefs) { key }.load())
        CookieVault(prefs) { key }.save(emptySet())
        assertTrue(CookieVault(prefs) { key }.load().isEmpty())
    }

    @Test fun migratesPlainCookiesOnce() {
        prefs.edit { putStringSet("cookies", cookies) }
        assertEquals(cookies, CookieVault(prefs) { key }.load())
        assertFalse(prefs.all.toString().contains("secret"))
        assertEquals(cookies, CookieVault(prefs) { key }.load())
    }

    @Test fun lostKeyMeansSignedOutAndABrokenKeystoreNeverSavesInClear() {
        CookieVault(prefs) { key }.save(cookies)
        assertTrue(CookieVault(prefs) { newKey() }.load().isEmpty())
        val broken = CookieVault(prefs) { throw KeyStoreException() }
        broken.save(cookies)
        assertTrue(broken.load().isEmpty())
        assertFalse(prefs.all.toString().contains("secret"))
    }
}
