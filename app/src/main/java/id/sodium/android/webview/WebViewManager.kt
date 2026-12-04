package id.sodium.android.webview

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import id.sodium.android.model.Service

/**
 * Owns one long-lived [WebView] per service (Sodium model: a WebView per
 * service is created once and kept alive).
 *
 * All WebView calls must happen on the main thread; [getOrCreate],
 * [remove] and [destroyAll] enforce this with a check.
 */
class WebViewManager(context: Context) {

    // Application context only — never hold an Activity context (anti-leak).
    private val appContext: Context = context.applicationContext

    private val webViews = mutableMapOf<String, WebView>()

    fun getOrCreate(service: Service, onTitle: (String) -> Unit): WebView {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.getOrCreate must be called on the main thread"
        }
        webViews[service.id]?.let { return it }

        val webView = WebView(appContext).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                setSupportMultipleWindows(false)
                userAgentString = DESKTOP_UA
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(SodiumJsBridge(onTitle), "Sodium")
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (title != null) {
                        onTitle(title)
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val url = request?.url?.toString() ?: return false
                    return if (UrlUtils.isExternalUrl(service.url, url)) {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        appContext.startActivity(intent)
                        true
                    } else {
                        false
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    view?.evaluateJavascript(TITLE_OBSERVER_JS, null)
                }
            }
        }

        webViews[service.id] = webView
        webView.loadUrl(service.url)
        return webView
    }

    fun remove(id: String) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.remove must be called on the main thread"
        }
        val webView = webViews.remove(id) ?: return
        webView.stopLoading()
        webView.destroy()
    }

    fun destroyAll() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.destroyAll must be called on the main thread"
        }
        val all = webViews.values.toList()
        webViews.clear()
        for (webView in all) {
            webView.stopLoading()
            webView.destroy()
        }
    }

    companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        const val TITLE_OBSERVER_JS =
            """(function(){if(window.__sodiumTitleObserver)return;window.__sodiumTitleObserver=true;var last=document.title;function report(){if(document.title!==last){last=document.title;try{Sodium.onTitle(document.title);}catch(e){}} } new MutationObserver(report).observe(document.querySelector('title')||document.head,{subtree:true,childList:true,characterData:true}); setInterval(report,2000);})();"""
    }
}
