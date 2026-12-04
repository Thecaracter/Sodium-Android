package id.sodium.android.webview

import java.net.URI

/**
 * Decides whether a URL is external to a service's origin.
 *
 * - Unparseable URL or URL without a host -> true (external / safe default).
 * - URL host == service host, or URL host ends with "." + service host
 *   -> false (internal).
 * - Otherwise -> true (external).
 *
 * Pure JVM (java.net.URI), no Android imports.
 */
object UrlUtils {

    fun isExternalUrl(serviceUrl: String, url: String): Boolean {
        val serviceHost = try {
            URI(serviceUrl).host?.lowercase()
        } catch (_: Exception) {
            null
        } ?: return true

        val host = try {
            URI(url).host?.lowercase()
        } catch (_: Exception) {
            null
        } ?: return true

        if (host == serviceHost) return false
        if (host.endsWith(".$serviceHost")) return false
        return true
    }
}
