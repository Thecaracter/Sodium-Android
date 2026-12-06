package id.sodium.android.update

import id.sodium.android.agent.Json

/**
 * In-app auto-update (v0.2.0): the app is distributed as a debug APK
 * from GitHub Releases, not from the Play Store, so Play in-app
 * updates (AppUpdateManager) do NOT apply yet — that is the gap for
 * when the app lands on Play. Instead this module checks the GitHub
 * Releases API, downloads the latest `app-debug.apk` with
 * DownloadManager, verifies it, and hands it to the system
 * installer. Updating never uninstalls and never wipes data — that
 * is the whole point of the feature.
 *
 * Pure Kotlin (no Android imports) so it is unit-testable on the JVM.
 * The Android parts (DownloadManager, FileProvider, installer
 * intent) live in [AppUpdater].
 */
object AppUpdate {

    const val RELEASES_API_URL =
        "https://api.github.com/repos/Thecaracter/Sodium-Android/releases"
    const val RELEASES_PAGE_URL =
        "https://github.com/Thecaracter/Sodium-Android/releases"
    const val APK_ASSET_NAME = "app-debug.apk"
    const val APP_PACKAGE_NAME = "id.sodium.android"

    /** Automatic checks run at most once a day, on app start. */
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    // --- Semantic version ---

    /**
     * Minimal semver: numeric dot segments, optional `-prerelease`.
     * Build metadata (`+...`) is ignored. A release is newer than
     * any prerelease of the same core version; two prereleases
     * compare identifier by identifier (numeric < alphanumeric,
     * numeric numerically, alphanumeric lexically).
     */
    data class SemVer(
        val segments: List<Int>,
        val prerelease: String?,
    ) : Comparable<SemVer> {

        override fun compareTo(other: SemVer): Int {
            val length = maxOf(segments.size, other.segments.size)
            for (i in 0 until length) {
                val a = segments.getOrElse(i) { 0 }
                val b = other.segments.getOrElse(i) { 0 }
                if (a != b) return a.compareTo(b)
            }
            // Same core: release > prerelease.
            if (prerelease == null && other.prerelease == null) return 0
            if (prerelease == null) return 1
            if (other.prerelease == null) return -1
            val aParts = prerelease.split(".")
            val bParts = other.prerelease.split(".")
            for (i in 0 until maxOf(aParts.size, bParts.size)) {
                val a = aParts.getOrNull(i) ?: return -1
                val b = bParts.getOrNull(i) ?: return 1
                if (a == b) continue
                val aNum = a.toIntOrNull()
                val bNum = b.toIntOrNull()
                return when {
                    aNum != null && bNum != null -> aNum.compareTo(bNum)
                    aNum != null -> -1 // numeric < alphanumeric
                    bNum != null -> 1
                    else -> a.compareTo(b)
                }
            }
            return 0
        }

        companion object {
            /** "v0.2.0", "0.2.0", "v0.2.0-beta.1" — null when unparsable. */
            fun parse(raw: String?): SemVer? {
                if (raw.isNullOrBlank()) return null
                var text = raw.trim().removePrefix("v").removePrefix("V")
                text = text.substringBefore("+") // build metadata
                val core = text.substringBefore("-")
                val pre = if ("-" in text) text.substringAfter("-") else null
                if (pre != null && pre.isBlank()) return null
                val segments = core.split(".").map { it.toIntOrNull() ?: return null }
                if (segments.isEmpty()) return null
                return SemVer(segments, pre)
            }
        }
    }

    /** True when [latest] is strictly newer than [current]. */
    fun isNewer(latest: String?, current: String?): Boolean {
        val l = SemVer.parse(latest) ?: return false
        val c = SemVer.parse(current) ?: return false
        return l > c
    }

    // --- GitHub Releases ---

    data class ReleaseInfo(
        val tag: String,
        val name: String,
        val publishedAt: String,
        val body: String,
        val apkUrl: String,
        val apkSize: Long,
    ) {
        /** Display version without the leading "v" ("0.2.0"). */
        val displayVersion: String get() = tag.trim().removePrefix("v").removePrefix("V")
    }

    /**
     * Parse the Releases API array. Prereleases are INCLUDED — v0.1.0
     * shipped as a prerelease, so filtering them out would hide real
     * updates. Releases without an `app-debug.apk` asset are skipped
     * (the caller reports "rilis ini tidak ada APK" instead).
     */
    fun parseReleases(json: String): List<ReleaseInfo> {
        val parsed = try {
            Json.parse(json)
        } catch (_: Exception) {
            return emptyList()
        }
        val out = ArrayList<ReleaseInfo>()
        for (item in Json.arr(parsed)) {
            val obj = Json.obj(item)
            val tag = Json.str(obj["tag_name"]) ?: continue
            var apkUrl: String? = null
            var apkSize = 0L
            for (asset in Json.arr(obj["assets"])) {
                val assetObj = Json.obj(asset)
                if (Json.str(assetObj["name"]) == APK_ASSET_NAME) {
                    apkUrl = Json.str(assetObj["browser_download_url"])
                    apkSize = Json.num(assetObj["size"]) ?: 0L
                    break
                }
            }
            if (apkUrl.isNullOrBlank()) continue
            out.add(
                ReleaseInfo(
                    tag = tag,
                    name = Json.str(obj["name"]) ?: tag,
                    publishedAt = Json.str(obj["published_at"]) ?: "",
                    body = Json.str(obj["body"]) ?: "",
                    apkUrl = apkUrl,
                    apkSize = apkSize,
                ),
            )
        }
        return out
    }

    /** The newest release (by semver) that has an APK asset, or null. */
    fun latestRelease(json: String): ReleaseInfo? =
        parseReleases(json).maxByOrNull { SemVer.parse(it.tag) ?: SemVer(listOf(0), null) }

    // --- Download safety ---

    /**
     * Only GitHub hosts for this repo may serve the APK. Asset URLs
     * come as `github.com/.../releases/download/...` or
     * `objects.githubusercontent.com/...`. Anything else (a lookalike
     * host, http, or another repo's path) is rejected.
     */
    fun isAllowedDownloadUrl(url: String): Boolean {
        val uri = try {
            java.net.URI(url)
        } catch (_: Exception) {
            return false
        }
        if (uri.scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        return when {
            host == "objects.githubusercontent.com" ||
                host.endsWith(".objects.githubusercontent.com") -> true
            host == "github.com" ->
                uri.path.startsWith("/Thecaracter/Sodium-Android/releases/download/")
            else -> false
        }
    }

    /** Auto-check is due when enabled and the last check is 24h+ old (or never). */
    fun shouldAutoCheck(autoEnabled: Boolean, lastCheckMs: Long, nowMs: Long): Boolean {
        if (!autoEnabled) return false
        if (lastCheckMs <= 0L) return true
        // Clock moved backwards: treat as due rather than waiting forever.
        if (nowMs < lastCheckMs) return true
        return nowMs - lastCheckMs >= AUTO_CHECK_INTERVAL_MS
    }
}
