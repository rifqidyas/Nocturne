package dev.spooteer

import dev.spooteer.data.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopUpdaterTest {
    private fun release(vararg assets: String) = """{"tag_name":"v1.5.1","body":"notes","html_url":"https://github.com/x/y",
        "assets":[${assets.joinToString(",") { """{"name":"$it","size":10,"browser_download_url":"https://dl/$it"}""" }}]}"""

    @Test fun takesTheExeInstaller() {
        val r = AppUpdater.parseRelease(release("Nocturne-1.5.1.apk", "Nocturne-1.5.1.exe"))!!
        assertEquals("1.5.1", r.version)
        assertEquals("https://dl/Nocturne-1.5.1.exe", r.apkUrl)
    }

    @Test fun ignoresReleasesWithoutAWindowsInstaller() {
        assertNull(AppUpdater.parseRelease(release("Nocturne-1.5.1.apk")))
    }
}
