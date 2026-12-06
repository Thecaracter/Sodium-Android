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
import id.sodium.android.SodiumApplication
import id.sodium.android.model.DownloadRecord
import id.sodium.android.model.MuteLogic
import id.sodium.android.model.PinLock
import id.sodium.android.model.Service
import id.sodium.android.model.ServiceJson
import id.sodium.android.notifications.AppLifecycle
import id.sodium.android.notifications.UnreadNotifier
import id.sodium.android.webview.UnreadParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
) {
    val currentService: Service? get() = enabledServices.find { it.id == currentServiceId }
    val totalUnread: Int get() = unread.values.sum()
    /** Locked when a PIN is set and the app has not been unlocked yet (cold start). */
    val isLocked: Boolean get() = pinSet && !unlocked
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val sodiumApplication = application as SodiumApplication
    private val repository = sodiumApplication.settingsRepository
    private val webViewManager = sodiumApplication.webViewManager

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
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(),
    )

    init {
        refreshPermission()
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
        return true
    }

    fun clearPin() {
        viewModelScope.launch { repository.setPin(null, null) }
        unlockedFlow.value = true
    }

    fun unlock(pin: String): Boolean {
        // Salt/hash are read from the latest values held in the ViewModel.
        val ok = PinLock.verify(pin, currentPinSalt, currentPinHash)
        if (ok) unlockedFlow.value = true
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
