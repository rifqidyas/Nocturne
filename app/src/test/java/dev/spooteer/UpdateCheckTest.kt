package dev.spooteer

import dev.spooteer.data.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    // Shape of GitHub's GET /repos/{owner}/{repo}/releases/latest (trimmed).
    private val release = """
        {
          "html_url": "https://github.com/rifqidyas/Nocturne/releases/tag/v1.2.0",
          "tag_name": "v1.2.0",
          "name": "Nocturne 1.2.0",
          "prerelease": false,
          "body": "### Fitur\n- **Baru**: sesuatu\n\n\n> catatan `kode`",
          "assets": [
            {"name": "checksums.txt", "size": 120, "browser_download_url": "https://example.invalid/checksums.txt"},
            {"name": "Nocturne-1.2.0.apk", "size": 17100900,
             "browser_download_url": "https://github.com/rifqidyas/Nocturne/releases/download/v1.2.0/Nocturne-1.2.0.apk"}
          ]
        }
    """.trimIndent()

    @Test fun parsesTagAndPicksTheApkAsset() {
        val r = AppUpdater.parseRelease(release)!!
        assertEquals("1.2.0", r.version)
        assertEquals(17100900L, r.apkSize)
        assertTrue(r.apkUrl.endsWith("/Nocturne-1.2.0.apk"))
        assertTrue(r.pageUrl.endsWith("/v1.2.0"))
    }

    @Test fun releaseWithoutApkIsIgnored() {
        assertNull(AppUpdater.parseRelease("""{"tag_name":"v2.0.0","assets":[{"name":"notes.txt","browser_download_url":"x"}]}"""))
    }

    @Test fun comparesVersionsNumerically() {
        assertTrue(AppUpdater.isNewer("1.1.0", "1.0.0"))
        assertTrue(AppUpdater.isNewer("1.10.0", "1.9.9"))
        assertTrue(AppUpdater.isNewer("2.0", "1.9.9"))
        assertTrue(AppUpdater.isNewer("v1.0.1", "1.0.0"))
        assertFalse(AppUpdater.isNewer("1.0.0", "1.0.0"))
        assertFalse(AppUpdater.isNewer("1.0", "1.0.0"))
        assertFalse(AppUpdater.isNewer("1.0.0", "1.1.0"))
        assertFalse(AppUpdater.isNewer("1.1.0-beta", "1.1.0"))
    }

    @Test fun notesBecomePlainText() {
        assertEquals("Fitur\n- Baru: sesuatu\n\ncatatan kode", AppUpdater.plainNotes(AppUpdater.parseRelease(release)!!.notes))
    }
}
