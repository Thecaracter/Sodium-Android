package id.sodium.android.agent

import java.util.UUID

/**
 * Agent memory — the Android port of the desktop agent's `remember` /
 * `forget_memory` tools (fork PR #3: agent memory JSON) plus the
 * pre-release checklist item (d): memory needs a confirmation gate
 * and provenance, because LLM-stored facts are injected into every
 * later system prompt (stored prompt-injection risk).
 *
 * Desktop stores memory in SQLite + FTS5 with semantic embeddings
 * (fastembed, ~23 MB model). Android in this batch stores it as JSON
 * in DataStore with an in-memory keyword index ([recall]): the same
 * recall semantics at this scale (tens of facts, not thousands), no
 * ONNX model on mobile, no new dependency. Semantic embeddings are
 * OUT of scope — see `docs/agent-android.md`.
 *
 * Provenance: every entry records `source` ("panel" / "telegram" /
 * the tool caller) and `createdMs`, shown in Settings → Agent so the
 * owner can view and delete any fact. `remember` / `forget_memory`
 * always go through the engine's confirmation gate first.
 *
 * Pure Kotlin — unit-testable on the JVM.
 */
data class MemoryEntry(
    val id: String,
    val text: String,
    val source: String,
    val createdMs: Long,
)

object AgentMemory {

    fun newEntry(text: String, source: String, nowMs: Long): MemoryEntry =
        MemoryEntry(
            id = UUID.randomUUID().toString(),
            text = text.trim(),
            source = source,
            createdMs = nowMs,
        )

    /** Recall: rank entries by keyword overlap with the query. */
    fun recall(query: String, entries: List<MemoryEntry>, limit: Int = 5): List<MemoryEntry> {
        val keywords = tokenize(query)
        if (keywords.isEmpty()) return emptyList()
        return entries
            .map { entry ->
                val haystack = tokenize(entry.text)
                val score = keywords.count { it in haystack } +
                    // Exact-phrase bonus: the whole query appears verbatim.
                    if (entry.text.contains(query.trim(), ignoreCase = true)) 2 else 0
                entry to score
            }
            .filter { (_, score) -> score > 0 }
            .sortedByDescending { (_, score) -> score }
            .take(limit)
            .map { (entry, _) -> entry }
    }

    /**
     * Tokenize for recall: lowercase words of 3+ letters. Short words
     * (di, ke, dan, yang, apa, …) carry no signal and are dropped, so
     * a generic question does not recall every fact.
     */
    fun tokenize(text: String): Set<String> =
        Regex("[a-z0-9]+").findAll(text.lowercase())
            .map { it.value }
            .filter { it.length >= 3 }
            .toSet()

    /** Encode a memory list as one JSON string for DataStore. */
    fun encode(entries: List<MemoryEntry>): String {
        val sb = StringBuilder("[")
        for ((i, e) in entries.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append("{\"id\":").append(Json.stringify(e.id))
            sb.append(",\"text\":").append(Json.stringify(e.text))
            sb.append(",\"source\":").append(Json.stringify(e.source))
            sb.append(",\"createdMs\":").append(e.createdMs)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decode(json: String?): List<MemoryEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            Json.arr(Json.parse(json)).mapNotNull { raw ->
                val o = Json.obj(raw)
                val id = Json.str(o["id"]) ?: return@mapNotNull null
                val text = Json.str(o["text"]) ?: return@mapNotNull null
                MemoryEntry(
                    id = id,
                    text = text,
                    source = Json.str(o["source"]) ?: "panel",
                    createdMs = Json.num(o["createdMs"]) ?: 0L,
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/** One chat-history row, persisted like desktop's agent history (cap 100). */
data class AgentChatMessage(
    val id: String,
    val role: String, // "user" | "agent" | "tool"
    val text: String,
    val source: String, // "panel" | "telegram"
    val timeMs: Long,
    val toolName: String? = null,
    val imagePath: String? = null,
)

object AgentHistory {
    const val MAX_ENTRIES = 100

    fun encode(messages: List<AgentChatMessage>): String {
        val sb = StringBuilder("[")
        for ((i, m) in messages.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append("{\"id\":").append(Json.stringify(m.id))
            sb.append(",\"role\":").append(Json.stringify(m.role))
            sb.append(",\"text\":").append(Json.stringify(m.text))
            sb.append(",\"source\":").append(Json.stringify(m.source))
            sb.append(",\"timeMs\":").append(m.timeMs)
            sb.append(",\"toolName\":").append(Json.stringify(m.toolName))
            sb.append(",\"imagePath\":").append(Json.stringify(m.imagePath))
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decode(json: String?): List<AgentChatMessage> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            Json.arr(Json.parse(json)).mapNotNull { raw ->
                val o = Json.obj(raw)
                AgentChatMessage(
                    id = Json.str(o["id"]) ?: return@mapNotNull null,
                    role = Json.str(o["role"]) ?: return@mapNotNull null,
                    text = Json.str(o["text"]) ?: return@mapNotNull null,
                    source = Json.str(o["source"]) ?: "panel",
                    timeMs = Json.num(o["timeMs"]) ?: 0L,
                    toolName = Json.str(o["toolName"]),
                    imagePath = Json.str(o["imagePath"]),
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
