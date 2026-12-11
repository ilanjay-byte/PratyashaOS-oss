package com.agentos.app.web

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.agentos.app.camera.SurfaceRequests
import com.agentos.app.ui.theme.AgentColors
import com.agentos.core.web.WebAddress
import kotlinx.coroutines.delay

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — the browser screen: address bar on top, the page,
 * then back / forward / reload / tabs / mic. Voice commands go through the same controller as
 * the home screen ([onMicTap], [onCommand]); the page itself lives in [BrowserSession].
 */
@Composable
fun BrowserScreen(
    request: SurfaceRequests.BrowserRequest,
    lastOutcome: String?,
    onMicTap: () -> Unit,
    onCommand: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(request.id) {
        BrowserSession.open(context, request.url, request.newTab)
    }
    DisposableEffect(Unit) {
        BrowserSession.resume()
        BrowserSession.onCallLink = { number -> onCommand("call $number") }
        onDispose {
            BrowserSession.onCallLink = null
            BrowserSession.pause()
        }
    }
    var showTabs by remember { mutableStateOf(false) }
    val tab = BrowserSession.current

    BackHandler {
        when {
            showTabs -> showTabs = false
            tab?.pendingHttp != null -> BrowserSession.cancelPendingHttp(tab)
            tab != null && tab.webView.canGoBack() -> tab.webView.goBack()
            else -> onClose()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(AgentColors.Background)
            .statusBarsPadding(),
    ) {
        AddressBar(tab, onClose = onClose, onSubmit = { typed ->
            val url = WebAddress.resolveTyped(typed) ?: return@AddressBar
            BrowserSession.open(context, url)
        })
        if (tab != null && tab.progress < 100 && tab.pendingHttp == null && tab.error == null) {
            LinearProgressIndicator(
                progress = { tab.progress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = AgentColors.Accent,
                trackColor = Color.Transparent,
            )
        } else {
            Spacer(Modifier.height(2.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                showTabs -> TabList(onPick = { BrowserSession.select(it); showTabs = false }, onNew = {
                    BrowserSession.newTab(context); showTabs = false
                })
                tab == null || (tab.url.isEmpty() && tab.webView.url == null) -> StartPage()
                else -> {
                    key(tab.id) {
                        AndroidView(
                            factory = {
                                (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
                                tab.webView.apply {
                                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    tab.pendingHttp?.let { HttpWarning(it, onOpen = { BrowserSession.allowPendingHttp(tab) }, onBack = { BrowserSession.cancelPendingHttp(tab) }) }
                        ?: tab.error?.let { err ->
                            LoadErrorPanel(err, onRetry = { BrowserSession.load(tab, err.url) }, onTryHttp = {
                                BrowserSession.load(tab, "http://" + err.url.removePrefix("https://"))
                            })
                        }
                }
            }
            // Phase A3: a summary is written sentence by sentence into a panel that stays until
            // closed or the page changes; the 5-second status line is for short replies.
            val live by com.agentos.app.ai.LiveAnswer.text.collectAsState()
            val panel = live ?: BrowserSession.summary
            if (panel != null) {
                SummaryPanel(panel, writing = live != null, Modifier.align(Alignment.BottomCenter)) { BrowserSession.summary = null }
            } else {
                StatusLine(BrowserSession.notice ?: lastOutcome, Modifier.align(Alignment.BottomCenter)) {
                    BrowserSession.notice = null
                }
            }
        }
        BottomBar(
            tab = tab,
            onBack = { tab?.webView?.goBack() },
            onForward = { tab?.webView?.goForward() },
            onReload = { tab?.let { if (it.error != null) BrowserSession.load(it, it.error!!.url) else it.webView.reload() } },
            onTabs = { showTabs = !showTabs },
            onMicTap = onMicTap,
        )
    }
}

@Composable
private fun key(id: Long, content: @Composable () -> Unit) = androidx.compose.runtime.key(id) { content() }

@Composable
private fun AddressBar(tab: BrowserSession.Tab?, onClose: () -> Unit, onSubmit: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val url = tab?.url.orEmpty()
    val secure = url.startsWith("https://")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .height(44.dp)
                .background(AgentColors.Surface, RoundedCornerShape(8.dp))
                .border(0.5.dp, AgentColors.Hairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                editing || url.isEmpty() -> Icon(Icons.Filled.Search, null, tint = AgentColors.TextMuted, modifier = Modifier.size(18.dp))
                secure -> Icon(Icons.Filled.Lock, "Secure site", tint = AgentColors.AccentBright, modifier = Modifier.size(16.dp))
                else -> Icon(Icons.Filled.Warning, "Not secure", tint = AgentColors.Warning, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                BasicTextField(
                    value = if (editing) text else if (url.isEmpty()) "" else WebAddress.displayName(url) + if (!secure) "  · Not secure" else "",
                    onValueChange = { text = it },
                    singleLine = true,
                    textStyle = TextStyle(color = if (editing || secure) AgentColors.TextPrimary else AgentColors.Warning, fontSize = 15.sp),
                    cursorBrush = SolidColor(AgentColors.Accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        onSubmit(text)
                        focus.clearFocus()
                    }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { state ->
                        if (state.isFocused && !editing) text = url
                        editing = state.isFocused
                    },
                )
                if (!editing && url.isEmpty()) {
                    Text("Search or type a website", color = AgentColors.TextMuted, fontSize = 15.sp)
                }
            }
        }
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close the browser", tint = AgentColors.TextMuted) }
    }
}

@Composable
private fun BottomBar(
    tab: BrowserSession.Tab?,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onTabs: () -> Unit,
    onMicTap: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(AgentColors.SurfaceLow)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val on = AgentColors.TextPrimary
        val off = AgentColors.TextMuted.copy(alpha = 0.4f)
        IconButton(onClick = onBack, enabled = tab?.canGoBack == true) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = if (tab?.canGoBack == true) on else off)
        }
        IconButton(onClick = onForward, enabled = tab?.canGoForward == true) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, "Forward", tint = if (tab?.canGoForward == true) on else off)
        }
        Box(
            Modifier
                .size(48.dp)
                .background(AgentColors.Accent, RoundedCornerShape(24.dp))
                .clickable(onClick = onMicTap),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Mic, "Speak a command", tint = AgentColors.Background) }
        IconButton(onClick = onReload, enabled = tab != null) { Icon(Icons.Filled.Refresh, "Reload", tint = if (tab != null) on else off) }
        IconButton(onClick = onTabs) {
            Box(
                Modifier.size(22.dp).border(1.5.dp, on, RoundedCornerShape(5.dp)),
                contentAlignment = Alignment.Center,
            ) { Text(BrowserSession.tabs.size.coerceAtLeast(1).toString(), color = on, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun StartPage() {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Browse the web", color = AgentColors.TextPrimary, fontSize = 24.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
        Spacer(Modifier.height(12.dp))
        Text("Type in the bar above, or tap the mic and say:", color = AgentColors.TextBody, fontSize = 15.sp)
        Spacer(Modifier.height(12.dp))
        for (example in listOf("“Open wikipedia”", "“Search the web for monsoon forecast”", "“Read this page”", "“Find refund policy on this page”", "“Go back” · “New tab” · “Close the browser”")) {
            Text(example, color = AgentColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 3.dp))
        }
    }
}

@Composable
private fun TabList(onPick: (Int) -> Unit, onNew: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().background(AgentColors.Background).padding(12.dp)) {
        itemsIndexed(BrowserSession.tabs, key = { _, t -> t.id }) { index, t ->
            val selected = index == BrowserSession.currentIndex
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .background(AgentColors.Surface, RoundedCornerShape(12.dp))
                    .border(if (selected) 1.dp else 0.5.dp, if (selected) AgentColors.Accent else AgentColors.Hairline, RoundedCornerShape(12.dp))
                    .clickable { onPick(index) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t.title.ifBlank { "New tab" }, color = AgentColors.TextPrimary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (t.url.isNotEmpty()) Text(WebAddress.displayName(t.url), color = AgentColors.TextMuted, fontSize = 12.sp, maxLines = 1)
                }
                IconButton(onClick = {
                    BrowserSession.select(index)
                    if (!BrowserSession.closeCurrentTab()) BrowserSession.newTab(t.webView.context)
                }) { Icon(Icons.Filled.Close, "Close tab", tint = AgentColors.TextMuted) }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp).clickable(onClick = onNew).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Add, null, tint = AgentColors.Accent)
                Spacer(Modifier.width(8.dp))
                Text("New tab", color = AgentColors.Accent, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun HttpWarning(url: String, onOpen: () -> Unit, onBack: () -> Unit) {
    Panel {
        Icon(Icons.Filled.Warning, null, tint = AgentColors.Warning, modifier = Modifier.size(32.dp))
        Spacer(Modifier.height(12.dp))
        Text("${WebAddress.displayName(url)} isn't a secure site", color = AgentColors.TextPrimary, fontSize = 20.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
        Spacer(Modifier.height(8.dp))
        Text(
            "It uses plain HTTP, so anything you see or type there can be read or changed by others on the network. Don't enter passwords or payment details.",
            color = AgentColors.TextBody, fontSize = 14.sp,
        )
        Spacer(Modifier.height(20.dp))
        Row {
            PanelButton("Go back", primary = true, onClick = onBack)
            Spacer(Modifier.width(12.dp))
            PanelButton("Open anyway", primary = false, onClick = onOpen)
        }
    }
}

@Composable
private fun LoadErrorPanel(error: BrowserSession.LoadError, onRetry: () -> Unit, onTryHttp: () -> Unit) {
    Panel {
        Text("This page didn't open", color = AgentColors.TextPrimary, fontSize = 20.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
        Spacer(Modifier.height(8.dp))
        Text(error.message, color = AgentColors.TextBody, fontSize = 14.sp)
        Spacer(Modifier.height(20.dp))
        Row {
            PanelButton("Try again", primary = true, onClick = onRetry)
            if (error.offerHttp) {
                Spacer(Modifier.width(12.dp))
                PanelButton("Try without HTTPS", primary = false, onClick = onTryHttp)
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(AgentColors.Background)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) { content() }
}

@Composable
private fun PanelButton(label: String, primary: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .background(if (primary) AgentColors.Accent else Color.Transparent, RoundedCornerShape(8.dp))
            .border(1.dp, if (primary) AgentColors.Accent else AgentColors.Hairline, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) { Text(label, color = if (primary) AgentColors.Background else AgentColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
}

/** The latest reply or browser notice, for a few seconds above the bottom bar. */
@Composable
private fun StatusLine(text: String?, modifier: Modifier, onExpired: () -> Unit) {
    var shown by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(text) {
        shown = text
        if (text != null) {
            delay(5_000)
            shown = null
            onExpired()
        }
    }
    shown?.let {
        Text(
            it,
            color = AgentColors.TextPrimary,
            fontSize = 13.sp,
            modifier = modifier
                .padding(12.dp)
                .background(AgentColors.Surface.copy(alpha = 0.95f), RoundedCornerShape(8.dp))
                .border(0.5.dp, AgentColors.Hairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/** Phase A3: the page summary, live while the on-device model writes it. */
@Composable
private fun SummaryPanel(text: String, writing: Boolean, modifier: Modifier, onClose: () -> Unit) {
    Column(
        modifier
            .padding(12.dp)
            .fillMaxWidth()
            .background(AgentColors.Surface.copy(alpha = 0.97f), RoundedCornerShape(12.dp))
            .border(0.5.dp, AgentColors.Accent.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (writing) "SUMMARIZING…" else "SUMMARY · ON-DEVICE AI, CAN BE WRONG",
                color = AgentColors.Accent,
                fontFamily = com.agentos.app.ui.theme.AgentFonts.Mono,
                fontSize = 9.sp,
                letterSpacing = 2.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close summary", tint = AgentColors.TextMuted) }
        }
        Text(
            text,
            color = AgentColors.TextPrimary,
            fontFamily = com.agentos.app.ui.theme.AgentFonts.Georgia,
            fontSize = 16.sp,
            modifier = Modifier.padding(end = 12.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
        )
    }
}
