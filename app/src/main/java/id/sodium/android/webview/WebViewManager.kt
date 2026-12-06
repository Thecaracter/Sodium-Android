package id.sodium.android.webview

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.print.PrintManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import id.sodium.android.model.Service
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Owns one long-lived [WebView] per service (Sodium model: a WebView per
 * service is created once and kept alive).
 *
 * v0.2.0 Fase 1 — lazy lifecycle:
 * - A WebView is created only when its service is first selected
 *   ([LazyWebViewRegistry]); cold start loads exactly one WebView. Once
 *   created, a WebView is kept alive across switches, so login sessions
 *   survive switching — lazy means delayed creation, not destroy-on-switch.
 * - Only the active WebView runs: [setActive] pauses the previously active
 *   one (`onPause()`), [pauseAll] pauses everything when the app leaves the
 *   foreground, [resumeActive] resumes only the active one on return.
 *   `pauseTimers()` is global to all WebViews, so [applyPauseState] always
 *   pauses the inactive ones first and resumes the active one last; the
 *   inactive ones stay frozen through their own `onPause()`.
 * - The old per-WebView `setInterval(report, 2000)` title poll is gone.
 *   Title changes are reported by the `MutationObserver` in the active
 *   WebView (a paused WebView's JS does not run, so inactive services do
 *   not wake the app), by `WebChromeClient.onReceivedTitle` on navigation,
 *   and by a one-time [refreshActiveTitle] (via `WebView.title`) when the
 *   user switches services. Consequence, accepted in the v0.2.0 plan:
 *   badges for inactive services are no longer updated in real time;
 *   OS notifications remain the signal for new messages while a service
 *   is not being viewed.
 * - [onTrimMemory] evicts inactive WebViews under memory pressure only
 *   (level `TRIM_MEMORY_MODERATE` or above, oldest-unused first, never the
 *   active one, never on a timer). Eviction destroys the WebView object
 *   only: cookies and WebView storage live in the app data directory and
 *   survive, so an evicted service reloads with its session intact.
 *
 * All WebView calls must happen on the main thread; the public methods
 * enforce this with a check.
 */
class WebViewManager(context: Context) {

    // Application context only — never hold an Activity context (anti-leak).
    private val appContext: Context = context.applicationContext

    private val webViews = mutableMapOf<String, WebView>()
    private val titleCallbacks = mutableMapOf<String, (String) -> Unit>()
    private val registry = LazyWebViewRegistry()
    private val servicesById = mutableMapOf<String, Service>()

    /** Called when a page starts a download — full session context included. */
    var onDownload: ((WebDownload) -> Unit)? = null

    /** Ids that must never be evicted (pinned services) — set by the ViewModel. */
    var pinnedIds: Set<String> = emptySet()

    /**
     * Adblock config — set by the ViewModel from Settings + services:
     * global switch + ids of services that opted in. The script text
     * is the downloaded one when set, else the bundled v1.1.0 copy
     * from assets (loaded lazily, cached).
     */
    var adblockEnabled: Boolean = true
    var adblockServiceIds: Set<String> = emptySet()
    var adblockDownloadedScript: String? = null
    private var bundledAdblockScript: String? = null

    private fun adblockScriptText(): String? {
        adblockDownloadedScript?.takeIf { it.isNotBlank() }?.let { return it }
        bundledAdblockScript?.let { return it }
        return try {
            appContext.assets.open("adblock/youtube.js").bufferedReader().use { it.readText() }
                .also { bundledAdblockScript = it }
        } catch (_: Exception) {
            null
        }
    }

