package id.sodium.android.agent

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Minimal HTTP transport over `HttpURLConnection` — no OkHttp on the
 * classpath, and the agent only needs two verbs. The transport is a
 * function type so the LLM client and Telegram API are unit-testable
 * with a fake instead of the network.
 *
 * Throws [HttpException] (with the HTTP status) on non-2xx, and
 * propagates IO exceptions (timeout, no network) as-is so callers
 * can report "periksa koneksi internet".
 */
typealias HttpPost = (url: String, headers: Map<String, String>, body: String) -> String
typealias HttpGet = (url: String, headers: Map<String, String>) -> String

class HttpException(val status: Int, message: String) : Exception("HTTP $status: $message")

object HttpTransport {

    fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int = 60_000): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            for ((k, v) in headers) setRequestProperty(k, v)
        }
        return try {
            connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            readResponse(connection)
        } finally {
            connection.disconnect()
        }
    }

    fun get(url: String, headers: Map<String, String>, timeoutMs: Int = 30_000): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            for ((k, v) in headers) setRequestProperty(k, v)
        }
        return try {
            readResponse(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun readResponse(connection: HttpURLConnection): String {
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.let {
            BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { reader -> reader.readText() }
        } ?: ""
        if (status !in 200..299) throw HttpException(status, body.take(300))
        return body
    }

    /** Multipart file upload (Telegram sendDocument / sendPhoto). */
    fun postMultipart(
        url: String,
        fields: Map<String, String>,
        fileField: String,
        fileName: String,
        fileBytes: ByteArray,
        mimeType: String = "application/octet-stream",
        timeoutMs: Int = 60_000,
    ): String {
        val boundary = "sodium-${System.currentTimeMillis()}"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        return try {
            connection.outputStream.use { out ->
                fun partHeaders(name: String, filename: String? = null, type: String? = null) {
                    out.write("--$boundary\r\n".toByteArray(StandardCharsets.UTF_8))
                    val disposition = if (filename != null) {
                        "Content-Disposition: form-data; name=\"$name\"; filename=\"$filename\"\r\n"
                    } else {
                        "Content-Disposition: form-data; name=\"$name\"\r\n"
                    }
                    out.write(disposition.toByteArray(StandardCharsets.UTF_8))
                    if (type != null) out.write("Content-Type: $type\r\n".toByteArray(StandardCharsets.UTF_8))
                    out.write("\r\n".toByteArray(StandardCharsets.UTF_8))
                }
                for ((k, v) in fields) {
                    partHeaders(k)
                    out.write(v.toByteArray(StandardCharsets.UTF_8))
                    out.write("\r\n".toByteArray(StandardCharsets.UTF_8))
                }
                partHeaders(fileField, fileName, mimeType)
                out.write(fileBytes)
                out.write("\r\n".toByteArray(StandardCharsets.UTF_8))
                out.write("--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8))
            }
            readResponse(connection)
        } finally {
            connection.disconnect()
        }
    }
}
