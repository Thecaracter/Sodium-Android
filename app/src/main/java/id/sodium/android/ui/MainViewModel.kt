package id.sodium.android.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.sodium.android.SodiumApplication
import id.sodium.android.model.Service
import id.sodium.android.model.Services
import id.sodium.android.notifications.AppLifecycle
import id.sodium.android.notifications.UnreadNotifier
import id.sodium.android.webview.UnreadParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val enabledServices: List<Service> = Services.defaults,
    val currentServiceId: String = "whatsapp",
    val unread: Map<String, Int> = emptyMap(),
    val notificationsEnabled: Boolean = true,
    val hasNotificationPermission: Boolean = false,
    val notificationPermissionAsked: Boolean = false,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val sodiumApplication = application as SodiumApplication
    private val repository = sodiumApplication.settingsRepository
    private val webViewManager = sodiumApplication.webViewManager

    private val currentServiceIdFlow = MutableStateFlow("whatsapp")
    private val unreadFlow = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val hasNotificationPermissionFlow = MutableStateFlow(false)

    val uiState: StateFlow<MainUiState> = combine(
        repository.enabledServiceIds,
        repository.notificationsEnabled,
        repository.lastServiceId,
        repository.notificationPermissionAsked,
        currentServiceIdFlow,
        unreadFlow,
        hasNotificationPermissionFlow,
    ) { flows ->
        @Suppress("UNCHECKED_CAST")
        val enabledIds = flows[0] as Set<String>
        val notificationsEnabled = flows[1] as Boolean
        val lastServiceId = flows[2] as String?
        val notificationPermissionAsked = flows[3] as Boolean
        val currentServiceId = flows[4] as String
        val unread = flows[5] as Map<String, Int>
        val hasNotificationPermission = flows[6] as Boolean

        val enabledServices = Services.defaults.filter { it.id in enabledIds }
        val resolvedCurrentServiceId = when {
            currentServiceId in enabledIds -> currentServiceId
            lastServiceId != null && lastServiceId in enabledIds -> lastServiceId
            enabledServices.isNotEmpty() -> enabledServices.first().id
            else -> ""
        }

        MainUiState(
            enabledServices = enabledServices,
            currentServiceId = resolvedCurrentServiceId,
            unread = unread,
            notificationsEnabled = notificationsEnabled,
            hasNotificationPermission = hasNotificationPermission,
            notificationPermissionAsked = notificationPermissionAsked,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(),
    )

    init {
        refreshPermission()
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

    fun selectService(id: String) {
        if (uiState.value.enabledServices.any { it.id == id }) {
            currentServiceIdFlow.value = id
            viewModelScope.launch {
                repository.setLastServiceId(id)
            }
        }
    }

    fun toggleService(id: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.setServiceEnabled(id, enabled)
        }
        if (!enabled) {
            UnreadNotifier.cancel(getApplication(), id)
            webViewManager.remove(id)
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setNotificationsEnabled(enabled)
        }
        if (!enabled) {
            for (service in uiState.value.enabledServices) {
                UnreadNotifier.cancel(getApplication(), service.id)
            }
        }
    }

    fun markNotificationPermissionAsked() {
        viewModelScope.launch {
            repository.setNotificationPermissionAsked()
        }
    }

    fun onTitleReceived(serviceId: String, title: String) {
        val service = Services.defaults.find { it.id == serviceId } ?: return
        val count = UnreadParser.parse(title)
        val previous = unreadFlow.value[serviceId] ?: 0
        if (count != previous) {
            unreadFlow.value = unreadFlow.value + (serviceId to count)
            if (
                UnreadNotifier.shouldNotify(
                    previous = previous,
                    current = count,
                    isBackground = !AppLifecycle.isForeground.value,
                    notificationsEnabled = uiState.value.notificationsEnabled,
                    hasPermission = uiState.value.hasNotificationPermission,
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
