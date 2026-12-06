package id.sodium.android.agent

/**
 * Telegram Bot API helpers — the Android port of desktop's Telegram
 * helpers (`agent.rs`: `tg_get_me`, `tg_send_message`,
 * `tg_send_multipart`, and the long-poller in
 * `spawn_telegram_poller`).
 *
 * Rules carried over from desktop:
 * - One allowed chat only: messages from any other chat are ignored.
 *   The owner chat binds on the first `/start` (stored by the
 *   service) — desktop pre-configures the chat id; Android binds it
 *   on first contact instead, and the owner can unbind it in
 *   Settings → Agent.
 * - Telegram messages are capped at 4096 characters (split).
 * - YA / TIDAK (and Y/YES/OK/LANJUT, TIDAK/NO/N/BATAL/CANCEL)
 *   answer a pending confirmation — the two-path confirmation from
 *   desktop (panel or Telegram, whichever is faster, 60s expiry).
 * - Emoji in Telegram messages is fine; emoji stays OUT of the app
 *   UI (desktop no-emoji rule).
 * - The poller never executes commands while the app is PIN-locked
 *   (desktop pre-release checklist item (a) — the bug being fixed
 *   here, not repeated).
 *
 * The HTTP transport is injected so this is unit-testable with a
 * fake; the default is [HttpTransport].
 */
object TelegramApi {

    const val MAX_MESSAGE_LENGTH = 4096

    fun apiUrl(token: String, method: String): String =
        "https://api.telegram.org/bot$token/$method"

    data class Update(val updateId: Long, val chatId: Long, val text: String?)

    /** Long-poll getUpdates; returns updates (possibly empty). */
    fun getUpdates(
        token: String,
        offset: Long,
        get: HttpGet = HttpTransport::get,
    ): List<Update> {
        val url = apiUrl(token, "getUpdates") + "?offset=$offset&timeout=20"
        val root = Json.obj(Json.parse(get(url, emptyMap())))
        if (Json.bool(root["ok"]) != true) return emptyList()
        return Json.arr(root["result"]).mapNotNull { raw ->
            val update = Json.obj(raw)
            val message = Json.obj(update["message"])
            val chat = Json.obj(message["chat"])
            val updateId = Json.num(update["update_id"]) ?: return@mapNotNull null
            val chatId = Json.num(chat["id"]) ?: return@mapNotNull null
            Update(updateId, chatId, Json.str(message["text"]))
        }
    }

    /** Split a long message into Telegram-sized chunks. */
    fun splitMessage(text: String): List<String> {
        if (text.length <= MAX_MESSAGE_LENGTH) return listOf(text)
        val chunks = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + MAX_MESSAGE_LENGTH, text.length)
            // Prefer a line break near the end of the chunk.
            val lastBreak = text.lastIndexOf('\n', end - 1)
            if (end < text.length && lastBreak > start + 1000) end = lastBreak + 1
            chunks.add(text.substring(start, end))
            start = end
        }
        return chunks
    }

    fun sendMessage(
        token: String,
        chatId: Long,
        text: String,
        post: HttpPost = HttpTransport::post,
    ) {
        for (chunk in splitMessage(text)) {
            val body = Json.stringify(
                mapOf("chat_id" to chatId, "text" to chunk),
            )
            post(apiUrl(token, "sendMessage"), emptyMap(), body)
        }
    }

    fun sendDocument(
        token: String,
        chatId: Long,
        fileName: String,
        fileBytes: ByteArray,
        caption: String? = null,
    ): String = HttpTransport.postMultipart(
        apiUrl(token, "sendDocument"),
        buildMap {
            put("chat_id", chatId.toString())
            if (!caption.isNullOrBlank()) put("caption", caption)
        },
        "document",
        fileName,
        fileBytes,
    )

    fun sendPhoto(
        token: String,
        chatId: Long,
        fileName: String,
        pngBytes: ByteArray,
        caption: String? = null,
    ): String = HttpTransport.postMultipart(
        apiUrl(token, "sendPhoto"),
        buildMap {
            put("chat_id", chatId.toString())
            if (!caption.isNullOrBlank()) put("caption", caption)
        },
        "photo",
        fileName,
        pngBytes,
        mimeType = "image/png",
    )

    /** "YA"/"TIDAK" (and friends) answer a pending confirmation. */
    fun parseConfirmAnswer(text: String): Boolean? {
        return when (text.trim().uppercase()) {
            "YA", "Y", "YES", "OK", "LANJUT" -> true
            "TIDAK", "NO", "N", "BATAL", "CANCEL" -> false
            else -> null
        }
    }

    fun getMe(token: String, get: HttpGet = HttpTransport::get): String? {
        return try {
            val root = Json.obj(Json.parse(get(apiUrl(token, "getMe"), emptyMap())))
            if (Json.bool(root["ok"]) != true) return null
            val result = Json.obj(root["result"])
            Json.str(result["username"])?.let { "@$it" }
        } catch (_: Exception) {
            null
        }
    }
}
