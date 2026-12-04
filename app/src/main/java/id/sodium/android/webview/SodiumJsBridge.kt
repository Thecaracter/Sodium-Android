package id.sodium.android.webview

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

/**
 * JavaScript bridge exposed to service WebViews as "Sodium".
 *
 * [onTitle] is invoked from a WebView background thread, so it is always
 * posted to the main thread before the callback runs.
 */
class SodiumJsBridge(private val onTitle: (String) -> Unit) {

    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onTitle(title: String) {
        mainHandler.post { onTitle(title) }
    }
}
