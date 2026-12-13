package com.together.music

import com.together.music.update.isRemoteVersionNewer
import com.together.music.update.normalizeVersionParts
import com.together.music.update.parseLatestReleaseJson
import com.together.music.update.parseReleaseTagFromRedirectUrl
import org.junit.Assert.*
import org.junit.Test

class AppUpdaterTest {
    @Test fun semverComparisonDetectsNewerGitHubTags() {
        assertEquals(listOf(1, 0, 1), normalizeVersionParts("v1.0.1"))
        assertEquals(listOf(0, 1, 0), normalizeVersionParts("0.1.0-demo"))

        assertTrue(isRemoteVersionNewer("1.0.0", "v1.0.1"))
        assertTrue(isRemoteVersionNewer("1.0.1", "v1.0.10"))
        assertTrue(isRemoteVersionNewer("0.1.0-demo", "v1.0.1"))
        assertFalse(isRemoteVersionNewer("1.0.1", "v1.0.1"))
        assertFalse(isRemoteVersionNewer("1.2.0", "v1.0.9"))
    }

    @Test fun parsesGitHubLatestReleaseAndPrefersTogetherApk() {
        val json = """
            {
              "tag_name": "v1.0.2",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/Tamizharuvi2006/TOGETHER/releases/tag/v1.0.2",
              "body": "Bug fixes and improvements",
              "assets": [
                {
                  "name": "other-debug.apk",
                  "size": 123456,
                  "browser_download_url": "https://github.com/Tamizharuvi2006/TOGETHER/releases/download/v1.0.2/other-debug.apk"
                },
                {
                  "name": "TOGETHER.apk",
                  "size": 34577885,
                  "browser_download_url": "https://github.com/Tamizharuvi2006/TOGETHER/releases/download/v1.0.2/TOGETHER.apk"
                }
              ]
            }
        """.trimIndent()

        val release = parseLatestReleaseJson(json, "1.0.1")
        assertNotNull(release)
        assertEquals("1.0.2", release!!.versionName)
        assertEquals("v1.0.2", release.tagName)
        assertEquals("TOGETHER.apk", release.apkUrl.substringAfterLast('/'))
        assertEquals(34577885L, release.apkSizeBytes)

        assertNull(parseLatestReleaseJson(json, "1.0.2"))
        assertNull(parseLatestReleaseJson(json.replace("\"draft\": false", "\"draft\": true"), "1.0.0"))
        assertNull(parseLatestReleaseJson(json.replace("TOGETHER.apk", "notes.txt").replace("other-debug.apk", "readme.md"), "1.0.0"))

        assertEquals(
            "v1.0.2",
            parseReleaseTagFromRedirectUrl("https://github.com/Tamizharuvi2006/TOGETHER/releases/tag/v1.0.2")
        )
        assertNull(parseReleaseTagFromRedirectUrl("https://github.com/Tamizharuvi2006/TOGETHER/releases"))
    }
}
