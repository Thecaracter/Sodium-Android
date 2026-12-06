package id.sodium.android.agent

/**
 * CSV reading for the agent's `read_csv` tool (desktop fork PR #3).
 *
 * Delimiter detection (desktop pre-release checklist item (g)):
 * semicolon MUST be recognised — it is the standard Indonesian
 * Excel export. The first line decides: the delimiter with the most
 * occurrences wins; a tie prefers comma, then semicolon, then tab.
 * Quoted fields (`"..."`, with `""` as an escaped quote) are
 * honoured, so a comma inside quotes never splits a field.
 *
 * `read_sheet` (Google Sheets) is NOT implemented on Android: it
 * needs Google auth the app does not have. The agent says so when
 * asked, instead of pretending. See `docs/agent-android.md`.
 *
 * Pure Kotlin — unit-testable on the JVM.
 */
object Csv {

    enum class Delimiter(val char: Char) {
        COMMA(','),
        SEMICOLON(';'),
        TAB('\t'),
    }

    fun detectDelimiter(headerLine: String): Delimiter {
        val counts = Delimiter.values().associateWith { d ->
            countOutsideQuotes(headerLine, d.char)
        }
        val best = counts.maxByOrNull { it.value }
        return if (best == null || best.value == 0) {
            Delimiter.COMMA
        } else {
            best.key
        }
    }

    private fun countOutsideQuotes(line: String, delimiter: Char): Int {
        var count = 0
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') i++ else inQuotes = !inQuotes
                }
                c == delimiter && !inQuotes -> count++
            }
            i++
        }
        return count
    }

    /** Parse whole CSV text into rows of fields (first row = header). */
    fun parse(text: String): List<List<String>> {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return emptyList()
        val delimiter = detectDelimiter(firstLine).char
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        var field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == delimiter && !inQuotes -> {
                    row.add(field.toString())
                    field = StringBuilder()
                }
                (c == '\n' || c == '\r') && !inQuotes -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(field.toString())
                    field = StringBuilder()
                    rows.add(row)
                    row = mutableListOf()
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            rows.add(row)
        }
        return rows.filter { it.any { cell -> cell.isNotBlank() } }
    }

    /** Short human summary of a parsed CSV for the LLM (capped). */
    fun summarize(rows: List<List<String>>, maxRows: Int = 20): String {
        if (rows.isEmpty()) return "CSV kosong."
        val header = rows.first()
        val body = rows.drop(1).take(maxRows)
        val sb = StringBuilder()
        sb.append("CSV: ${rows.size - 1} baris data, kolom: ${header.joinToString(", ")}.\n")
        for (r in body) sb.append(r.joinToString(" | ")).append('\n')
        if (rows.size - 1 > maxRows) sb.append("… dan ${rows.size - 1 - maxRows} baris lagi.")
        return sb.toString()
    }
}
