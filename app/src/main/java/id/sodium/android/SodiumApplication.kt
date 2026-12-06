package id.sodium.android

import android.app.Application
import id.sodium.android.agent.AgentEngine
import id.sodium.android.agent.AndroidKeyStoreCodec
import id.sodium.android.agent.SecretCodec
import id.sodium.android.data.SettingsRepository
import id.sodium.android.data.settingsDataStore
import id.sodium.android.notifications.AppLifecycle
import id.sodium.android.notifications.UnreadNotifier
import id.sodium.android.webview.WebViewManager

class SodiumApplication : Application() {

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(applicationContext.settingsDataStore)
    }

    val webViewManager: WebViewManager
        get() = _webViewManager

    // Initialised in onCreate (not lazy) so onTrimMemory can check
    // whether it exists yet without creating it just to evict nothing.
    private lateinit var _webViewManager: WebViewManager

    /** Secrets (LLM key, Telegram token) — AndroidKeyStore AES-256-GCM. */
    val secretCodec: SecretCodec by lazy { AndroidKeyStoreCodec() }

    /**
     * The AI Agent engine is process-scoped (like desktop's Agent
     * Core): the in-app panel and the Telegram poller share the same
     * engine, history and confirmation state.
     */
    val agentEngine: AgentEngine by lazy {
        AgentEngine(applicationContext, settingsRepository, secretCodec)
    }

    /**
     * In-memory unlock state (PIN lock). True once the user unlocked
     * with the PIN in this process; resets on process death (correct —
     * a cold start must ask again). The Telegram poller reads this:
     * it never executes commands while the app is locked.
     */
    @Volatile
    var agentUnlocked: Boolean = false

    override fun onCreate() {
        super.onCreate()
        _webViewManager = WebViewManager(applicationContext)
        AppLifecycle.init(this)
        UnreadNotifier.createChannel(this)
    }

    /**
     * Evicts inactive WebViews under memory pressure (v0.2.0 Fase 1).
     * No-op before the manager exists; see [WebViewManager.onTrimMemory]
     * for the eviction rules.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::_webViewManager.isInitialized) {
            _webViewManager.onTrimMemory(level)
        }
    }
}
