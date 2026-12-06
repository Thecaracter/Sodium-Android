package id.sodium.android.agent

import android.content.Context
import id.sodium.android.data.SettingsRepository
import id.sodium.android.model.Service
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the engine needs from the app (implemented by MainViewModel).
 * All WebView work happens on the active service only — the engine
 * never scrapes a background WebView.
 */
interface AgentToolHost {
    suspend fun activeService(): Service?
    suspend fun allServices(): List<Service>
    suspend fun selectService(id: String)
    suspend fun evalJs(serviceId: String, js: String): String?
    suspend fun loadUrl(serviceId: String, url: String)
    suspend fun screenshot(serviceId: String): ByteArray?
    suspend fun printService(serviceId: String): Boolean
    fun isLocked(): Boolean
}

data class AgentConfirm(
    val id: String,
    val description: String,
    val details: String,
    val createdMs: Long,
)

data class AgentConfigSnapshot(
    val enabled: Boolean,
    val apiBase: String,
    val apiKey: String,
    val model: String,
    val tgToken: String,
    val tgChatId: Long?,
)

/**
 * Sodium AI Agent engine — the Android port of desktop `agent.rs`
 * (Agent Core + worker thread), adapted to mobile.
 *
 * Desktop parity kept:
 * - OpenAI-compatible `/chat/completions` tool loop, max 10 steps,
 *   `max_tokens: 2048`, last 6 history messages (clipped 1500 chars).
 * - Same tool set (minus list_skills/read_skill/read_sheet — see
 *   `docs/agent-android.md`), same structured scrapers, same
 *   confirmation rules: click / type_text / write_file / print /
 *   screenshot-send / remember / forget always ask first.
 * - Two-path confirmation: the pending confirm appears in the panel
 *   AND can be answered from Telegram (YA/TIDAK), whichever is
 *   faster; 60s expiry → auto-cancelled (desktop §9).
 * - `ping` / `/start` → "pong!" without calling the LLM.
 * - Replies are mirrored to Telegram when the task came from there.
 *
 * Android differences (honest):
 * - No worker thread + mpsc queue: a coroutine scope with a
 *   single-task guard (`running`) instead. One task at a time.
 * - No order poller (10-min): needs seller services + background
 *   scheduling; structured scrapers exist as tools instead.
 * - Memory is JSON + keyword recall, not SQLite/FTS5 + embeddings.
 * - Tools only touch the *active* service; `navigate` first selects
 *   the target service (making it active/foreground) and only then
 *   loads the URL — no background-WebView scraping, ever.
 * - PIN lock gates everything: no tool execution while locked, and
 *   the Telegram poller does not execute commands while locked
 *   (desktop checklist item (a) — fixed here, not repeated).
 * - No emoji in app UI (desktop rule); Telegram messages may keep
 *   emoji.
 */
