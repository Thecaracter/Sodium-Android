package id.sodium.android.webview

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * What a WebView download carries. The listener in [WebViewManager]
 * fills all of it: the URL alone is not enough — authenticated
 * downloads (WhatsApp Web, Instagram, Gmail attachments, …) need the
 * WebView session cookies and the desktop User-Agent, or the server
 * answers 403 / a login page instead of the file.
 */
data class WebDownload(
    val url: String,
    val fileName: String,
    val contentDisposition: String?,
    val mimeType: String?,
    val contentLength: Long,
    val userAgent: String,
    val cookie: String?,
    val referer: String?,
)

/** One in-app download job (streamed to app-private storage). */
data class DownloadRequest(
    val url: String,
    val userAgent: String,
    val cookie: String?,
    val referer: String?,
    val mimeType: String?,
    val contentLength: Long,
    val suggestedName: String,
)

sealed interface DownloadOutcome {
    data class Success(val file: File, val bytes: Long) : DownloadOutcome
    data class Failed(val reason: String) : DownloadOutcome
    data object Cancelled : DownloadOutcome
}

/**
 * In-app direct download — "narik dari link langsung".
 *
 * Service downloads used to be handed to Android's DownloadManager,
 * so every file landed in the system Downloads folder and Sodium's
 * Downloads panel only recorded it. Since 2026-12-06 (user report:
 * downloads inside the app must download by themselves, straight
 * from the link) service downloads are fetched here instead, with
 * the WebView's cookies + User-Agent, and streamed into the app
 * cache (`cacheDir/downloads/`, temporary — auto-deleted after use
 * or after 12 hours). The ONLY path that touches the
 * system Downloads folder now is the explicit "Simpan ke Unduhan"
 * action in the Downloads panel.
 *
 * The auto-update APK download is NOT this: it stays on
 * DownloadManager by design ([id.sodium.android.update.AppUpdater]).
 *
 * Rules:
 * - Only http(s) URLs; redirects are followed manually (max 5) and
 *   only to https hosts on the same domain (exact or dot-suffix) —
 *   the same suffix-hole rule as [UrlUtils].
 * - Streaming only (8 KB buffer): a large file is never held in
 *   memory. The body is written to `<name>.part` and renamed to the
 *   final name only on success; a failed / cancelled download deletes
 *   the partial file, so no half-file is ever shown as complete.
 */
object InAppDownload {

    const val MAX_REDIRECTS = 5
    const val CONNECT_TIMEOUT_MS = 30_000
    const val READ_TIMEOUT_MS = 60_000
    const val BUFFER_SIZE = 8 * 1024

    /** Headers for the direct request (cookies + UA keep the session). */
    fun buildHeaders(request: DownloadRequest): Map<String, String> {
        val headers = mutableMapOf<String, String>()
        if (request.userAgent.isNotBlank()) headers["User-Agent"] = request.userAgent
        if (!request.cookie.isNullOrBlank()) headers["Cookie"] = request.cookie
        if (!request.referer.isNullOrBlank()) headers["Referer"] = request.referer
        headers["Accept"] = "*/*"
        return headers
    }

    /** 0..1, or null while the total size is unknown. */
    fun progressFraction(downloadedBytes: Long, totalBytes: Long): Float? =
        if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null

