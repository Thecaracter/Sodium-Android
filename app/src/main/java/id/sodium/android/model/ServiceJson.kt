package id.sodium.android.model

/**
 * Hand-rolled JSON for the stored service list. No serialization
 * library is on the classpath, and the stored shape is ours, so a
 * small encoder/decoder keeps the dependency list (and the APK) small.
 * Pure Kotlin, no Android imports — unit-testable on the JVM.
 *
 * Format: [{"id":"..","name":"..","url":"..","color":"..",
 * "pinned":false,"enabled":true,"zoom":1.0,"adblock":false}, ...]
 * Unknown/missing fields fall back to safe defaults; a corrupt store
 * decodes to an empty list and the caller re-seeds the defaults.
 */
object ServiceJson {

    fun encode(services: List<Service>): String {
        val sb = StringBuilder("[")
        for ((i, s) in services.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append("{\"id\":").append(quote(s.id))
            sb.append(",\"name\":").append(quote(s.name))
            sb.append(",\"url\":").append(quote(s.url))
            sb.append(",\"color\":").append(quote(s.colorHex))
            sb.append(",\"pinned\":").append(s.pinned)
            sb.append(",\"enabled\":").append(s.enabled)
            sb.append(",\"zoom\":").append(s.zoom)
            sb.append(",\"adblock\":").append(s.adblock)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decode(json: String?): List<Service> {
        if (json.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Service>()
        // One object per {...} block; our strings never contain an
        // unescaped '}' because encode() escapes it.
        val objectRegex = Regex("""\{[^{}]*\}""")
        for (match in objectRegex.findAll(json)) {
            val body = match.value
            val id = stringField(body, "id") ?: continue
            val name = stringField(body, "name") ?: continue
            val url = stringField(body, "url") ?: continue
            out.add(
                Service(
                    id = id,
                    name = name,
                    url = url,
                    colorHex = stringField(body, "color") ?: "#1F2127",
                    pinned = boolField(body, "pinned") ?: false,
                    enabled = boolField(body, "enabled") ?: true,
                    zoom = floatField(body, "zoom") ?: 1f,
                    adblock = boolField(body, "adblock") ?: false,
                ),
            )
        }
        return out
    }

    /** Id for the next copy of [baseId] (multi-account): "x" -> "x-2", "x-2" -> "x-3". */
    fun nextCopyId(existingIds: Set<String>, baseId: String): String {
        if (baseId !in existingIds) return baseId
        var n = 2
        while ("$baseId-$n" in existingIds) n++
        return "$baseId-$n"
    }

    /** Display name for the next copy: "WhatsApp" -> "WhatsApp 2". */
    fun nextCopyName(existingNames: Set<String>, baseName: String): String {
        if (baseName !in existingNames) return baseName
        var n = 2
        while ("$baseName $n" in existingNames) n++
        return "$baseName $n"
    }

    private fun quote(value: String): String {
        val sb = StringBuilder("\"")
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun stringField(body: String, key: String): String? {
        val regex = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val raw = regex.find(body)?.groupValues?.get(1) ?: return null
        return raw
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
    }

    private fun boolField(body: String, key: String): Boolean? {
        val regex = Regex("\"$key\"\\s*:\\s*(true|false)")
        return regex.find(body)?.groupValues?.get(1)?.toBooleanStrictOrNull()
    }

    private fun floatField(body: String, key: String): Float? {
        val regex = Regex("\"$key\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)")
        return regex.find(body)?.groupValues?.get(1)?.toFloatOrNull()
    }
}
