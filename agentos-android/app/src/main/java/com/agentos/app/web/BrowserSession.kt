package com.agentos.app.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Message
import android.util.Log
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.agentos.core.web.WebAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "BrowserSession"
private const val PREFS = "agentos_browser"
private const val KEY_HTTP_HOSTS = "allowed_http_hosts"

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — AgentOS's browser: tabs of Android System WebView,
 * owned here (not by the Compose screen) so the voice tools and the screen act on the same pages
 * and tabs survive the screen closing. Main thread only, like WebView itself.
 *
 * Hardening, all in [configure]:
 * - No JavaScript bridge into the app; page text is read with evaluateJavascript only.
 * - No file/content URL access; Safe Browsing on; mixed content never allowed.
 * - Site permission requests (camera, mic, location, MIDI…) are denied with a notice.
 * - Only http(s) pages load. `tel:` goes to AgentOS's own call flow (its confirm sheet);
 *   every other scheme (mailto:, intent:, upi:, market:…) is blocked with a notice.
 * - Plain-HTTP pages stop at a warning first ([Tab.pendingHttp]); "Open anyway" remembers the
 *   site until browsing data is cleared.
 * - Downloads and file uploads are refused with a notice (out of scope for now).
 */
object BrowserSession {
    class Tab(val id: Long, val webView: WebView) {
        var url by mutableStateOf("")
        var title by mutableStateOf("")
        var progress by mutableIntStateOf(100)
        var canGoBack by mutableStateOf(false)
        var canGoForward by mutableStateOf(false)
        /** A plain-HTTP page waiting for "Open anyway". */
        var pendingHttp by mutableStateOf<String?>(null)
        /** The main page failed to load: what to tell the person, and the URL that failed. */
        var error by mutableStateOf<LoadError?>(null)
        internal var find: CompletableDeferred<Int>? = null
    }

    data class LoadError(val url: String, val message: String, val offerHttp: Boolean)

    val tabs = mutableStateListOf<Tab>()
    var currentIndex by mutableIntStateOf(0)
        private set
    /** A one-line notice for the screen (blocked link, denied permission…); cleared by the screen. */
    var notice by mutableStateOf<String?>(null)

    /** Phase A3: the open page's finished summary, shown in a panel until closed or the page changes. */
    var summary by mutableStateOf<String?>(null)

    /** Set by the screen: what a `tel:` link does (submits "call <number>" through the controller). */
    var onCallLink: ((String) -> Unit)? = null

    private var nextId = 1L
    private var allowedHttpHosts: MutableSet<String>? = null

    val current: Tab? get() = tabs.getOrNull(currentIndex)

    /** Opens [url] in the current tab (a new one when [newTab] or there is none); null shows the start page. */
    fun open(context: Context, url: String?, newTab: Boolean = false) {
        val tab = if (newTab || tabs.isEmpty()) newTab(context) else current!!
        if (url != null) load(tab, url)
    }

    fun newTab(context: Context): Tab {
        val tab = Tab(nextId++, configure(WebView(context)))
        tabs.add(tab)
        currentIndex = tabs.lastIndex
        WebPageReader.stop()
        return tab
    }

    fun select(index: Int) {
        if (index in tabs.indices && index != currentIndex) {
            WebPageReader.stop()
            currentIndex = index
        }
    }

    /** Closes the current tab; returns false when it was the last one. */
    fun closeCurrentTab(): Boolean {
        val tab = current ?: return false
        WebPageReader.stop()
        tabs.removeAt(currentIndex)
        destroy(tab.webView)
        currentIndex = currentIndex.coerceAtMost((tabs.size - 1).coerceAtLeast(0))
        return tabs.isNotEmpty()
    }

    /** Loads [url] in [tab], stopping at the HTTP warning for a site not yet allowed. */
    fun load(tab: Tab, url: String) {
        tab.error = null
        tab.pendingHttp = null
        if (WebAddress.isPlainHttp(url) && !isHttpAllowed(tab.webView.context, url)) {
            tab.pendingHttp = url
            tab.url = url
            tab.title = WebAddress.displayName(url)
            return
        }
        tab.url = url
        tab.webView.loadUrl(url)
    }

    /** "Open anyway" on the HTTP warning. */
    fun allowPendingHttp(tab: Tab) {
        val url = tab.pendingHttp ?: return
        WebAddress.hostOf(url)?.let { host ->
            val hosts = httpHosts(tab.webView.context).apply { add(host) }
            prefs(tab.webView.context).edit().putStringSet(KEY_HTTP_HOSTS, hosts.toSet()).apply()
        }
        tab.pendingHttp = null
        tab.url = url
        tab.webView.loadUrl(url)
    }

    /** "Go back" on the HTTP warning: stay where the tab was. */
    fun cancelPendingHttp(tab: Tab) {
        tab.pendingHttp = null
        tab.url = tab.webView.url.orEmpty()
        tab.title = tab.webView.title.orEmpty()
    }

    /** Pauses every page (timers, media) while the browser is hidden; [resume] undoes it. */
    fun pause() {
        WebPageReader.stop()
        tabs.forEach { it.webView.onPause() }
        tabs.firstOrNull()?.webView?.pauseTimers()
    }

    fun resume() {
        tabs.firstOrNull()?.webView?.resumeTimers()
        tabs.forEach { it.webView.onResume() }
    }