    /**
     * File name for a download: `filename*` (RFC 5987) wins, then
     * `filename="..."`, then the URL's last path segment, then
     * `unduhan` + an extension guessed from the MIME type.
     */
    fun fileNameFromContentDisposition(
        contentDisposition: String?,
        url: String,
        mimeType: String?,
    ): String {
        val cd = contentDisposition
        if (!cd.isNullOrBlank()) {
            // filename*=UTF-8''name%20with%20spaces.ext
            val starred = Regex("""filename\*\s*=\s*[^']*''([^;\s]+)""", RegexOption.IGNORE_CASE)
                .find(cd)?.groupValues?.get(1)
            if (!starred.isNullOrBlank()) {
                return sanitiseFileName(decodeComponent(starred))
            }
            val quoted = Regex("""filename\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(cd)?.groupValues?.get(1)
                ?: Regex("""filename\s*=\s*([^;\s]+)""", RegexOption.IGNORE_CASE)
                    .find(cd)?.groupValues?.get(1)
            if (!quoted.isNullOrBlank()) return sanitiseFileName(quoted)
        }
        val segment = try {
            URL(url).path.substringAfterLast('/').substringBefore('?')
        } catch (_: Exception) {
            ""
        }
        if (segment.isNotBlank()) {
            val safe = sanitiseFileName(decodeComponent(segment))
            val ext = extensionForMime(mimeType)
            // A bare path segment ("dl") gets the MIME extension,
            // so the file still opens with the right viewer.
            return if (ext != null && '.' !in safe) "$safe.$ext" else safe
        }
        val ext = extensionForMime(mimeType)
        return if (ext != null) "unduhan.$ext" else "unduhan"
    }

    /**
     * Strips anything that could escape the downloads folder or
     * confuse a viewer: path separators, `..` (any dot sequence is
     * removed from the stem — only the final extension dot survives),
     * control characters; caps the length; never returns blank or a
     * dot-only name.
     */
    fun sanitiseFileName(name: String): String {
        val clean = name
            .replace('\\', '_').replace('/', '_')
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
            .trim()
        if (clean.isEmpty()) return "unduhan"
        val dot = clean.lastIndexOf('.')
        val ext = if (dot > 0 && clean.length - dot in 2..11 &&
            clean.substring(dot + 1).all { it.isLetterOrDigit() }
        ) {
            clean.substring(dot)
        } else {
            ""
        }
        var stem = if (ext.isNotEmpty()) clean.substring(0, dot) else clean
        stem = stem.replace(".", "").trim().trim('_', ' ')
        if (stem.isEmpty()) return "unduhan"
        val combined = stem + ext
        if (combined.length <= 100) return combined
        return stem.take((100 - ext.length).coerceAtLeast(1)) + ext
    }

    /** First free name in [dir]: `file`, `file (2)`, `file (3)`, … — never overwrites. */
    fun resolveUniqueFile(dir: File, name: String): File {
        val safe = sanitiseFileName(name)
        var candidate = File(dir, safe)
        if (!candidate.exists()) return candidate
        val dot = safe.lastIndexOf('.')
        val base = if (dot > 0) safe.substring(0, dot) else safe
        val ext = if (dot > 0) safe.substring(dot) else ""
        var n = 2
        while (true) {
            candidate = File(dir, "$base ($n)$ext")
            if (!candidate.exists()) return candidate
            n++
        }
    }

    /**
     * Is a redirect from [fromUrl] to [location] allowed? The target
     * must be https and on the same host (exact) or a subdomain of it
     * — `evil-example.com` never passes for `example.com`.
     */
    fun isAllowedRedirect(fromUrl: String, location: String): Boolean {
        return try {
            val from = URL(fromUrl)
            val to = URL(from, location) // resolves relative Location headers
            if (to.protocol != "https") return false
            val fromHost = from.host.lowercase()
            val toHost = to.host.lowercase()
            toHost == fromHost || toHost.endsWith(".$fromHost")
        } catch (_: Exception) {
            false
        }
    }

    fun extensionForMime(mimeType: String?): String? = when (mimeType?.lowercase()?.substringBefore(';')?.trim()) {
        "application/pdf" -> "pdf"
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "video/mp4" -> "mp4"
        "audio/mpeg" -> "mp3"
        "application/zip" -> "zip"
        "application/msword" -> "doc"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "application/vnd.ms-excel" -> "xls"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/vnd.ms-powerpoint" -> "ppt"
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
        "text/plain" -> "txt"
        "text/csv" -> "csv"
        "application/json" -> "json"
        "application/vnd.android.package-archive" -> "apk"
        else -> null
    }

    private fun decodeComponent(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }

    /**
     * Downloads [request] into [destDir], streaming. [onProgress] is
     * called with (downloadedBytes, totalBytes or -1). [isCancelled]
     * is polled between buffer reads. [openConnection] exists so
     * tests can inject a fake connection; production passes the
     * default (a real `HttpURLConnection`).
     */
    fun download(
        request: DownloadRequest,
        destDir: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
        openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    ): DownloadOutcome {
        val scheme = try {
            URL(request.url).protocol.lowercase()
        } catch (_: Exception) {
            return DownloadOutcome.Failed("URL tidak valid.")
        }
        if (scheme != "http" && scheme != "https") {
            return DownloadOutcome.Failed("Skema URL tidak didukung: $scheme.")
        }
        if (!destDir.exists() && !destDir.mkdirs()) {
            return DownloadOutcome.Failed("Tidak bisa membuat folder unduhan.")
        }
        val target = resolveUniqueFile(destDir, request.suggestedName)
        val partFile = File(destDir, target.name + ".part")
        return try {
            var currentUrl = request.url
            var connection: HttpURLConnection? = null
            var redirects = 0
            while (true) {
                if (isCancelled()) return DownloadOutcome.Cancelled
                connection = openConnection(URL(currentUrl)).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    for ((key, value) in buildHeaders(request)) setRequestProperty(key, value)
                }
                val status = try {
                    connection.responseCode
                } catch (e: IOException) {
                    connection.disconnect()
                    return DownloadOutcome.Failed("Tidak bisa terhubung: ${e.message ?: "kesalahan jaringan"}")
                }
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                        return DownloadOutcome.Failed("Terlalu banyak redirect.")
                    }
                    if (!isAllowedRedirect(currentUrl, location)) {
                        return DownloadOutcome.Failed("Redirect ke host lain ditolak.")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }
                if (status !in 200..299) {
                    connection.disconnect()
                    return DownloadOutcome.Failed("Server menjawab HTTP $status.")
                }
                break
            }
            val conn = connection!!
            val total = conn.contentLengthLong
            var downloaded = 0L
            try {
                conn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            if (isCancelled()) {
                                partFile.delete()
                                return DownloadOutcome.Cancelled
                            }
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, total)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (isCancelled()) {
                partFile.delete()
                return DownloadOutcome.Cancelled
            }
            if (!partFile.renameTo(target)) {
                partFile.delete()
                return DownloadOutcome.Failed("Tidak bisa menyimpan file.")
            }
            DownloadOutcome.Success(target, downloaded)
        } catch (e: IOException) {
            partFile.delete()
            DownloadOutcome.Failed("Unduhan gagal: ${e.message ?: "kesalahan jaringan"}")
        } catch (e: Exception) {
            partFile.delete()
            DownloadOutcome.Failed("Unduhan gagal: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/**
 * Cleanup rules for temporary downloads (pure logic, unit-tested).
 *
 * Downloads are TEMPORARY: they live in the app cache, never as
 * permanent storage. A file is deleted when it is older than 12
 * hours, or when it was opened/shared and auto-delete is on. The
 * file is never deleted while an external viewer may still be
 * reading it — deletion happens on the next app start (cold start),
 * when the viewer from the previous session is gone. The
 * [id.sodium.android.model.DownloadRecord] is always kept, so the
 * file can be fetched again with "Unduh lagi" (cookies are re-read
 * from the WebView cookie store at that moment, never stored).
 */
object DownloadCleanup {

    /** Cached downloads older than this are deleted on app start. */
    const val MAX_AGE_MS: Long = 12L * 60L * 60L * 1000L

    fun isExpired(timeMs: Long, nowMs: Long): Boolean =
        timeMs > 0L && nowMs - timeMs >= MAX_AGE_MS

    /**
     * Should the file for this record be deleted on app start?
     * Either it was opened and auto-delete is on, or it is too old.
     * Records with no file on disk ([hasFile] false) need no deletion.
     */
    fun shouldDelete(
        timeMs: Long,
        deleteAfterUse: Boolean,
        hasFile: Boolean,
        nowMs: Long,
    ): Boolean = hasFile && (deleteAfterUse || isExpired(timeMs, nowMs))

    /** Total bytes actually on disk for finished downloads (panel total). */
    fun cachedBytes(records: List<id.sodium.android.model.DownloadRecord>): Long =
        records.filter { it.localPath != null && it.isDone }
            .sumOf { it.sizeBytes.coerceAtLeast(0L) }
}
