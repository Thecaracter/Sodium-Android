package id.sodium.android.webview

/**
 * Parses the unread-message count from a web page title, using the same
 * rule as Sodium desktop's `parse_unread`:
 *
 * - Take the first "(n)" in the first 40 characters of the title.
 * - Cap the result at 999.
 * - Return 0 when the title is null/empty, has no match, or is invalid.
 *
 * Examples: "(1234)" -> 999, "(abc)" -> 0, "( 7 )" -> 0 (spaces inside
 * the parentheses do not match).
 *
 * Pure Kotlin, no Android imports.
 */
object UnreadParser {

    private val UNREAD_REGEX = Regex("\\(([0-9]+)\\)")

    fun parse(title: String?): Int {
        if (title.isNullOrEmpty()) return 0
        val match = UNREAD_REGEX.find(title.take(40)) ?: return 0
        val value = match.groupValues[1].toIntOrNull() ?: return 0
        return minOf(value, 999)
    }
}