    /** The open page's readable text (assets/web/extract_text.js); null when there is no page. */
    suspend fun pageText(context: Context): PageText? {
        val tab = current ?: return null
        if (tab.webView.url.isNullOrEmpty() || tab.pendingHttp != null) return null
        val script = context.assets.open("web/extract_text.js").bufferedReader().use { it.readText() }
        val result = CompletableDeferred<String?>()
        tab.webView.evaluateJavascript(script) { result.complete(it) }
        val raw = withTimeoutOrNull(5_000) { result.await() } ?: return null
        return try {
            // evaluateJavascript hands back the script's return value JSON-encoded: a JSON string.
            val json = JSONObject(JSONArray("[$raw]").getString(0))
            PageText(json.optString("title"), json.optString("text"))
        } catch (e: Exception) {
            Log.w(TAG, "pageText: unreadable result", e)
            null
        }
    }

    data class PageText(val title: String, val text: String)

    /** Highlights [text] on the open page; the number of matches, or null when it didn't finish. */
    suspend fun find(text: String): Int? {
        val tab = current ?: return null
        val done = CompletableDeferred<Int>()
        tab.find = done
        tab.webView.findAllAsync(text)
        return withTimeoutOrNull(4_000) { done.await() }
    }

    /** Cookies, site storage, cache, history, form data and HTTP allowances. */
    fun clearData(context: Context) {
        WebPageReader.stop()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
        tabs.forEach {
            it.webView.clearCache(true)
            it.webView.clearHistory()
            it.webView.clearFormData()
            it.canGoBack = false
            it.canGoForward = false
        }
        httpHosts(context).clear()
        prefs(context).edit().remove(KEY_HTTP_HOSTS).apply()
    }

    fun isHttpAllowed(context: Context, url: String): Boolean =
        WebAddress.hostOf(url)?.let { it in httpHosts(context) } ?: false

    private fun httpHosts(context: Context): MutableSet<String> =
        allowedHttpHosts ?: prefs(context).getStringSet(KEY_HTTP_HOSTS, emptySet()).orEmpty().toMutableSet().also { allowedHttpHosts = it }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun tabOf(view: WebView?): Tab? = tabs.firstOrNull { it.webView === view }

    private fun destroy(view: WebView) {
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.stopLoading()
        view.destroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(view: WebView): WebView {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            safeBrowsingEnabled = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        view.setFindListener { _, matches, isDone -> if (isDone) tabOf(view)?.find?.complete(matches) }
        view.setDownloadListener { _, _, _, _, _ -> notice = "Downloads aren't supported in AgentOS's browser yet" }
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        return view
    }

    private class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            return when (request.url.scheme?.lowercase()) {
                "https" -> false
                "http" -> {
                    if (!request.isForMainFrame || isHttpAllowed(view.context, url)) return false
                    tabOf(view)?.let { it.pendingHttp = url; it.url = url; it.title = WebAddress.displayName(url) }
                    true
                }
                "tel" -> {
                    val number = request.url.schemeSpecificPart.orEmpty()
                    if (number.isNotBlank()) onCallLink?.invoke(number)
                    true
                }
                "about", "data", "blob", "javascript" -> false
                else -> {
                    notice = "AgentOS can't open ${request.url.scheme}: links yet"
                    true
                }
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            tabOf(view)?.let { tab ->
                tab.error = null
                url?.let { tab.url = it }
                view.clearMatches()
            }
            if (tabOf(view) === current) {
                WebPageReader.stop()
                summary = null
            }
        }

        override fun onPageFinished(view: WebView, url: String?) {
            tabOf(view)?.let { tab ->
                url?.let { tab.url = it }
                tab.title = view.title.orEmpty()
                tab.canGoBack = view.canGoBack()
                tab.canGoForward = view.canGoForward()
            }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            tabOf(view)?.let { tab ->
                url?.let { tab.url = it }
                tab.canGoBack = view.canGoBack()
                tab.canGoForward = view.canGoForward()
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            val url = request.url.toString()
            val message = when (error.errorCode) {
                ERROR_HOST_LOOKUP -> "Couldn't find ${WebAddress.displayName(url)}. Check the address, or whether the phone is online."
                ERROR_CONNECT, ERROR_TIMEOUT -> "${WebAddress.displayName(url)} didn't respond."
                ERROR_FAILED_SSL_HANDSHAKE -> "${WebAddress.displayName(url)} couldn't make a secure connection."
                else -> "This page didn't load (${error.description})."
            }
            val offerHttp = url.startsWith("https://") && error.errorCode in setOf(ERROR_CONNECT, ERROR_TIMEOUT, ERROR_FAILED_SSL_HANDSHAKE)
            tabOf(view)?.error = LoadError(url, message, offerHttp)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // Never proceed past a bad certificate: that is how a page gets impersonated.
            handler.cancel()
            val url = error.url.orEmpty()
            tabOf(view)?.error = LoadError(
                url, "${WebAddress.displayName(url)} has a certificate problem, so AgentOS didn't open it.",
                offerHttp = url.startsWith("https://"),
            )
        }
    }

    private class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            tabOf(view)?.progress = newProgress
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            tabOf(view)?.title = title.orEmpty()
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            request.deny()
            val what = request.resources.joinToString(" and ") {
                when (it) {
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "the camera"
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "the microphone"
                    else -> "a device feature"
                }
            }
            notice = "${WebAddress.displayName(request.origin.toString())} asked for $what — AgentOS's browser doesn't share that"
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
            notice = "${origin?.let { WebAddress.displayName(it) } ?: "This site"} asked for your location — AgentOS's browser doesn't share that"
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<android.net.Uri>>, params: FileChooserParams): Boolean {
            callback.onReceiveValue(null)
            notice = "Uploading files isn't supported in AgentOS's browser yet"
            return true
        }

        /** A link that opens a new window (target=_blank) opens a new tab; pop-ups without a tap are blocked. */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val tab = newTab(view.context)
            (resultMsg.obj as WebView.WebViewTransport).webView = tab.webView
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            val index = tabs.indexOfFirst { it.webView === window }
            if (index >= 0) {
                select(index)
                closeCurrentTab()
            }
        }
    }
}
