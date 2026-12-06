package id.sodium.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {

    // --- SemVer ---

    @Test
    fun semverNewer() {
        assertTrue(AppUpdate.isNewer("0.2.0", "0.1.0"))
        assertTrue(AppUpdate.isNewer("v0.2.0", "0.1.0"))
        assertTrue(AppUpdate.isNewer("0.10.0", "0.2.0"))
        assertTrue(AppUpdate.isNewer("1.0.0", "0.2.0"))
        assertTrue(AppUpdate.isNewer("0.2.1", "0.2.0"))
    }

    @Test
    fun semverNotNewer() {
        assertFalse(AppUpdate.isNewer("0.1.0", "0.2.0"))
        assertFalse(AppUpdate.isNewer("0.2.0", "0.2.0"))
        assertFalse(AppUpdate.isNewer("v0.2.0", "v0.2.0"))
        assertFalse(AppUpdate.isNewer("0.2.0", "1.0.0"))
        // Task's example: 1.0.0 is NOT older than 0.2.0.
        assertFalse(AppUpdate.isNewer("0.2.0", "1.0.0"))
    }

    @Test
    fun semverPrereleaseIsOlderThanRelease() {
        assertTrue(AppUpdate.isNewer("0.2.0", "0.2.0-beta.1"))
        assertFalse(AppUpdate.isNewer("0.2.0-beta.1", "0.2.0"))
        assertTrue(AppUpdate.isNewer("0.2.0-beta.2", "0.2.0-beta.1"))
        assertTrue(AppUpdate.isNewer("0.2.0-beta.10", "0.2.0-beta.2"))
        assertTrue(AppUpdate.isNewer("0.2.0-rc.1", "0.2.0-beta.9"))
    }

    @Test
    fun semverUnparsableIsNeverNewer() {
        assertFalse(AppUpdate.isNewer(null, "0.1.0"))
        assertFalse(AppUpdate.isNewer("garbage", "0.1.0"))
        assertFalse(AppUpdate.isNewer("0.2.0", null))
        assertFalse(AppUpdate.isNewer("0.2.0", "garbage"))
        assertNull(AppUpdate.SemVer.parse(""))
        assertNull(AppUpdate.SemVer.parse("v"))
        assertNull(AppUpdate.SemVer.parse("0.2.x"))
    }

    @Test
    fun semverBuildMetadataIgnored() {
        assertFalse(AppUpdate.isNewer("0.2.0+build.1", "0.2.0"))
        assertTrue(AppUpdate.isNewer("0.2.0+build.1", "0.1.0"))
    }

    // --- Release parsing ---

    private val releasesJson = """
        [
          {"tag_name":"v0.1.0","name":"v0.1.0","prerelease":true,
           "published_at":"2026-12-04T09:44:09Z","body":"first",
           "assets":[{"name":"app-debug.apk",
             "browser_download_url":"https://github.com/Thecaracter/Sodium-Android/releases/download/v0.1.0/app-debug.apk",
             "size":18217772}]},
          {"tag_name":"v0.2.0","name":"v0.2.0","prerelease":true,
           "published_at":"2026-12-06T00:00:00Z","body":"second",
           "assets":[{"name":"app-debug.apk",
             "browser_download_url":"https://github.com/Thecaracter/Sodium-Android/releases/download/v0.2.0/app-debug.apk",
             "size":18547683}]},
          {"tag_name":"v0.3.0","name":"v0.3.0","prerelease":false,
           "published_at":"2026-12-07T00:00:00Z","body":"no apk here",
           "assets":[{"name":"notes.txt",
             "browser_download_url":"https://example.com/notes.txt","size":10}]}
        ]
    """.trimIndent()

    @Test
    fun parseReleasesIncludesPrereleasesSkipsNoApk() {
        val releases = AppUpdate.parseReleases(releasesJson)
        assertEquals(listOf("v0.1.0", "v0.2.0"), releases.map { it.tag })
        val v020 = releases[1]
        assertEquals("v0.2.0", v020.name)
        assertEquals("2026-12-06T00:00:00Z", v020.publishedAt)
        assertEquals(18547683L, v020.apkSize)
        assertEquals("0.2.0", v020.displayVersion)
    }

    @Test
    fun latestReleasePicksHighestSemverNotFirstInList() {
        val shuffled = """
            [
              {"tag_name":"v0.10.0","published_at":"2026-12-08T00:00:00Z",
               "assets":[{"name":"app-debug.apk",
                 "browser_download_url":"https://github.com/Thecaracter/Sodium-Android/releases/download/v0.10.0/app-debug.apk",
                 "size":19000000}]},
              {"tag_name":"v0.2.0","published_at":"2026-12-06T00:00:00Z",
               "assets":[{"name":"app-debug.apk",
                 "browser_download_url":"https://github.com/Thecaracter/Sodium-Android/releases/download/v0.2.0/app-debug.apk",
                 "size":18547683}]}
            ]
        """.trimIndent()
        assertEquals("v0.10.0", AppUpdate.latestRelease(shuffled)?.tag)
        assertEquals("v0.2.0", AppUpdate.latestRelease(releasesJson)?.tag)
    }

    @Test
    fun parseReleasesHandlesGarbage() {
        assertTrue(AppUpdate.parseReleases("").isEmpty())
        assertTrue(AppUpdate.parseReleases("not json").isEmpty())
        assertTrue(AppUpdate.parseReleases("[]").isEmpty())
        assertNull(AppUpdate.latestRelease("[]"))
    }

    // --- Download URL allowlist ---

    @Test
    fun allowedDownloadUrls() {
        assertTrue(
            AppUpdate.isAllowedDownloadUrl(
                "https://github.com/Thecaracter/Sodium-Android/releases/download/v0.2.0/app-debug.apk",
            ),
        )
        assertTrue(
            AppUpdate.isAllowedDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/abc/app-debug.apk",
            ),
        )
    }

    @Test
    fun rejectedDownloadUrls() {
        // Lookalike hosts and other repos must never serve the APK.
        assertFalse(AppUpdate.isAllowedDownloadUrl("https://github.com.evil.com/Thecaracter/Sodium-Android/releases/download/v0.2.0/app-debug.apk"))
        assertFalse(AppUpdate.isAllowedDownloadUrl("https://evilgithub.com/Thecaracter/Sodium-Android/releases/download/v0.2.0/app-debug.apk"))
        assertFalse(AppUpdate.isAllowedDownloadUrl("https://github.com/Other/Repo/releases/download/v1.0/app-debug.apk"))
        assertFalse(AppUpdate.isAllowedDownloadUrl("http://github.com/Thecaracter/Sodium-Android/releases/download/v0.2.0/app-debug.apk"))
        assertFalse(AppUpdate.isAllowedDownloadUrl("https://example.com/app-debug.apk"))
        assertFalse(AppUpdate.isAllowedDownloadUrl("not a url"))
        assertFalse(AppUpdate.isAllowedDownloadUrl(""))
    }

    // --- Auto-check schedule ---

    @Test
    fun shouldAutoCheck() {
        val hour = 60L * 60L * 1000L
        val now = 1_700_000_000_000L
        assertTrue(AppUpdate.shouldAutoCheck(true, 0L, now))
        assertTrue(AppUpdate.shouldAutoCheck(true, now - 25 * hour, now))
        assertFalse(AppUpdate.shouldAutoCheck(true, now - 1 * hour, now))
        assertFalse(AppUpdate.shouldAutoCheck(false, 0L, now))
        assertFalse(AppUpdate.shouldAutoCheck(false, now - 25 * hour, now))
        // Clock moved backwards: due, rather than waiting forever.
        assertTrue(AppUpdate.shouldAutoCheck(true, now + hour, now))
    }
}
