package id.sodium.android.ui

import android.Manifest
import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.sodium.android.BuildConfig
import id.sodium.android.SodiumApplication
import id.sodium.android.agent.AgentEngine
import id.sodium.android.agent.AgentToolHost
import id.sodium.android.agent.HttpTransport
import id.sodium.android.agent.LlmClient
import id.sodium.android.agent.MemoryEntry
import id.sodium.android.agent.TelegramApi
import id.sodium.android.agent.TelegramPollerService
import id.sodium.android.model.DownloadRecord
import id.sodium.android.model.MuteLogic
import id.sodium.android.model.PinLock
import id.sodium.android.model.Service
import id.sodium.android.model.ServiceJson
import id.sodium.android.notifications.AppLifecycle
import id.sodium.android.notifications.UnreadNotifier
import id.sodium.android.update.AppUpdate
import id.sodium.android.update.AppUpdater
import id.sodium.android.update.CheckResult
import id.sodium.android.webview.Adblock
import id.sodium.android.webview.UnreadParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One unread-message event for the Inbox drawer (desktop parity). */
data class InboxItem(
    val serviceId: String,
    val serviceName: String,
    val title: String,
    val count: Int,
    val timeMs: Long,
)

data class MainUiState(
    val services: List<Service> = emptyList(),
    val enabledServices: List<Service> = emptyList(),
    val currentServiceId: String = "",
    val unread: Map<String, Int> = emptyMap(),
    val notificationsEnabled: Boolean = true,
    val hasNotificationPermission: Boolean = false,
    val notificationPermissionAsked: Boolean = false,
    val isReady: Boolean = false,
    val showNames: Boolean = false,
    val iconSizePx: Int = 48,
    val muteUntilMs: Long = 0L,
    val isMuted: Boolean = false,
    val pinSet: Boolean = false,
    val unlocked: Boolean = false,
    val inboxItems: List<InboxItem> = emptyList(),
    val downloads: List<DownloadRecord> = emptyList(),
    val adblockEnabled: Boolean = true,
    val adblockVersion: String = "1.1.0",
    val adblockLastCheck: Long = 0L,
    val autoUpdateEnabled: Boolean = true,
    val updateLastCheck: Long = 0L,
) {
    val currentService: Service? get() = enabledServices.find { it.id == currentServiceId }
    val totalUnread: Int get() = unread.values.sum()
    /** Locked when a PIN is set and the app has not been unlocked yet (cold start). */
    val isLocked: Boolean get() = pinSet && !unlocked
}

/** State of the in-app auto-update flow (Settings → Data & Tentang + topbar). */
sealed interface UpdateState {
    /** Nothing checked yet, or the user dismissed the result. */
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val latestVersion: String) : UpdateState
    data class Available(val release: AppUpdate.ReleaseInfo) : UpdateState
    data class Failed(val message: String, val rateLimited: Boolean = false) : UpdateState
    /** Android "install unknown apps" permission is not granted yet. */
    data class NeedInstallPermission(val release: AppUpdate.ReleaseInfo) : UpdateState
    data class Downloading(
        val release: AppUpdate.ReleaseInfo,
        /** 0..1, or null while the total size is unknown. */
        val progress: Float?,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateState
    /** APK downloaded and verified — tap to open the system installer. */
    data class ReadyToInstall(val release: AppUpdate.ReleaseInfo) : UpdateState
}

