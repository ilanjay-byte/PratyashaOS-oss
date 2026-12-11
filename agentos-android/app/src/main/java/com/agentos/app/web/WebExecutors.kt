package com.agentos.app.web

import android.content.Context
import com.agentos.app.camera.SurfaceRequests
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import com.agentos.core.web.WebAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/* AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — the browser's tools. WebView work runs on the main
 * thread; every reply goes in "summary". A tool that needs an open page says so plainly when
 * the browser is closed instead of failing. */

private fun Map<String, ParamValue>.text(key: String): String? =
    (this[key] as? ParamValue.StringValue)?.value?.trim()?.takeIf { it.isNotEmpty() }

private fun summary(text: String) = mapOf("summary" to text.asParam())

private const val NOT_OPEN = "The browser isn't open — say \"open\" and a website, or \"search the web for\" something"

/** "open bbc.com" / "open wikipedia" / "open the browser". */
class OpenWebsiteExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.OPEN_WEBSITE, appContext) {
            val address = parameters.text("address")
            if (address == null) {
                SurfaceRequests.openBrowser()
                return@executeGuarded summary("Opening the browser")
            }
            val url = WebAddress.resolve(address) ?: throw IllegalArgumentException("I couldn't make a web address from \"$address\"")
            SurfaceRequests.openBrowser(url)
            val shown = if (url.startsWith(WebAddress.SEARCH_BASE)) address else WebAddress.displayName(url)
            summary(if (WebAddress.isPlainHttp(url) && !BrowserSession.isHttpAllowed(appContext, url)) "Opening $shown — it isn't a secure site, so check the warning first" else "Opening $shown")
        }
}

/** "search the web for …" — DuckDuckGo's results page. */
class WebSearchExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.WEB_SEARCH, appContext) {
            val query = parameters.text("query") ?: throw IllegalArgumentException("What should I search for?")
            SurfaceRequests.openBrowser(WebAddress.searchUrl(query))
            summary("Searching the web for \"$query\"")
        }
}

/** back / forward / reload / scroll_up / scroll_down / new_tab / close_tab / close. */
class BrowserControlExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.BROWSER_CONTROL, appContext) {
            val action = parameters.text("action") ?: throw IllegalArgumentException("Which browser action?")
            if (!SurfaceRequests.isBrowserOpen) {
                if (action == "new_tab") {
                    SurfaceRequests.openBrowser(newTab = true)
                    return@executeGuarded summary("Opened a new tab")
                }
                return@executeGuarded summary(NOT_OPEN)
            }
            val reply = withContext(Dispatchers.Main) {
                val tab = BrowserSession.current
                when (action) {
                    "close" -> { SurfaceRequests.closeBrowser(); "Closed the browser" }
                    "new_tab" -> { SurfaceRequests.openBrowser(newTab = true); "Opened a new tab" }
                    "close_tab" -> if (BrowserSession.closeCurrentTab()) "Closed the tab" else { SurfaceRequests.closeBrowser(); "Closed the last tab" }
                    else -> when {
                        tab == null || tab.webView.url.isNullOrEmpty() -> "There's no page open yet"
                        action == "back" -> if (tab.webView.canGoBack()) { tab.webView.goBack(); "Went back" } else "There's no earlier page in this tab"
                        action == "forward" -> if (tab.webView.canGoForward()) { tab.webView.goForward(); "Went forward" } else "There's no later page in this tab"
                        action == "reload" -> { tab.webView.reload(); "Reloading ${WebAddress.displayName(tab.url)}" }
                        action == "scroll_down" -> { tab.webView.pageDown(false); "Scrolled down" }
                        action == "scroll_up" -> { tab.webView.pageUp(false); "Scrolled up" }
                        else -> throw IllegalArgumentException("I can't do \"$action\" in the browser")
                    }
                }
            }
            summary(reply)
        }
}

/** "read this page" (and "stop reading"). */
class ReadWebPageExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.READ_WEB_PAGE, appContext) {
            if (parameters.text("action") == "stop") {
                val was = WebPageReader.isReading
                WebPageReader.stop()
                return@executeGuarded summary(if (was) "Stopped reading" else "I wasn't reading anything")
            }
            if (!SurfaceRequests.isBrowserOpen) return@executeGuarded summary(NOT_OPEN)
            val page = withContext(Dispatchers.Main) { BrowserSession.pageText(appContext) }
                ?: return@executeGuarded summary("There's no page to read yet")
            if (page.text.length < 40) return@executeGuarded summary("I couldn't find readable text on this page")
            WebPageReader.start(appContext, page.text)
            val words = page.text.split(Regex("""\s+""")).size
            val minutes = (words / 150).coerceAtLeast(1)
            summary("Reading ${page.title.ifBlank { "this page" }} — about $minutes min. Say \"stop reading\" to stop")
        }
}

