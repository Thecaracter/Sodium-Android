package id.sodium.android.webview

import id.sodium.android.model.Service
import java.net.URI

/**
 * YouTube Adblock for Android — a port of Sodium desktop's adblock
 * (`adblock/youtube.js` v1.1.0, `adblock/manifest.json`).
 *
 * Desktop behaviour, kept:
 * - The script hides ad slots with CSS and, for in-stream ads, plays
 *   the ad muted at 16x speed (clicking Skip the moment it appears)
 *   until the break ends, then restores the video's own speed/mute.
 * - It only ever runs on youtube.com hosts — Android checks here
 *   ([isYouTubeUrl]) and the script checks again itself.
 * - The script is updated independently of app releases: Sodium
 *   periodically downloads the newest version (manifest + script)
 *   from the repo; the bundled copy is the fallback.
 * - Best-effort by design, not 100%: some YouTube ads are served
 *   from the same domains as the video, and YouTube actively detects
 *   blockers. Never claim otherwise in UI or release notes.
 *
 * Android differences from desktop (honest):
 * - Desktop injects via Rust/WebView2 at webview creation; Android
 *   injects via `WebView.evaluateJavascript` in `onPageFinished`
 *   (and again when the toggle flips). YouTube is a SPA, so the
 *   script's own MutationObserver + 500ms interval covers later
 *   navigations inside the app.
 * - Desktop's global toggle defaults ON (`sodium.ytAdblock !== "0"`);
 *   Android keeps the global default ON too, but a service must also
 *   opt in per service ([Service.adblock], default off) — YouTube
 *   login/playback is fragile, so adblock is never silently on for
 *   a service the user did not enable it on.
 *
 * Pure Kotlin, no Android imports — unit-testable on the JVM.
 */
object Adblock {

    /** Bundled script version (mirrors `adblock/manifest.json`). */
    const val VERSION = "1.1.0"

    const val MANIFEST_URL =
        "https://raw.githubusercontent.com/Thecaracter/Sodium-Android/main/adblock/manifest.json"
    const val SCRIPT_URL =
        "https://raw.githubusercontent.com/Thecaracter/Sodium-Android/main/adblock/youtube.js"

    fun isYouTubeUrl(url: String): Boolean {
        val host = try {
            URI(url).host?.lowercase()
        } catch (_: Exception) {
            null
        } ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtu.be" || host.endsWith(".youtu.be")
    }

    fun isYouTubeService(service: Service): Boolean = isYouTubeUrl(service.url)

    /**
     * Effective decision: inject only when the global switch is on,
     * the service opted in, and the service is a YouTube service.
     */
    fun shouldInject(globalEnabled: Boolean, service: Service): Boolean =
        globalEnabled && service.adblock && isYouTubeService(service)

    /** Parse `{"file":"youtube.js","version":"1.1.0"}` — null when unparseable. */
    fun parseManifestVersion(json: String?): String? {
        if (json.isNullOrBlank()) return null
        val regex = Regex("\"version\"\\s*:\\s*\"([0-9]+(?:\\.[0-9]+)*)\"")
        return regex.find(json)?.groupValues?.get(1)
    }

    /** "1.2.0" is newer than "1.1.0"; equal / older / unparsable -> false. */
    fun versionNewer(latest: String?, current: String?): Boolean {
        if (latest.isNullOrBlank() || current.isNullOrBlank()) return false
        val l = latest.split(".").map { it.toIntOrNull() ?: return false }
        val c = current.split(".").map { it.toIntOrNull() ?: return false }
        for (i in 0 until maxOf(l.size, c.size)) {
            val lv = l.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (lv != cv) return lv > cv
        }
        return false
    }
}