/** Agent settings as shown in Settings → Agent (secrets never leave this as plaintext). */
data class AgentConfigUi(
    val enabled: Boolean = false,
    val apiBase: String = "",
    val model: String = "",
    val apiKeySet: Boolean = false,
    val tgTokenSet: Boolean = false,
    val tgChatId: Long? = null,
    val memories: List<MemoryEntry> = emptyList(),
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val sodiumApplication = application as SodiumApplication
    private val repository = sodiumApplication.settingsRepository
    private val webViewManager = sodiumApplication.webViewManager
    private val secretCodec = sodiumApplication.secretCodec

    /** The process-scoped agent engine (shared with the Telegram poller). */
    val agentEngine: AgentEngine get() = sodiumApplication.agentEngine

    val agentConfig: StateFlow<AgentConfigUi> = combine(
        repository.agentEnabled,
        repository.agentApiBase,
        repository.agentModel,
        repository.agentApiKeyEnc,
        repository.agentTgTokenEnc,
        repository.agentTgChatId,
        repository.agentMemories,
    ) { flows ->
        @Suppress("UNCHECKED_CAST")
        AgentConfigUi(
            enabled = flows[0] as Boolean,
            apiBase = flows[1] as String,
            model = flows[2] as String,
            apiKeySet = (flows[3] as String).isNotBlank(),
            tgTokenSet = (flows[4] as String).isNotBlank(),
            tgChatId = (flows[5] as String).toLongOrNull(),
            memories = flows[6] as List<MemoryEntry>,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AgentConfigUi(),
    )

    /** Models fetched from GET {base}/models, and the last fetch error. */
    val agentModels = MutableStateFlow<List<String>>(emptyList())
    val agentModelsError = MutableStateFlow<String?>(null)
    val agentBotName = MutableStateFlow<String?>(null)

    /** Last Adblock update check result (shown in Settings → Adblock). */
    val adblockUpdateStatus = MutableStateFlow<String?>(null)

    /** In-app auto-update state (shown in Settings → Data & Tentang + dialog). */
    val updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)

    // Starts empty on purpose: the first combine emission must resolve to
    // the last-used service from DataStore, not to a default. On a fresh
    // install there is no last service, so the current id stays "" and
    // the Welcome screen shows — v0.2.0 parity change: the app no longer
    // auto-opens WhatsApp on first run (desktop shows its welcome screen).
    private val currentServiceIdFlow = MutableStateFlow("")
    private val unreadFlow = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val hasNotificationPermissionFlow = MutableStateFlow(false)
    private val unlockedFlow = MutableStateFlow(false)
    private val inboxFlow = MutableStateFlow<List<InboxItem>>(emptyList())

    val uiState: StateFlow<MainUiState> = combine(
        repository.services,
        repository.notificationsEnabled,
        repository.lastServiceId,
        repository.notificationPermissionAsked,
        repository.showNames,
        repository.iconSizePx,
        repository.muteUntilMs,
        repository.pinSalt,
        repository.pinHash,
        repository.downloads,
        currentServiceIdFlow,
        unreadFlow,
        hasNotificationPermissionFlow,
        unlockedFlow,
        inboxFlow,
        repository.adblockEnabled,
        repository.adblockVersion,
        repository.adblockLastCheck,
        repository.autoUpdateEnabled,
        repository.updateLastCheck,
    ) { flows ->
        @Suppress("UNCHECKED_CAST")
        val services = flows[0] as List<Service>
        val notificationsEnabled = flows[1] as Boolean
        val lastServiceId = flows[2] as String?
        val notificationPermissionAsked = flows[3] as Boolean
        val showNames = flows[4] as Boolean
        val iconSizePx = flows[5] as Int
        val muteUntilMs = flows[6] as Long
        val pinSalt = flows[7] as String?
        val pinHash = flows[8] as String?
        val downloads = flows[9] as List<DownloadRecord>
        val currentServiceId = flows[10] as String
        val unread = flows[11] as Map<String, Int>
        val hasNotificationPermission = flows[12] as Boolean
        val unlocked = flows[13] as Boolean
        val inboxItems = flows[14] as List<InboxItem>
        val adblockEnabled = flows[15] as Boolean
        val adblockVersion = flows[16] as String
        val adblockLastCheck = flows[17] as Long
        val autoUpdateEnabled = flows[18] as Boolean
        val updateLastCheck = flows[19] as Long

        val enabledServices = services.filter { it.enabled }
        // Only restore the last-used service; never invent one. "" means
        // "no service selected yet" -> Welcome screen.
        val resolvedCurrentServiceId = when {
            currentServiceId.isNotEmpty() && enabledServices.any { it.id == currentServiceId } ->
                currentServiceId
            lastServiceId != null && enabledServices.any { it.id == lastServiceId } ->
                lastServiceId
            else -> ""
        }

        MainUiState(
            services = services,
            enabledServices = enabledServices,
            currentServiceId = resolvedCurrentServiceId,
            unread = unread,
            notificationsEnabled = notificationsEnabled,
            hasNotificationPermission = hasNotificationPermission,
            notificationPermissionAsked = notificationPermissionAsked,
            isReady = true,
            showNames = showNames,
            iconSizePx = iconSizePx,
            muteUntilMs = muteUntilMs,
            isMuted = MuteLogic.isMuted(muteUntilMs, System.currentTimeMillis()),
            pinSet = !pinSalt.isNullOrEmpty() && !pinHash.isNullOrEmpty(),
            unlocked = unlocked,
            inboxItems = inboxItems,
            downloads = downloads,
            adblockEnabled = adblockEnabled,
            adblockVersion = adblockVersion,
            adblockLastCheck = adblockLastCheck,
            autoUpdateEnabled = autoUpdateEnabled,
            updateLastCheck = updateLastCheck,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(),
    )

    init {
        refreshPermission()
        maybeAutoCheckAppUpdate()
        webViewManager.onDownload = { url, fileName, _ -> onDownloadStarted(url, fileName) }
        viewModelScope.launch {
            AppLifecycle.isForeground.collect { isForeground ->
                if (isForeground) {
                    webViewManager.resumeActive()
                } else {
                    webViewManager.pauseAll()
                }
            }
        }
        // Keep the eviction guard in step with the pinned set.
        viewModelScope.launch {
            repository.services.collect { services ->
                webViewManager.pinnedIds = services.filter { it.pinned }.map { it.id }.toSet()
            }
        }
    }

    // --- AI Agent host + Adblock sync ---

    private val agentToolHost = object : AgentToolHost {
        override suspend fun activeService(): Service? = uiState.value.currentService
        override suspend fun allServices(): List<Service> = uiState.value.services
        override suspend fun selectService(id: String) {
            withContext(Dispatchers.Main) { this@MainViewModel.selectService(id) }
        }
        override suspend fun evalJs(serviceId: String, js: String): String? =
            webViewManager.evalJs(serviceId, js)
        override suspend fun loadUrl(serviceId: String, url: String) {
            webViewManager.loadUrl(serviceId, url)
        }
        override suspend fun screenshot(serviceId: String): ByteArray? =
            webViewManager.screenshotPng(serviceId)
        override suspend fun printService(serviceId: String): Boolean =
            webViewManager.printService(serviceId)
        override fun isLocked(): Boolean = uiState.value.isLocked
    }

    init {
        agentEngine.toolHost = agentToolHost
        // Adblock config -> WebViewManager, kept in step with Settings.
        viewModelScope.launch {
            repository.adblockEnabled.collect { enabled ->
                webViewManager.adblockEnabled = enabled
                reinjectAdblock()
            }
        }
        viewModelScope.launch {
            repository.adblockScript.collect { script ->
                webViewManager.adblockDownloadedScript = script.ifBlank { null }
                reinjectAdblock()
            }
        }
        viewModelScope.launch {
            repository.services.collect { services ->
                webViewManager.adblockServiceIds =
                    services.filter { it.adblock }.map { it.id }.toSet()
                reinjectAdblock()
            }
        }
        // Telegram poller follows agent enable + token.
        viewModelScope.launch {
            repository.agentEnabled.collect { updateTelegramService() }
        }
        viewModelScope.launch {
            repository.agentTgTokenEnc.collect { updateTelegramService() }
        }
    }

    private fun reinjectAdblock() {
        // viewModelScope runs on Main, so injectAdblock's main-thread
        // check holds; only live YouTube WebViews qualify.
        for (id in webViewManager.createdIds) {
            webViewManager.injectAdblock(id)
        }
    }

    private fun updateTelegramService() {
        viewModelScope.launch {
            val enabled = repository.agentEnabled.first()
            val tokenSet = repository.agentTgTokenEnc.first().isNotBlank()
            val context: Context = getApplication()
            val intent = Intent(context, TelegramPollerService::class.java)
            if (enabled && tokenSet) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.stopService(intent)
            }
        }
    }

    override fun onCleared() {
        webViewManager.destroyAll()
        super.onCleared()
    }

    fun refreshPermission() {
        hasNotificationPermissionFlow.value = if (Build.VERSION.SDK_INT < 33) {
            true
        } else {
            ContextCompat.checkSelfPermission(
                getApplication(),
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    // --- Services: select / add / manage (desktop picker + Kelola) ---

    fun selectService(id: String) {
        if (uiState.value.enabledServices.any { it.id == id }) {
            currentServiceIdFlow.value = id
            webViewManager.setActive(id)
            // Opening a service marks its inbox items as read.
            inboxFlow.value = inboxFlow.value.filter { it.serviceId != id }
            viewModelScope.launch { repository.setLastServiceId(id) }
        }
    }

    fun addService(service: Service) {
        viewModelScope.launch {
            val current = uiState.value.services
            val id = ServiceJson.nextCopyId(current.map { it.id }.toSet(), service.id)
            val name = ServiceJson.nextCopyName(current.map { it.name }.toSet(), service.name)
            repository.saveServices(current + service.copy(id = id, name = name))
            repository.setOnboardingCompleted()
            selectService(id)
        }
    }

    /** User explicitly skipped the picker ("Lewati") — stay empty, don't re-seed. */
    fun markOnboardingComplete() {
        viewModelScope.launch { repository.setOnboardingCompleted() }
    }

    /**
     * "Hapus semua layanan" (Manage): remove every service and stay
     * empty. Android WebViews share one cookie store, so merely
     * dropping the WebViews would leave logins behind — the cookies
     * are removed too, making this a real reset. Onboarding is marked
     * done so a later launch does not re-seed anything.
     */
    fun clearAllServices() {
        for (service in uiState.value.services) {
            UnreadNotifier.cancel(getApplication(), service.id)
        }
        webViewManager.destroyAll()
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        android.webkit.CookieManager.getInstance().flush()
        currentServiceIdFlow.value = ""
        inboxFlow.value = emptyList()
        viewModelScope.launch {
            repository.saveServices(emptyList())
            repository.setLastServiceId(null)
            repository.setOnboardingCompleted()
        }
    }

    fun updateService(updated: Service) {
        viewModelScope.launch {
            val current = uiState.value.services
            val old = current.find { it.id == updated.id } ?: return@launch
            repository.saveServices(current.map { if (it.id == updated.id) updated else it })
            // A changed URL means a new session: drop the old WebView.
            if (old.url != updated.url) webViewManager.remove(updated.id)
        }
    }

    fun deleteService(id: String) {
        viewModelScope.launch {
            val current = uiState.value.services
            repository.saveServices(current.filter { it.id != id })
            if (uiState.value.currentServiceId == id) {
                currentServiceIdFlow.value = ""
                repository.setLastServiceId(null)
            }
        }
        UnreadNotifier.cancel(getApplication(), id)
        webViewManager.remove(id)
    }

    fun duplicateService(id: String) {
        viewModelScope.launch {
            val current = uiState.value.services
            val source = current.find { it.id == id } ?: return@launch
            val newId = ServiceJson.nextCopyId(current.map { it.id }.toSet(), id)
            val newName = ServiceJson.nextCopyName(current.map { it.name }.toSet(), source.name)
            val copy = source.copy(id = newId, name = newName, pinned = false)
            val index = current.indexOf(source)
            val updated = current.toMutableList().apply { add(index + 1, copy) }
            repository.saveServices(updated)
        }
    }

    fun moveService(id: String, up: Boolean) {
        viewModelScope.launch {
            val current = uiState.value.services.toMutableList()
            val index = current.indexOfFirst { it.id == id }
            val target = if (up) index - 1 else index + 1
            if (index < 0 || target < 0 || target >= current.size) return@launch
            val item = current.removeAt(index)
            current.add(target, item)
            repository.saveServices(current)
        }
    }

    fun togglePin(id: String, pinned: Boolean) {
        viewModelScope.launch {
            repository.saveServices(
                uiState.value.services.map { if (it.id == id) it.copy(pinned = pinned) else it },
            )
        }
    }

    fun toggleService(id: String, enabled: Boolean) {
        viewModelScope.launch { repository.setServiceEnabled(id, enabled) }
        if (!enabled) {
            UnreadNotifier.cancel(getApplication(), id)
            webViewManager.remove(id)
            if (uiState.value.currentServiceId == id) {
                currentServiceIdFlow.value = ""
            }
        }
    }

    // --- Zoom / reload (topbar) ---

    fun reloadActive() {
        webViewManager.reloadActive()
    }

    fun setZoomForCurrent(zoom: Float) {
        val service = uiState.value.currentService ?: return
        val clamped = zoom.coerceIn(0.5f, 2f)
        webViewManager.setZoom(service.id, clamped)
        viewModelScope.launch {
            repository.saveServices(
                uiState.value.services.map {
                    if (it.id == service.id) it.copy(zoom = clamped) else it
                },
            )
        }
    }

    fun resetZoomForCurrent() = setZoomForCurrent(1f)

    // --- Mute (Mode Senyap) ---

    fun setMuteUntil(untilMs: Long) {
        viewModelScope.launch { repository.setMuteUntilMs(untilMs) }
    }

    fun endMute() = setMuteUntil(MuteLogic.OFF)

    // --- Notifications / settings ---

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setNotificationsEnabled(enabled) }
        if (!enabled) {
            for (service in uiState.value.enabledServices) {
                UnreadNotifier.cancel(getApplication(), service.id)
            }
        }
    }

    fun setShowNames(show: Boolean) {
        viewModelScope.launch { repository.setShowNames(show) }
    }

    fun setIconSizePx(px: Int) {
        viewModelScope.launch { repository.setIconSizePx(px) }
    }

    fun markNotificationPermissionAsked() {
        viewModelScope.launch { repository.setNotificationPermissionAsked() }
    }

    fun markInboxRead() {
        inboxFlow.value = emptyList()
    }

    // --- PIN lock ---

    fun setPin(pin: String): Boolean {
        if (!PinLock.isValidPin(pin)) return false
        val salt = PinLock.generateSalt()
        viewModelScope.launch { repository.setPin(salt, PinLock.hash(pin, salt)) }
        unlockedFlow.value = true
        sodiumApplication.agentUnlocked = true
        return true
    }

    fun clearPin() {
        viewModelScope.launch { repository.setPin(null, null) }
        unlockedFlow.value = true
        sodiumApplication.agentUnlocked = true
    }

    fun unlock(pin: String): Boolean {
        // Salt/hash are read from the latest values held in the ViewModel.
        val ok = PinLock.verify(pin, currentPinSalt, currentPinHash)
        if (ok) {
            unlockedFlow.value = true
            sodiumApplication.agentUnlocked = true
        }
        return ok
    }

    // Latest PIN material, kept in step with the repository flows.
    private var currentPinSalt: String? = null
    private var currentPinHash: String? = null

    init {
        viewModelScope.launch {
            repository.pinSalt.collect { currentPinSalt = it }
        }
        viewModelScope.launch {
            repository.pinHash.collect { currentPinHash = it }
        }
    }

    // --- Downloads ---

    private fun onDownloadStarted(url: String, fileName: String) {
        val context: Context = getApplication()
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(fileName)
                .setDescription("Sodium")
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
                )
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
        } catch (_: Exception) {
            // DownloadManager unavailable (e.g. disabled by the device):
            // still record the attempt so the panel is honest about it.
        }
        val record = DownloadRecord(
            id = System.currentTimeMillis().toString(),
            fileName = fileName,
            url = url,
            timeMs = System.currentTimeMillis(),
        )
        viewModelScope.launch {
            val current = uiState.value.downloads
            repository.saveDownloads((listOf(record) + current).take(50))
        }
    }

    fun openDownloadsFolder(context: Context) {
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            // No downloads UI on this device; nothing else to open.
        }
    }

    fun openReleasesPage(context: Context) {
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://github.com/Thecaracter/Sodium-Android/releases"),
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.startActivity(intent)
    }

    // --- AI Agent (panel + Settings → Agent) ---

    fun sendAgentMessage(text: String) {
        agentEngine.send(text, "panel")
    }

    fun abortAgent() {
        agentEngine.abort()
    }

    fun answerAgentConfirm(id: String, approved: Boolean) {
        agentEngine.answerConfirm(id, approved)
    }

    fun clearAgentHistory() {
        agentEngine.clearHistory()
    }

    fun deleteAgentMemory(id: String) {
        viewModelScope.launch { agentEngine.deleteMemory(id) }
    }

    fun clearAgentMemories() {
        viewModelScope.launch { agentEngine.deleteAllMemories() }
    }

    fun setAgentEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setAgentEnabled(enabled) }
    }

    fun setAgentApiBase(base: String) {
        viewModelScope.launch { repository.setAgentApiBase(base) }
    }

    /** Encrypt + store the LLM API key. False when encryption failed (KeyStore unavailable). */
    fun setAgentApiKey(key: String): Boolean {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            viewModelScope.launch { repository.setAgentApiKeyEnc("") }
            return true
        }
        val encrypted = try {
            secretCodec.encrypt(trimmed)
        } catch (_: Exception) {
            return false
        }
        viewModelScope.launch { repository.setAgentApiKeyEnc(encrypted) }
        return true
    }

    fun setAgentModel(model: String) {
        viewModelScope.launch { repository.setAgentModel(model) }
    }

    fun fetchAgentModels() {
        agentModelsError.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val config = try {
                agentEngine.configSnapshot()
            } catch (e: Exception) {
                agentModelsError.value = "Gagal membaca konfigurasi: ${e.message}"
                return@launch
            }
            if (config.apiBase.isBlank() || config.apiKey.isBlank()) {
                agentModelsError.value = "Isi API Base URL dan API Key dulu."
                return@launch
            }
            try {
                agentModels.value = LlmClient.fetchModels(config.apiBase, config.apiKey)
                if (agentModels.value.isEmpty()) {
                    agentModelsError.value = "Tidak ada model chat di endpoint ini."
                }
            } catch (e: Exception) {
                agentModelsError.value = "Gagal memuat model: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    /** Encrypt + store the Telegram bot token. False when encryption failed. */
    fun setAgentTgToken(token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            viewModelScope.launch { repository.setAgentTgTokenEnc("") }
            return true
        }
        val encrypted = try {
            secretCodec.encrypt(trimmed)
        } catch (_: Exception) {
            return false
        }
        viewModelScope.launch { repository.setAgentTgTokenEnc(encrypted) }
        refreshAgentBotName()
        return true
    }

    fun refreshAgentBotName() {
        viewModelScope.launch(Dispatchers.IO) {
            val config = try {
                agentEngine.configSnapshot()
            } catch (_: Exception) {
                return@launch
            }
            if (config.tgToken.isBlank()) {
                agentBotName.value = null
                return@launch
            }
            agentBotName.value = TelegramApi.getMe(config.tgToken)
        }
    }

    /** Unbind the owner chat (the next /start binds a new one). Token is kept. */
    fun unbindAgentTelegram() {
        viewModelScope.launch { repository.setAgentTgChatId("") }
    }

    // --- Adblock (Settings → Adblock) ---

    fun setAdblockEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setAdblockEnabled(enabled) }
    }

    fun toggleServiceAdblock(id: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.saveServices(
                uiState.value.services.map { if (it.id == id) it.copy(adblock = enabled) else it },
            )
        }
    }

    /**
     * Check the repo manifest for a newer adblock script (desktop
     * behaviour: periodic check + manual button). Downloads only when
     * the manifest version is newer; the bundled script stays the
     * fallback. Result lands in [adblockUpdateStatus].
     */
    fun checkAdblockUpdate() {
        adblockUpdateStatus.value = "Memeriksa update…"
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val currentVersion = repository.adblockVersion.first()
                val manifest = HttpTransport.get(Adblock.MANIFEST_URL, emptyMap())
                val latest = Adblock.parseManifestVersion(manifest)
                repository.setAdblockLastCheck(System.currentTimeMillis())
                if (latest == null) {
                    adblockUpdateStatus.value = "Gagal membaca manifest adblock."
                } else if (Adblock.versionNewer(latest, currentVersion)) {
                    val script = HttpTransport.get(Adblock.SCRIPT_URL, emptyMap())
                    repository.saveAdblockScript(script, latest)
                    adblockUpdateStatus.value = "Adblock YouTube diperbarui ke v$latest."
                } else {
                    adblockUpdateStatus.value = "Adblock YouTube sudah versi terbaru (v$currentVersion)."
                }
            } catch (_: Exception) {
                adblockUpdateStatus.value = "Gagal memeriksa update adblock — periksa koneksi internet."
            }
        }
    }

    // --- In-app auto-update (GitHub Releases, no Play Store yet) ---

    /**
     * Manual check (Settings → Data & Tentang, topbar "Cek update"):
     * always shows the result. Automatic checks are silent unless an
     * update IS available — never nag when up to date, never force
     * an update, never download without the user tapping download.
     */
    fun checkAppUpdate() {
        if (updateState.value is UpdateState.Checking ||
            updateState.value is UpdateState.Downloading
        ) return
        viewModelScope.launch(Dispatchers.IO) { runUpdateCheck(silent = false) }
    }

    /** Once-a-day automatic check on app start (default ON). */
    fun maybeAutoCheckAppUpdate() {
        viewModelScope.launch {
            val enabled = try {
                repository.autoUpdateEnabled.first()
            } catch (_: Exception) {
                return@launch
            }
            val lastCheck = try {
                repository.updateLastCheck.first()
            } catch (_: Exception) {
                0L
            }
            if (!AppUpdate.shouldAutoCheck(enabled, lastCheck, System.currentTimeMillis())) return@launch
            withContext(Dispatchers.IO) { runUpdateCheck(silent = true) }
        }
    }

    private suspend fun runUpdateCheck(silent: Boolean) {
        if (!silent) updateState.value = UpdateState.Checking
        val result = AppUpdater.check(currentVersion = BuildConfig.VERSION_NAME)
        repository.setUpdateLastCheck(System.currentTimeMillis())
        updateState.value = when (result) {
            is CheckResult.Available -> UpdateState.Available(result.latest)
            is CheckResult.UpToDate ->
                if (silent) UpdateState.Idle else UpdateState.UpToDate(result.latest.displayVersion)
            CheckResult.NoReleases ->
                if (silent) UpdateState.Idle
                else UpdateState.Failed("Rilis ini tidak ada APK — lihat halaman rilis GitHub.")
            CheckResult.RateLimited ->
                if (silent) UpdateState.Idle
                else UpdateState.Failed(
                    "GitHub membatasi permintaan (rate limit) — coba lagi nanti.",
                    rateLimited = true,
                )
            is CheckResult.Failed ->
                if (silent) UpdateState.Idle else UpdateState.Failed(result.message)
        }
    }

    fun setAutoUpdateEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoUpdateEnabled(enabled) }
    }

    fun dismissUpdate() {
        updateState.value = UpdateState.Idle
    }

    /**
     * Download the available update with DownloadManager, then
     * verify it (size + package name) before offering install.
     * If the system "install unknown apps" permission is missing,
     * the state explains it and offers the settings page instead —
     * the user grants it there, Android does not allow asking
     * silently from the app.
     */
    fun downloadAppUpdate() {
        val release = when (val state = updateState.value) {
            is UpdateState.Available -> state.release
            is UpdateState.NeedInstallPermission -> state.release
            else -> return
        }
        if (!AppUpdater.canRequestInstalls(getApplication())) {
            updateState.value = UpdateState.NeedInstallPermission(release)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val context: Context = getApplication()
            val downloadId = AppUpdater.enqueueDownload(context, release)
            if (downloadId == -1L) {
                updateState.value = UpdateState.Failed(
                    "Gagal memulai unduhan — periksa DownloadManager di perangkat ini.",
                )
                return@launch
            }
            updateDownloadId = downloadId
            while (true) {
                val progress = AppUpdater.queryDownload(context, downloadId)
                if (progress == null) {
                    updateState.value = UpdateState.Failed("Unduhan hilang — coba lagi.")
                    return@launch
                }
                when (progress.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        updateState.value = if (AppUpdater.verifyDownload(context, release)) {
                            UpdateState.ReadyToInstall(release)
                        } else {
                            UpdateState.Failed(
                                "File update tidak lolos verifikasi (ukuran / paket tidak cocok) — tidak dipasang.",
                            )
                        }
                        return@launch
                    }
                    DownloadManager.STATUS_FAILED -> {
                        updateState.value = UpdateState.Failed("Unduhan gagal — periksa koneksi internet.")
                        return@launch
                    }
                    else -> {
                        updateState.value = UpdateState.Downloading(
                            release = release,
                            progress = progress.fraction,
                            downloadedBytes = progress.bytesSoFar,
                            totalBytes = progress.bytesTotal,
                        )
                    }
                }
                delay(500)
            }
        }
    }

    /** DownloadManager id of the in-progress update download (-1 = none). */
    private var updateDownloadId: Long = -1L

    fun cancelUpdateDownload() {
        if (updateDownloadId != -1L) {
            try {
                val manager = getApplication<Application>()
                    .getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                manager.remove(updateDownloadId)
            } catch (_: Exception) {
                // Nothing to cancel; the download may already be gone.
            }
            updateDownloadId = -1L
        }
        updateState.value = UpdateState.Idle
    }

    /** Open the system installer for the verified APK (user confirms there). */
    fun startAppUpdateInstall() {
        val state = updateState.value as? UpdateState.ReadyToInstall ?: return
        val intent = AppUpdater.installIntent(getApplication(), state.release)
        if (intent == null) {
            updateState.value = UpdateState.Failed("File update tidak ditemukan — unduh ulang.")
            return
        }
        try {
            getApplication<Application>().startActivity(intent)
        } catch (_: Exception) {
            updateState.value = UpdateState.Failed("Tidak bisa membuka installer sistem.")
        }
    }

    /** Open the system page to grant "install unknown apps". */
    fun openAppInstallSettings() {
        try {
            getApplication<Application>().startActivity(
                AppUpdater.installSettingsIntent(getApplication()),
            )
        } catch (_: Exception) {
            // No settings page on this device; the user can grant it
            // from Pengaturan > Aplikasi > Sodium > Instal aplikasi tak dikenal.
        }
    }

    // --- WebView plumbing (unchanged from Fase 1) ---

    fun pauseAllWebViews() {
        webViewManager.pauseAll()
    }

    fun resumeActiveWebView() {
        webViewManager.resumeActive()
    }

    fun onTitleReceived(serviceId: String, title: String) {
        val service = uiState.value.services.find { it.id == serviceId } ?: return
        val count = UnreadParser.parse(title)
        val previous = unreadFlow.value[serviceId] ?: 0
        if (count != previous) {
            unreadFlow.value = unreadFlow.value + (serviceId to count)
            if (count > previous && count > 0) {
                // Inbox: every rise is recorded, like desktop's inbox
                // drawer — the OS notification is the background-only part.
                val item = InboxItem(
                    serviceId = serviceId,
                    serviceName = service.name,
                    title = title,
                    count = count,
                    timeMs = System.currentTimeMillis(),
                )
                inboxFlow.value = (listOf(item) + inboxFlow.value).take(50)
            }
            if (
                UnreadNotifier.shouldNotify(
                    previous = previous,
                    current = count,
                    isBackground = !AppLifecycle.isForeground.value,
                    notificationsEnabled = uiState.value.notificationsEnabled,
                    hasPermission = uiState.value.hasNotificationPermission,
                    isMuted = uiState.value.isMuted,
                )
            ) {
                UnreadNotifier.notify(getApplication(), service, count)
            }
        }
    }

    fun webViewFor(service: Service): WebView =
        webViewManager.getOrCreate(service) { title ->
            onTitleReceived(service.id, title)
        }
}
