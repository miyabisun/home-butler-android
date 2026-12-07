package dev.miyabisun.homebutler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterLogicTest {

    @Test
    fun semverComparisonWorks() {
        assertTrue(AppUpdaterLogic.isNewerVersion("0.1.0", "0.1.1"))
        assertTrue(AppUpdaterLogic.isNewerVersion("0.1.0", "v0.2.0"))
        assertFalse(AppUpdaterLogic.isNewerVersion("0.1.0", "0.1.0"))
        assertFalse(AppUpdaterLogic.isNewerVersion("0.2.0", "0.1.9"))
    }

    @Test
    fun parseLatestReleaseAndChecksum() {
        val json = """
            {
              "tag_name": "v0.1.2",
              "draft": false,
              "prerelease": false,
              "body": "Release notes",
              "assets": [
                {
                  "name": "home-butler-android-v0.1.2.apk",
                  "browser_download_url": "https://example.com/home-butler-android-v0.1.2.apk",
                  "size": 4194304
                },
                {
                  "name": "SHA256SUMS",
                  "browser_download_url": "https://example.com/SHA256SUMS",
                  "size": 128
                }
              ]
            }
        """.trimIndent()
        val info = AppUpdaterLogic.parseLatestRelease(json)
        assertNotNull(info)
        assertEquals("0.1.2", info!!.version)
        assertEquals("home-butler-android-v0.1.2.apk", info.apkName)

        val hash = "a".repeat(64)
        assertEquals(hash, AppUpdaterLogic.parseChecksumFor("$hash  home-butler-android-v0.1.2.apk\n", info.apkName))
    }
}
