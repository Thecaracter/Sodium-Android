package id.sodium.android

import android.app.Application
import id.sodium.android.data.SettingsRepository
import id.sodium.android.data.settingsDataStore
import id.sodium.android.notifications.AppLifecycle
import id.sodium.android.notifications.UnreadNotifier
import id.sodium.android.webview.WebViewManager

class SodiumApplication : Application() {

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(applicationContext.settingsDataStore)
    }

    val webViewManager: WebViewManager by lazy {
        WebViewManager(applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
        AppLifecycle.init(this)
        UnreadNotifier.createChannel(this)
    }
}
