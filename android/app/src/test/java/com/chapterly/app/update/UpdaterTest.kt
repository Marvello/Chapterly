package com.chapterly.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdaterTest {
    private val ep = "https://zealot.example"
    private fun release(code: String, url: String = "$ep/download/$code", app: String = "com.chapterly.app") =
        """{"bundle_id":"$app","version":46,"release_version":"0.$code.0","build_version":"$code","install_url":"$url","text_changelog":"- notes"}"""
    private fun parse(vararg releases: String, current: Int = 2) =
        parseLatest("""{"app_name":"x","releases":[${releases.joinToString()}]}""", "com.chapterly.app", current, ep)

    @Test fun picksTheNewestNewerRelease() =
        assertEquals(UpdateInfo("0.4.0", 4, "- notes", "$ep/download/4"), parse(release("3"), release("4"), release("1")))

    @Test fun ignoresWhatItMustNotInstall() {
        assertNull(parse())
        assertNull("same version", parse(release("2")))
        assertNull("another app", parse(release("9", app = "com.chapterly.app.beta")))
        assertNull("no build number", parse(release("x")))
        for (url in listOf("http://zealot.example/x", "https://evil.example/x", "https://zealot.example.evil.io/x", "https://zealot.example:8443/x", ""))
            assertNull(url, parse(release("9", url = url)))
        assertNull(parseLatest("""{"releases":[${release("9")}]}""", "com.chapterly.app", 1, ""))
    }
}