    /** Inject the YouTube adblock script into [id] if it qualifies — no-op otherwise. */
    fun injectAdblock(id: String) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.injectAdblock must be called on the main thread"
        }
        val service = servicesById[id] ?: return
        if (!adblockEnabled || id !in adblockServiceIds || !Adblock.isYouTubeService(service)) return
        val script = adblockScriptText() ?: return
        webViews[id]?.evaluateJavascript(script, null)
    }

    /** Ids of WebViews that currently exist (created, not yet destroyed). */
    val createdIds: Set<String>
        get() = registry.createdIds

    /** Id of the WebView currently shown, or null before the first one is created. */
    val activeId: String?
        get() = registry.activeId

    fun getOrCreate(service: Service, onTitle: (String) -> Unit): WebView {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.getOrCreate must be called on the main thread"
        }
        titleCallbacks[service.id] = onTitle
        servicesById[service.id] = service
        if (registry.request(service.id, nowMs())) {
            val webView = createWebView(service, onTitle)
            webViews[service.id] = webView
            webView.loadUrl(service.url)
        }
        setActive(service.id)
        return webViews.getValue(service.id)
    }

    /**
     * Makes [id] the active (running) WebView, pausing the previously
     * active one. No-op when no WebView exists for [id] yet — it will be
     * activated by [getOrCreate] when it is first created.
     */
    fun setActive(id: String) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.setActive must be called on the main thread"
        }
        if (!registry.isCreated(id)) return
        registry.activate(id, nowMs())
        applyPauseState()
        refreshActiveTitle()
    }

    /** Pauses every WebView (app leaving the foreground). */
    fun pauseAll() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.pauseAll must be called on the main thread"
        }
        registry.pauseAll()
        for (webView in webViews.values) {
            webView.onPause()
        }
        // pauseTimers() is global to all WebViews; one call is enough.
        webViews.values.firstOrNull()?.pauseTimers()
    }

    /** Resumes only the active WebView (app returning to the foreground). */
    fun resumeActive() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.resumeActive must be called on the main thread"
        }
        val id = registry.resumeActive() ?: return
        webViews[id]?.let {
            it.onResume()
            it.resumeTimers()
        }
        refreshActiveTitle()
    }

    /** Reads the active WebView's current title once and reports it. */
    fun refreshActiveTitle() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.refreshActiveTitle must be called on the main thread"
        }
        val id = registry.activeId ?: return
        val title = webViews[id]?.title?.takeIf { it.isNotEmpty() } ?: return
        titleCallbacks[id]?.invoke(title)
    }

    /**
     * Evicts inactive WebViews under memory pressure, oldest-unused first.
     * Called from `Application.onTrimMemory`. No-op below
     * `TRIM_MEMORY_MODERATE`; the active WebView is never evicted.
     */
    fun onTrimMemory(level: Int) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.onTrimMemory must be called on the main thread"
        }
        if (level < ComponentCallbacks2.TRIM_MEMORY_MODERATE) return
        for (id in registry.evictCandidates(level, pinnedIds)) {
            remove(id)
        }
    }

    /** Reloads the active service (topbar reload button, desktop parity). */
    fun reloadActive() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.reloadActive must be called on the main thread"
        }
        val id = registry.activeId ?: return
        webViews[id]?.reload()
    }

    /** Load a URL in an existing WebView (agent `navigate`). */
    suspend fun loadUrl(id: String, url: String) = withContext(Dispatchers.Main) {
        webViews[id]?.loadUrl(url)
    }

    /**
     * Sets the active service's zoom (desktop per-service zoom).
     * Implemented with `WebSettings.textZoom` (percent) — the supported
     * per-WebView zoom on Android; it scales page text, which is what
     * the chat services are made of. Applied on creation too, from
     * [Service.zoom].
     */
    fun setZoom(id: String, zoom: Float) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.setZoom must be called on the main thread"
        }
        val percent = (zoom * 100f).toInt().coerceIn(50, 200)
        webViews[id]?.settings?.textZoom = percent
    }

    fun remove(id: String) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.remove must be called on the main thread"
        }
        val webView = webViews.remove(id) ?: return
        registry.remove(id)
        titleCallbacks.remove(id)
        servicesById.remove(id)
        webView.stopLoading()
        webView.destroy()
    }

    fun destroyAll() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebViewManager.destroyAll must be called on the main thread"
        }
        val all = webViews.values.toList()
        webViews.clear()
        titleCallbacks.clear()
        servicesById.clear()
        registry.clear()
        for (webView in all) {
            webView.stopLoading()
            webView.destroy()
        }
    }

    // --- AI Agent hooks (desktop agent.rs: eval_service_js / capture) ---
    //
    // All of these switch to the main thread themselves, so the agent
    // engine can call them from a background coroutine. They only ever
    // touch the WebView the caller names; the engine restricts tools
    // to the *active* service (no background-WebView scraping).

    /** Current URL + title of a WebView, or null when it does not exist. */
    fun currentUrlAndTitle(id: String): Pair<String, String>? {
        val webView = webViews[id] ?: return null
        return (webView.url ?: "") to (webView.title ?: "")
    }

    /**
     * Evaluate JS in a WebView and return the raw result string (the
     * value `evaluateJavascript` hands back: JSON-quoted for strings,
     * "null" for null). Returns null on timeout or when the WebView
     * does not exist. A paused WebView's JS does not run — callers
     * must only eval the active service.
     */
    suspend fun evalJs(id: String, js: String, timeoutMs: Long = 15_000L): String? =
        withContext(Dispatchers.Main) {
            val webView = webViews[id] ?: return@withContext null
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    try {
                        webView.evaluateJavascript(js) { result ->
                            if (cont.isActive) cont.resume(result)
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }

    /** Capture the visible area of a WebView as PNG bytes, or null. */
    suspend fun screenshotPng(id: String): ByteArray? = withContext(Dispatchers.Main) {
        val webView = webViews[id] ?: return@withContext null
        try {
            val width = webView.width.coerceAtMost(2048)
            val height = webView.height.coerceAtMost(4096)
            if (width <= 0 || height <= 0) return@withContext null
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            webView.draw(canvas)
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    /** Open the Android print dialog for a WebView (agent print_page). */
    suspend fun printService(id: String): Boolean = withContext(Dispatchers.Main) {
        val webView = webViews[id] ?: return@withContext false
        val service = servicesById[id]
        try {
            val printManager =
                appContext.getSystemService(Context.PRINT_SERVICE) as PrintManager
            val adapter = webView.createPrintDocumentAdapter("Sodium - ${service?.name ?: id}")
            printManager.print("Sodium - ${service?.name ?: id}", adapter, null)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Applies the registry's pause state to the real WebViews: inactive
     * ones are paused first (their own `onPause()` keeps them frozen), and
     * the active one is resumed last, which also re-enables the global
     * timers for it via `resumeTimers()`.
     */
    private fun applyPauseState() {
        val active = registry.activeId
        for ((id, webView) in webViews) {
            if (id == active) continue
            webView.onPause()
            webView.pauseTimers()
        }
        webViews[active]?.let {
            it.onResume()
            it.resumeTimers()
        }
    }

    private fun createWebView(service: Service, onTitle: (String) -> Unit): WebView {
        return WebView(appContext).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                setSupportMultipleWindows(false)
                userAgentString = DESKTOP_UA
                cacheMode = WebSettings.LOAD_DEFAULT
                // Per-service zoom persisted from the service list.
                textZoom = (service.zoom * 100f).toInt().coerceIn(50, 200)
            }
            setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                // In-app direct download (2026-12-06): Sodium pulls the
                // file straight from the link itself, with this WebView's
                // cookies + desktop User-Agent + referer — a bare request
                // would fail authenticated downloads (WhatsApp Web,
                // Instagram, Gmail attachments) with 403 / a login page.
                // Nothing here goes to DownloadManager or the system
                // Downloads folder anymore (that stays only for the
                // auto-update APK, in AppUpdater).
                val fileName = InAppDownload.fileNameFromContentDisposition(
                    contentDisposition, url, mimeType,
                )
                onDownload?.invoke(
                    WebDownload(
                        url = url,
                        fileName = fileName,
                        contentDisposition = contentDisposition,
                        mimeType = mimeType,
                        contentLength = contentLength,
                        userAgent = userAgent,
                        cookie = try {
                            CookieManager.getInstance().getCookie(url)
                        } catch (_: Exception) {
                            null
                        },
                        referer = webViews[service.id]?.url,
                    ),
                )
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
                    // YouTube Adblock: inject on every (re)load of a
                    // qualifying service. YouTube is a SPA — the script's
                    // own MutationObserver + interval covers in-app
                    // navigations after this first injection.
                    view?.let { injectAdblock(service.id) }
                }
            }
        }
    }

    private fun nowMs(): Long = SystemClock.uptimeMillis()

    companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        /**
         * Reports title changes from the active WebView only.
         *
         * v0.2.0 Fase 1: the old `setInterval(report, 2000)` poll was removed.
         * A `MutationObserver` fires only when the title actually changes,
         * and a paused WebView's JavaScript does not run at all, so inactive
         * services no longer wake the app every 2 seconds. The title is also
         * read once on service switch via `WebView.title`.
         */
        const val TITLE_OBSERVER_JS =
            """(function(){if(window.__sodiumTitleObserver)return;window.__sodiumTitleObserver=true;var last=document.title;function report(){if(document.title!==last){last=document.title;try{Sodium.onTitle(document.title);}catch(e){}} } new MutationObserver(report).observe(document.querySelector('title')||document.head,{subtree:true,childList:true,characterData:true});})();"""
    }
}
