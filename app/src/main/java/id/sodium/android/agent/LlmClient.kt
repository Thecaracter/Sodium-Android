package id.sodium.android.agent

/**
 * OpenAI-compatible chat client — the Android port of desktop
 * `run_ai_task` (`agent.rs`): `POST {base}/chat/completions` with
 * `tools` + `tool_choice: auto`, `max_tokens: 2048`, up to 6 prior
 * messages, and the same dynamic `GET {base}/models` list (desktop
 * PLAN §7, filtered to exclude `embedding` / `whisper` models).
 *
 * No API key is ever hard-coded: the key comes from the user's own
 * Settings → Agent (encrypted with [SecretCodec]) and is sent only
 * as a `Bearer` header to the configured base URL. An empty key
 * means "not configured" — the engine shows a setup state, never a
 * fake working chat.
 *
 * The HTTP transport is injected so this is unit-testable with a
 * fake; the default is [HttpTransport].
 */
object LlmClient {

    data class ToolCall(val id: String, val name: String, val argumentsJson: String)
    data class ChatResult(
        val content: String?,
        val toolCalls: List<ToolCall>,
        val promptTokens: Long,
        val completionTokens: Long,
        val totalTokens: Long,
    )

    fun chatCompletions(
        apiBase: String,
        apiKey: String,
        model: String,
        messages: List<Map<String, Any?>>,
        toolsJson: String,
        post: HttpPost = HttpTransport::post,
    ): ChatResult {
        val base = apiBase.trim().trimEnd('/')
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        val headers = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")
        val body = buildMap<String, Any?> {
            put("model", model)
            put("messages", messages)
            put("tools", Json.parse(toolsJson))
            put("tool_choice", "auto")
            put("stream", false)
            put("max_tokens", 2048)
        }
        val response = post(url, headers, Json.stringify(body))
        return parseChatResponse(response)
    }

    fun parseChatResponse(response: String): ChatResult {
        val root = Json.obj(Json.parse(response))
        val choice = Json.arr(root["choices"]).firstOrNull()?.let { Json.obj(it) }
            ?: throw Json.JsonException("Respons AI tidak memiliki choices")
        val message = Json.obj(choice["message"])
        val content = Json.str(message["content"])
        val toolCalls = Json.arr(message["tool_calls"]).mapNotNull { raw ->
            val tc = Json.obj(raw)
            val fn = Json.obj(tc["function"])
            val name = Json.str(fn["name"]) ?: return@mapNotNull null
            ToolCall(
                id = Json.str(tc["id"]) ?: "",
                name = name,
                argumentsJson = Json.str(fn["arguments"]) ?: "{}",
            )
        }
        val usage = Json.obj(root["usage"])
        val prompt = Json.num(usage["prompt_tokens"]) ?: 0L
        val completion = Json.num(usage["completion_tokens"]) ?: 0L
        val total = Json.num(usage["total_tokens"]) ?: (prompt + completion)
        return ChatResult(content, toolCalls, prompt, completion, total)
    }

    fun fetchModels(
        apiBase: String,
        apiKey: String,
        get: HttpGet = HttpTransport::get,
    ): List<String> {
        val base = apiBase.trim().trimEnd('/')
        val url = "$base/models"
        val headers = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")
        val response = get(url, headers)
        val data = Json.arr(Json.obj(Json.parse(response))["data"])
        return data.mapNotNull { Json.str(Json.obj(it)["id"]) }
            .filter { id ->
                val lower = id.lowercase()
                "embedding" !in lower && "whisper" !in lower
            }
            .sorted()
    }
}