/** "find refund policy on this page". */
class FindInPageExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.FIND_IN_PAGE, appContext) {
            val text = parameters.text("text") ?: throw IllegalArgumentException("What should I find?")
            if (!SurfaceRequests.isBrowserOpen) return@executeGuarded summary(NOT_OPEN)
            val count = withContext(Dispatchers.Main) { BrowserSession.find(text) }
            summary(
                when (count) {
                    null -> "There's no page to search yet"
                    0 -> "\"$text\" isn't on this page"
                    1 -> "Found \"$text\" once — it's highlighted"
                    else -> "Found \"$text\" $count times — the first is highlighted"
                },
            )
        }
}

/** "clear browsing data" — CONFIRM-gated in the catalog. */
class ClearBrowsingDataExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.CLEAR_BROWSING_DATA, appContext) {
            withContext(Dispatchers.Main) { BrowserSession.clearData(appContext) }
            summary("Cleared cookies, site data, cache and history — you're signed out of websites")
        }
}

/** Phase A3: the open page's title and address; fails (stopping a compound) when there's none. */
private suspend fun openPage(appContext: Context): Pair<String, String> = withContext(Dispatchers.Main) {
    check(SurfaceRequests.isBrowserOpen) { NOT_OPEN }
    val tab = BrowserSession.current ?: error(NOT_OPEN)
    val url = tab.webView.url?.takeIf { it.startsWith("http") && tab.pendingHttp == null } ?: error("There's no page open yet")
    (tab.webView.title?.takeIf { it.isNotBlank() } ?: tab.title.ifBlank { WebAddress.displayName(url) }) to url
}

/**
 * "summarize this page" — the page's main text summarized by Qwen2-VL on the phone, shown and
 * spoken sentence by sentence as it's written. With forMessage (the "… and text it to Priya"
 * compound) it also outputs "message" — title, a shorter summary and the link — for send_sms,
 * whose CONFIRM sheet shows that exact text; nothing is spoken then.
 */
class SummarizeWebPageExecutor(private val appContext: Context) : ToolExecutor {
    private val answerer by lazy { com.agentos.app.ai.OpenAnswerer(appContext) }

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SUMMARIZE_WEB_PAGE, appContext) {
            val forMessage = parameters.text("forMessage") == "true"
            val (title, url) = openPage(appContext)
            withContext(Dispatchers.Main) { BrowserSession.summary = null }
            val page = withContext(Dispatchers.Main) { BrowserSession.pageText(appContext) }
                ?: error("I couldn't read this page")
            check(page.text.length >= 200) { "There isn't enough text on this page to summarize" }
            val summary = com.agentos.app.ai.LiveAnswer.stream(
                appContext, speak = !forMessage && !context.deviceInPocket, tag = "SummarizeWebPage",
            ) { onPreview -> answerer.summarize(page.title.ifBlank { title }, page.text, onPreview) }
                ?: error("I couldn't summarize this page")
            val name = page.title.ifBlank { title }
            if (!forMessage) withContext(Dispatchers.Main) { BrowserSession.summary = summary.text }
            buildMap {
                put("summary", summary.text.asParam())
                put(
                    "subtitle",
                    ("Summarized on your phone by the AI model" + (if (summary.partOfPage) ", from the start of the page" else "") + " — it can be wrong").asParam(),
                )
                if (forMessage) {
                    val short = com.agentos.core.assistant.OpenAnswers.guard(summary.raw, name, maxChars = 320) ?: summary.text
                    put("message", "$name — $short $url".asParam())
                }
            }
        }
}

/** "send this page to Priya": the page's title and link as "message" for send_sms. */
class ShareWebPageExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SHARE_WEB_PAGE, appContext) {
            val (title, url) = openPage(appContext)
            mapOf("message" to "$title $url".asParam(), "summary" to "Sharing $title".asParam())
        }
}
