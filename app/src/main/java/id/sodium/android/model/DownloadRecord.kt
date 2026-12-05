package id.sodium.android.model

/**
 * One recorded download. Downloads are handed to Android's
 * DownloadManager (the honest, system-owned download path — no custom
 * HTTP client, no background service of our own); Sodium only records
 * what was downloaded so the Downloads panel can list it, like
 * desktop's `sodium.downloads`.
 * Pure Kotlin JSON, same hand-rolled shape as [ServiceJson].
 */
data class DownloadRecord(
    val id: String,
    val fileName: String,
    val url: String,
    val timeMs: Long,
    val status: String = "Mengunduh",
)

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
            out.add(
                DownloadRecord(
                    id = id,
                    fileName = file,
                    url = url,
                    timeMs = time,
                    status = stringField(body, "status") ?: "Mengunduh",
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
