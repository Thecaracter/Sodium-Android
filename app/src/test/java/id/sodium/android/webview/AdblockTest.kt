package id.sodium.android.webview

import id.sodium.android.model.Service
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdblockTest {

    private val youTube = Service(id = "youtube", name = "YouTube", url = "https://www.youtube.com/", colorHex = "#FF0000")
    private val youTubeOptIn = youTube.copy(adblock = true)
    private val whatsapp = Service(id = "whatsapp", name = "WhatsApp", url = "https://web.whatsapp.com", colorHex = "#1FAA55")

    @Test
    fun youTubeHostsMatch() {
        assertTrue(Adblock.isYouTubeUrl("https://www.youtube.com/watch?v=abc"))
        assertTrue(Adblock.isYouTubeUrl("https://youtube.com/"))
        assertTrue(Adblock.isYouTubeUrl("https://music.youtube.com/"))
        assertTrue(Adblock.isYouTubeUrl("https://youtu.be/abc"))
    }

    @Test
    fun nonYouTubeHostsDoNotMatch() {
        assertFalse(Adblock.isYouTubeUrl("https://www.google.com/"))
        assertFalse(Adblock.isYouTubeUrl("https://notyoutube.com/"))
        // Suffix hole, like the desktop navigate check: a lookalike
        // domain must NOT count as YouTube.
        assertFalse(Adblock.isYouTubeUrl("https://youtube.com.evil.com/"))
        assertFalse(Adblock.isYouTubeUrl("https://www.youtube.com.evil.com/"))
        assertFalse(Adblock.isYouTubeUrl("not a url"))
        assertFalse(Adblock.isYouTubeUrl(""))
    }

    @Test
    fun shouldInjectNeedsGlobalAndPerServiceAndYouTube() {
        assertTrue(Adblock.shouldInject(true, youTubeOptIn))
        assertFalse(Adblock.shouldInject(false, youTubeOptIn))
        assertFalse(Adblock.shouldInject(true, youTube)) // per-service off
        assertFalse(Adblock.shouldInject(true, whatsapp.copy(adblock = true)))
    }

    @Test
    fun parseManifestVersion() {
        assertEquals("1.1.0", Adblock.parseManifestVersion("""{"file":"youtube.js","version":"1.1.0"}"""))
        assertEquals("1.2.3", Adblock.parseManifestVersion("""{"version" : "1.2.3"}"""))
        assertEquals(null, Adblock.parseManifestVersion(null))
        assertEquals(null, Adblock.parseManifestVersion("garbage"))
        assertEquals(null, Adblock.parseManifestVersion("""{"version":"abc"}"""))
    }

    @Test
    fun versionNewerComparesNumerically() {
        assertTrue(Adblock.versionNewer("1.2.0", "1.1.0"))
        assertTrue(Adblock.versionNewer("1.1.1", "1.1.0"))
        assertTrue(Adblock.versionNewer("2.0.0", "1.9.9"))
        assertFalse(Adblock.versionNewer("1.1.0", "1.1.0"))
        assertFalse(Adblock.versionNewer("1.0.9", "1.1.0"))
        assertFalse(Adblock.versionNewer(null, "1.1.0"))
        assertFalse(Adblock.versionNewer("1.2.0", null))
        assertFalse(Adblock.versionNewer("abc", "1.1.0"))
    }
}
