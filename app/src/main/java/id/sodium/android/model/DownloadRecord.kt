package id.sodium.android.model

/**
 * One recorded download. Since 2026-12-06 service downloads are
 * fetched by the app itself ([id.sodium.android.webview.InAppDownload])
 * straight from the link, with the WebView's cookies + User-Agent,
 * and stored TEMPORARILY in the app cache (`cacheDir/downloads/`) —
 * they are not permanent storage. A file is deleted automatically
 * after it has been opened (on the next app start — never while an
 * external viewer may still be reading it) or when it is older than
 * 12 hours; the record is always kept, so the file can be fetched
 * again with "Unduh lagi". They never go through Android's
 * DownloadManager or the system Downloads folder. The only path
 * that touches the system Downloads folder now is the explicit
 * "Simpan ke Unduhan" action in the Downloads panel.
 * (The auto-update APK download still uses DownloadManager by design.)
 * Pure Kotlin JSON, same hand-rolled shape as [ServiceJson].
 */
data class DownloadRecord(
    val id: String,
    val fileName: String,
    val url: String,
    val timeMs: Long,
    val status: String = "Mengunduh",
    val mimeType: String? = null,
    /** Total size in bytes, or -1 when the server did not say. */
    val sizeBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    /** Absolute path in app cache, once finished (null when not on disk). */
    val localPath: String? = null,
    val error: String? = null,
    /**
     * Delete this file on the next app start (set when the user opens
     * or shares it and auto-delete is ON). The file is never deleted
     * while an external viewer may still be reading it — the next
     * cold start is the safe point. The record itself is kept, so the
     * file can always be fetched again with "Unduh lagi".
     */
    val deleteAfterUse: Boolean = false,
) {
    /** 0..1 while downloading, or null when the total size is unknown. */
    val progress: Float?
        get() = if (sizeBytes > 0) (downloadedBytes.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f) else null
    val isDownloading: Boolean get() = status == "Mengunduh"
    val isDone: Boolean get() = status == "Selesai"
}

object DownloadJson {

    fun encode(records: List<DownloadRecord>): String {
        val sb = StringBuilder("[")
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append("{\"id\":").append(quote(r.id))
            sb.append(",\"file\":").append(quote(r.fileName))
            sb.append(",\"url\":").append(quote(r.url))
            sb.append(",\"time\":").append(r.timeMs)
            sb.append(",\"status\":").append(quote(r.status))
            sb.append(",\"mime\":").append(quote(r.mimeType ?: ""))
            sb.append(",\"size\":").append(r.sizeBytes)
            sb.append(",\"downloaded\":").append(r.downloadedBytes)
            sb.append(",\"path\":").append(quote(r.localPath ?: ""))
            sb.append(",\"error\":").append(quote(r.error ?: ""))
            sb.append(",\"delAfterUse\":").append(if (r.deleteAfterUse) "true" else "false")
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decode(json: String?): List<DownloadRecord> {
        if (json.isNullOrBlank()) return emptyList()
        val out = mutableListOf<DownloadRecord>()
        for (match in Regex("""\{[^{}]*\}""").findAll(json)) {
            val body = match.value
            val id = stringField(body, "id") ?: continue
            val file = stringField(body, "file") ?: continue
            val url = stringField(body, "url") ?: ""
            val time = Regex("\"time\"\\s*:\\s*([0-9]+)").find(body)
                ?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val size = Regex("\"size\"\\s*:\\s*(-?[0-9]+)").find(body)
                ?.groupValues?.get(1)?.toLongOrNull() ?: -1L
            val downloaded = Regex("\"downloaded\"\\s*:\\s*([0-9]+)").find(body)
                ?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            out.add(
                DownloadRecord(
                    id = id,
                    fileName = file,
                    url = url,
                    timeMs = time,
                    status = stringField(body, "status") ?: "Mengunduh",
                    mimeType = stringField(body, "mime")?.takeIf { it.isNotEmpty() },
                    sizeBytes = size,
                    downloadedBytes = downloaded,
                    localPath = stringField(body, "path")?.takeIf { it.isNotEmpty() },
                    error = stringField(body, "error")?.takeIf { it.isNotEmpty() },
                    deleteAfterUse = body.contains("\"delAfterUse\":true"),
                ),
            )
        }
        return out
    }

    private fun quote(value: String): String {
        val sb = StringBuilder("\"")
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                else -> sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun stringField(body: String, key: String): String? {
        val regex = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        return regex.find(body)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")?.replace("\\\\", "\\")
    }
}