class AgentEngine(
    context: Context,
    private val repository: SettingsRepository,
    private val secretCodec: SecretCodec,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val appContext: Context = context.applicationContext

    var toolHost: AgentToolHost? = null

    private val _messages = MutableStateFlow<List<AgentChatMessage>>(emptyList())
    val messages: StateFlow<List<AgentChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow("idle")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _pendingConfirm = MutableStateFlow<AgentConfirm?>(null)
    val pendingConfirm: StateFlow<AgentConfirm?> = _pendingConfirm.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val abortFlag = AtomicBoolean(false)
    private var confirmDeferred: CompletableDeferred<Boolean>? = null
    private var confirmId: String? = null

    private val agentFilesDir: File
        get() = File(appContext.filesDir, "agent-files").apply { mkdirs() }
    private val screenshotsDir: File
        get() = File(appContext.filesDir, "agent-screenshots").apply { mkdirs() }

    init {
        scope.launch {
            _messages.value = AgentHistory.decode(repository.agentHistoryJson.first())
        }
    }

    fun send(text: String, source: String = "panel") {
        if (_running.value) {
            appendMessage("agent", "Agent masih mengerjakan tugas sebelumnya — tunggu sebentar.", source)
            return
        }
        scope.launch { runTask(text.trim(), source) }
    }

    fun abort() {
        abortFlag.set(true)
    }

    fun clearHistory() {
        scope.launch {
            _messages.value = emptyList()
            repository.saveAgentHistory(emptyList())
        }
    }

    /** Answer a pending confirmation (panel button or Telegram YA/TIDAK). */
    fun answerConfirm(id: String, approved: Boolean): Boolean {
        if (_pendingConfirm.value?.id != id) return false
        confirmId = null
        _pendingConfirm.value = null
        confirmDeferred?.complete(approved)
        confirmDeferred = null
        return true
    }

    suspend fun configSnapshot(): AgentConfigSnapshot {
        val enabled = repository.agentEnabled.first()
        val apiBase = repository.agentApiBase.first()
        val model = repository.agentModel.first()
        val apiKeyEnc = repository.agentApiKeyEnc.first()
        val apiKey = if (apiKeyEnc.isBlank()) "" else (secretCodec.decrypt(apiKeyEnc) ?: "")
        val tgTokenEnc = repository.agentTgTokenEnc.first()
        val tgToken = if (tgTokenEnc.isBlank()) "" else (secretCodec.decrypt(tgTokenEnc) ?: "")
        val tgChatId = repository.agentTgChatId.first().toLongOrNull()
        return AgentConfigSnapshot(enabled, apiBase, apiKey, model, tgToken, tgChatId)
    }

    suspend fun loadMemories(): List<MemoryEntry> =
        AgentMemory.decode(repository.agentMemoriesJson.first())

    suspend fun deleteMemory(id: String): Boolean {
        val current = loadMemories()
        if (current.none { it.id == id }) return false
        repository.saveAgentMemories(current.filter { it.id != id })
        return true
    }

    suspend fun deleteAllMemories() {
        repository.saveAgentMemories(emptyList())
    }

    private suspend fun runTask(userText: String, source: String) {
        _running.value = true
        abortFlag.set(false)
        try {
            appendMessage("user", userText, source)
            if (toolHost?.isLocked() == true) {
                appendMessage("agent", "Sodium terkunci — buka kunci PIN dulu sebelum agent bekerja.", source)
                return
            }
            val config = configSnapshot()
            if (userText.equals("ping", ignoreCase = true) || userText == "/start") {
                appendMessage("agent", "pong! Sodium Agent aktif dan terhubung.", source)
                return
            }
            if (!config.enabled) {
                appendMessage("agent", "Agent belum diaktifkan. Aktifkan di Pengaturan → Agent.", source)
                return
            }
            if (config.apiBase.isBlank() || config.model.isBlank() || config.apiKey.isBlank()) {
                appendMessage(
                    "agent",
                    "API Base URL, Model, atau API Key belum diatur di Pengaturan → Agent. Isi ketiganya dulu, lalu coba lagi.",
                    source,
                )
                return
            }
            val host = toolHost
            if (host == null) {
                appendMessage("agent", "Agent belum terhubung ke layanan (host tidak tersedia).", source)
                return
            }
            val services = host.allServices().filter { it.enabled }
            val memories = loadMemories()
            val recalled = AgentMemory.recall(userText, memories)
            val systemPrompt = buildSystemPrompt(services, recalled)
            val history = _messages.value
            val prior = history.dropLast(1).takeLast(6).map {
                mapOf<String, Any?>(
                    "role" to if (it.role == "user") "user" else "assistant",
                    "content" to it.text.take(1500),
                )
            }
            val llmMessages = ArrayList<Map<String, Any?>>().apply {
                add(mapOf("role" to "system", "content" to systemPrompt))
                addAll(prior)
                add(mapOf("role" to "user", "content" to userText))
            }
            val toolsJson = AgentTools.toolsSchemaJson()
            var finalReply: String? = null
            var usage: LlmClient.ChatResult? = null
            for (step in 0 until MAX_STEPS) {
                if (abortFlag.get()) {
                    finalReply = "Tugas dihentikan oleh pengguna."
                    break
                }
                _status.value = "thinking"
                val result = try {
                    withContext(Dispatchers.IO) {
                        LlmClient.chatCompletions(
                            config.apiBase,
                            config.apiKey,
                            config.model,
                            llmMessages,
                            toolsJson,
                        )
                    }
                } catch (e: Exception) {
                    finalReply = "Gagal memanggil AI: ${e.message ?: e.javaClass.simpleName}"
                    break
                }
                usage = result
                if (result.toolCalls.isEmpty()) {
                    finalReply = result.content ?: "(Tidak ada jawaban teks dari AI)"
                    break
                }
                llmMessages.add(
                    mapOf(
                        "role" to "assistant",
                        "content" to result.content,
                        "tool_calls" to result.toolCalls.map {
                            mapOf(
                                "id" to it.id,
                                "type" to "function",
                                "function" to mapOf(
                                    "name" to it.name,
                                    "arguments" to it.argumentsJson,
                                ),
                            )
                        },
                    ),
                )
                for (toolCall in result.toolCalls) {
                    if (abortFlag.get()) break
                    val args = try {
                        Json.obj(Json.parse(toolCall.argumentsJson))
                    } catch (_: Exception) {
                        emptyMap<String, Any?>()
                    }
                    _status.value = "executing:${toolCall.name}"
                    appendMessage("tool", "Memanggil ${toolCall.name}…", source, toolName = toolCall.name)
                    val toolResult = executeTool(toolCall.name, args, host, config, source)
                    appendMessage("tool", toolResult.take(500), source, toolName = toolCall.name)
                    llmMessages.add(
                        mapOf(
                            "role" to "tool",
                            "tool_call_id" to toolCall.id,
                            "content" to toolResult.take(9000),
                        ),
                    )
                }
            }
            val reply = finalReply ?: "Batas maksimum $MAX_STEPS langkah tercapai."
            appendMessage("agent", reply, source)
            if (source == "telegram" && config.tgToken.isNotBlank() && config.tgChatId != null) {
                val tgText = if (usage != null && usage.totalTokens > 0) {
                    "$reply\n\n${usage.totalTokens} token (${usage.promptTokens} in / ${usage.completionTokens} out)"
                } else {
                    reply
                }
                try {
                    withContext(Dispatchers.IO) {
                        TelegramApi.sendMessage(config.tgToken, config.tgChatId, tgText)
                    }
                } catch (_: Exception) {
                    // Telegram reply failure must not fail the task itself.
                }
            }
        } finally {
            _status.value = "idle"
            _running.value = false
        }
    }

    private suspend fun executeTool(
        name: String,
        args: Map<String, Any?>,
        host: AgentToolHost,
        config: AgentConfigSnapshot,
        source: String,
    ): String {
        AgentTools.validateArgs(name, args)?.let { return "ERROR: $it" }
        if (toolHost?.isLocked() == true) return "ERROR: Sodium terkunci."
        val serviceId = args["service_id"] as? String ?: ""
        // WebView tools only ever touch the ACTIVE service.
        val webViewTools = setOf(
            "get_current_url", "scrape_text", "scrape_structured",
            "wait_for_element", "click", "type_text",
            "capture_screenshot", "print_page",
        )
        if (name in webViewTools) {
            val active = host.activeService()
                ?: return "ERROR: Tidak ada layanan aktif — buka satu layanan dulu."
            if (serviceId.isNotEmpty() && serviceId != active.id) {
                return "ERROR: Agent hanya bisa mengakses layanan aktif (${active.name}). " +
                    "Buka layanan '$serviceId' dulu, baru ulangi."
            }
        }
        val activeId = host.activeService()?.id ?: serviceId
        val service = host.allServices().find { it.id == activeId }
        return when (name) {
            "get_current_url" -> {
                val (url, title) = host.evalJs(activeId, AgentTools.getCurrentUrlJs())
                    ?.let { raw -> parseEvalString(raw) }
                    ?.let { json ->
                        val o = try { Json.obj(Json.parse(json)) } catch (_: Exception) { emptyMap() }
                        (Json.str(o["url"]) ?: "") to (Json.str(o["title"]) ?: "")
                    } ?: ("" to "")
                if (url.isEmpty()) "ERROR: Tidak bisa membaca URL layanan aktif." else "URL: $url\nJudul: $title"
            }
            "scrape_text" -> {
                val selector = args["selector"] as? String ?: ""
                val raw = host.evalJs(activeId, AgentTools.scrapeTextJs(selector))
                    ?: return "ERROR: Layanan aktif tidak merespons (mungkin belum dimuat)."
                parseEvalString(raw) ?: "ERROR: Hasil scrape tidak bisa dibaca."
            }
            "scrape_structured" -> {
                val scraper = args["scraper"] as? String ?: "generic"
                val raw = host.evalJs(activeId, AgentTools.structuredScraperJs(scraper))
                    ?: return "ERROR: Layanan aktif tidak merespons (mungkin belum dimuat)."
                parseEvalString(raw) ?: "ERROR: Hasil scraper tidak bisa dibaca."
            }
            "navigate" -> {
                val target = args["url"] as? String ?: ""
                val targetService = host.allServices().find { it.id == serviceId }
                    ?: return "ERROR: Layanan '$serviceId' tidak ditemukan."
                if (!AgentTools.isNavigateAllowed(targetService.url, target)) {
                    return "ERROR: Navigasi ditolak — URL tujuan di luar domain layanan (${targetService.url})."
                }
                // Selecting first makes it the active/foreground WebView,
                // so no background WebView is ever touched.
                host.selectService(targetService.id)
                host.loadUrl(targetService.id, target)
                "Membuka $target di ${targetService.name}…"
            }
            "wait_for_element" -> {
                val selector = args["selector"] as? String ?: ""
                val raw = host.evalJs(activeId, AgentTools.waitForElementJs(selector))
                    ?: return "ERROR: Layanan aktif tidak merespons."
                parseEvalString(raw) ?: "timeout"
            }
            "click" -> {
                val selector = args["selector"] as? String ?: ""
                val description = args["description"] as? String ?: "Klik elemen di halaman"
                val details = "Layanan: ${service?.name ?: activeId}\nSelector: $selector"
                if (!askConfirm(description, details)) return "CANCELLED: Pengguna membatalkan aksi."
                val raw = host.evalJs(activeId, AgentTools.clickJs(selector))
                    ?: return "ERROR: Layanan aktif tidak merespons."
                parseEvalString(raw) ?: "clicked"
            }
            "type_text" -> {
                val selector = args["selector"] as? String ?: ""
                val text = args["text"] as? String ?: ""
                val description = args["description"] as? String ?: "Isi teks di halaman"
                val details = "Layanan: ${service?.name ?: activeId}\nIsi teks: \"$text\""
                if (!askConfirm(description, details)) return "CANCELLED: Pengguna membatalkan aksi."
                val raw = host.evalJs(activeId, AgentTools.typeTextJs(selector, text))
                    ?: return "ERROR: Layanan aktif tidak merespons."
                parseEvalString(raw) ?: "typed"
            }
            "capture_screenshot" -> {
                val caption = args["caption"] as? String
                val sendTg = argBool(args, "send_to_telegram")
                val png = host.screenshot(activeId)
                    ?: return "ERROR: Screenshot gagal (layanan belum dimuat?)."
                val fileName = "sodium_${activeId}_${System.currentTimeMillis()}.png"
                val file = File(screenshotsDir, fileName).apply { writeBytes(png) }
                var note = "Screenshot tersimpan di: ${file.absolutePath} (${png.size} bytes)"
                if (sendTg) {
                    if (config.tgToken.isBlank() || config.tgChatId == null) {
                        note += " (pengiriman Telegram dibatalkan: bot belum diatur)"
                    } else if (!askConfirm("Kirim screenshot layanan '${service?.name ?: activeId}' ke Telegram?", caption ?: "")) {
                        note += " (pengiriman Telegram dibatalkan pengguna)"
                    } else {
                        try {
                            withContext(Dispatchers.IO) {
                                TelegramApi.sendPhoto(config.tgToken, config.tgChatId, fileName, png, caption)
                            }
                            note += " & terkirim ke Telegram"
                        } catch (e: Exception) {
                            note += " (gagal kirim Telegram: ${e.message})"
                        }
                    }
                }
                // Show the thumbnail in the panel.
                appendMessage("agent", "Screenshot ${service?.name ?: activeId} diambil.", source, imagePath = file.absolutePath)
                note
            }
            "print_page" -> {
                val description = args["description"] as? String ?: "Buka dialog cetak (print) halaman"
                if (!askConfirm(description, "Layanan: ${service?.name ?: activeId}")) {
                    return "CANCELLED: Pengguna membatalkan cetak."
                }
                if (host.printService(activeId)) "Dialog cetak dibuka." else "ERROR: Cetak gagal dibuka."
            }
            "request_confirm" -> {
                val desc = args["action_description"] as? String ?: "Lanjutkan aksi?"
                val details = args["details"] as? String ?: ""
                if (askConfirm(desc, details)) "APPROVED" else "CANCELLED"
            }
            "write_file" -> {
                val filename = args["filename"] as String
                val content = args["content"] as? String ?: ""
                val sendTg = argBool(args, "send_to_telegram")
                val file = File(agentFilesDir, filename)
                val description = if (file.exists()) {
                    "Tulis file '$filename' (file sudah ada — akan DITIMPA, ${content.length} byte)?"
                } else {
                    "Tulis file '$filename' (${content.length} byte)?"
                }
                if (!askConfirm(description, "Folder: agent-files")) {
                    return "CANCELLED: Pengguna membatalkan tulis file."
                }
                file.writeText(content)
                var note = "File tersimpan di: ${file.absolutePath}"
                if (sendTg) {
                    if (config.tgToken.isBlank() || config.tgChatId == null) {
                        note += " (pengiriman Telegram dibatalkan: bot belum diatur)"
                    } else if (!askConfirm("Kirim file '$filename' ke Telegram?", "Ukuran: ${content.length} byte")) {
                        note += " (pengiriman Telegram dibatalkan pengguna)"
                    } else {
                        try {
                            withContext(Dispatchers.IO) {
                                TelegramApi.sendDocument(config.tgToken, config.tgChatId, filename, content.toByteArray(Charsets.UTF_8))
                            }
                            note += " & terkirim ke Telegram"
                        } catch (e: Exception) {
                            note += " (gagal kirim Telegram: ${e.message})"
                        }
                    }
                }
                note
            }
            "read_csv" -> {
                val filename = args["filename"] as String
                val file = File(agentFilesDir, filename)
                if (!file.exists()) return "ERROR: File '$filename' tidak ditemukan di folder agent."
                val rows = Csv.parse(file.readText())
                Csv.summarize(rows)
            }
            "remember" -> {
                val text = args["text"] as String
                if (!askConfirm("Simpan fakta ini agar agent ingat?", text)) {
                    return "CANCELLED: Pengguna membatalkan simpan memori."
                }
                val entry = AgentMemory.newEntry(text, source, System.currentTimeMillis())
                val current = loadMemories()
                repository.saveAgentMemories(current + entry)
                "Fakta tersimpan (id: ${entry.id})."
            }
            "forget_memory" -> {
                val id = args["id"] as? String
                val text = args["text"] as? String
                val current = loadMemories()
                val target = when {
                    !id.isNullOrBlank() -> current.find { it.id == id }
                    !text.isNullOrBlank() -> current.find { it.text.contains(text, ignoreCase = true) }
                    else -> null
                } ?: return "ERROR: Fakta tidak ditemukan di memori."
                if (!askConfirm("Lupakan fakta ini?", target.text)) {
                    return "CANCELLED: Pengguna membatalkan hapus memori."
                }
                repository.saveAgentMemories(current.filter { it.id != target.id })
                "Fakta dilupakan."
            }
            else -> "ERROR: Tool '$name' tidak dikenal"
        }
    }

    /**
     * Two-path confirmation (panel + Telegram): shows the confirm card
     * in the panel; the Telegram poller may answer it too. 60s expiry,
     * like desktop §9 — silence means cancel.
     */
    private suspend fun askConfirm(description: String, details: String): Boolean {
        val id = "ag-cfm-${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        confirmDeferred = deferred
        confirmId = id
        _status.value = "waiting_confirm"
        _pendingConfirm.value = AgentConfirm(id, description, details, System.currentTimeMillis())
        val approved = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { deferred.await() } ?: false
        if (_pendingConfirm.value?.id == id) _pendingConfirm.value = null
        confirmDeferred = null
        confirmId = null
        return approved
    }

    private fun appendMessage(
        role: String,
        text: String,
        source: String,
        toolName: String? = null,
        imagePath: String? = null,
    ) {
        val message = AgentChatMessage(
            id = UUID.randomUUID().toString(),
            role = role,
            text = text,
            source = source,
            timeMs = System.currentTimeMillis(),
            toolName = toolName,
            imagePath = imagePath,
        )
        val updated = (_messages.value + message).takeLast(AgentHistory.MAX_ENTRIES)
        _messages.value = updated
        scope.launch { repository.saveAgentHistory(updated) }
    }

    /** `evaluateJavascript` returns JSON-quoted strings — unquote them. */
    internal fun parseEvalString(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return try {
            Json.str(Json.parse(raw)) ?: raw
        } catch (_: Exception) {
            raw
        }
    }

    internal fun argBool(args: Map<String, Any?>, key: String): Boolean =
        when (val v = args[key]) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> false
        }

    companion object {
        const val MAX_STEPS = 10
        const val CONFIRM_TIMEOUT_MS = 60_000L

        /**
         * System prompt, mirroring desktop `build_system_prompt`:
         * Indonesian, the services the agent may touch, the recalled
         * memory facts (with provenance), the e-commerce URL guide,
         * and the rules — never invent order/stock/chat data, confirm
         * before writes.
         */
        fun buildSystemPrompt(services: List<Service>, memories: List<MemoryEntry>): String {
            val svcLines = if (services.isEmpty()) {
                "- (Belum ada layanan yang aktif)\n"
            } else {
                services.joinToString("") { service ->
                    "- id: \"${service.id}\" | nama: \"${service.name}\" | platform: ${AgentTools.classifyPlatform(service.url)} | url: ${service.url}\n"
                }
            }
            val memoryLines = if (memories.isEmpty()) {
                "(Belum ada fakta yang tersimpan)"
            } else {
                memories.joinToString("\n") { "- ${it.text} (disimpan ${it.source})" }
            }
            return "Kamu adalah asisten AI pengelola toko online di dalam aplikasi Sodium.\n" +
                "Jawab dalam bahasa Indonesia yang ringkas, jelas, dan jujur.\n\n" +
                "Layanan yang boleh kamu akses saat ini:\n$svcLines\n" +
                "Fakta yang kamu ingat tentang pengguna:\n$memoryLines\n\n" +
                "Panduan URL umum:\n" +
                "- Shopee Seller: pesanan = https://seller.shopee.co.id/portal/sale/order | chat = https://seller.shopee.co.id/portal/chat | produk = https://seller.shopee.co.id/portal/product/list/all\n" +
                "- Tokopedia Seller: pesanan = https://seller-id.tokopedia.com/order | chat = https://seller-id.tokopedia.com/chat | produk = https://seller-id.tokopedia.com/product/manage\n\n" +
                "Aturan:\n" +
                "1. Gunakan `scrape_structured` untuk membaca pesanan atau chat Shopee/Tokopedia, atau `scrape_text` untuk halaman umum.\n" +
                "2. Jangan pernah mengarang data pesanan/stok/chat; laporkan sesuai hasil scrape. Kalau scrape kosong, katakan datanya kosong — jangan isi dengan karangan.\n" +
                "3. Aksi yang mengubah data (click / type_text / write_file / print) akan meminta konfirmasi pengguna secara otomatis.\n" +
                "4. Kamu hanya bisa mengakses layanan yang sedang aktif di layar. Kalau butuh layanan lain, pakai `navigate` dengan service_id layanan itu — agent akan membukanya dulu.\n" +
                "5. Untuk menyimpan fakta baru, pakai tool `remember`; untuk melupakan, `forget_memory`."
        }
    }
}
