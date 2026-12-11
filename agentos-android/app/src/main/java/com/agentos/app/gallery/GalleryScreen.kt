package com.agentos.app.gallery

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * AGENTOS_CAMERA_PLAN.md goal 6 — AgentOS's own Gallery: every photo/video on the phone (MediaStore)
 * plus AgentOS's private OCR scans, album filters, a date-grouped grid, and a full-screen viewer.
 */
@Composable
fun GalleryScreen(initialAlbum: Album, onClose: () -> Unit) {
    val context = LocalContext.current
    var album by remember { mutableStateOf(initialAlbum) }
    var hasAccess by remember { mutableStateOf(MediaRepository.hasAccess(context)) }
    var items by remember { mutableStateOf<List<MediaItem>?>(null) }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasAccess = MediaRepository.hasAccess(context)
        reloadKey++
    }

    LaunchedEffect(album, hasAccess, reloadKey) {
        items = null
        items = MediaRepository.load(context, album)
    }
    BackHandler { if (viewerIndex != null) viewerIndex = null else onClose() }

    Box(Modifier.fillMaxSize().background(AgentColors.Background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close gallery", tint = AgentColors.TextPrimary) }
                Text("Gallery", color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                items?.let { Text("${it.size}", color = AgentColors.TextMuted, fontFamily = AgentFonts.Mono, fontSize = 12.sp, modifier = Modifier.padding(end = 12.dp)) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (a in Album.entries) {
                    val selected = a == album
                    Text(
                        a.label, color = if (selected) AgentColors.Background else AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 13.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (selected) AgentColors.Accent else AgentColors.Surface)
                            .clickable { album = a }.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            when {
                !hasAccess && album != Album.SCANS -> AccessPrompt { permissionLauncher.launch(MediaRepository.requiredPermissions()) }
                items == null -> CenterText("Loading…")
                items!!.isEmpty() -> CenterText(if (album == Album.AGENTOS) "Nothing captured with AgentOS yet — say \"open the camera\"" else "No ${album.label.lowercase()} here yet")
                else -> MediaGrid(items!!) { viewerIndex = it }
            }
        }
        val list = items
        val index = viewerIndex
        if (list != null && index != null && list.isNotEmpty()) {
            MediaViewer(
                items = list, initialIndex = index.coerceIn(0, list.lastIndex), onClose = { viewerIndex = null },
                onDeleted = { deleted ->
                    MediaRepository.forget(deleted)
                    val remaining = list.filterNot { it.key == deleted.key }
                    items = remaining
                    viewerIndex = if (remaining.isEmpty()) null else index.coerceAtMost(remaining.lastIndex)
                },
            )
        }
    }
}

@Composable
private fun AccessPrompt(onAllow: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("AgentOS needs access to your photos and videos to show them here. They stay on this phone.",
            color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 15.sp)
        Spacer(Modifier.size(16.dp))
        Text("Allow access", color = AgentColors.Background, fontFamily = AgentFonts.Body, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(AgentColors.Accent).clickable(onClick = onAllow).padding(horizontal = 20.dp, vertical = 12.dp))
    }
}

@Composable
private fun CenterText(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 14.sp)
    }
}

private fun dayLabel(millis: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = millis }
    val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
    return when {
        DateUtils.isToday(millis) -> "Today"
        DateUtils.isToday(millis + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
        sameYear -> SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(millis))
        else -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(millis))
    }
}

@Composable
private fun MediaGrid(items: List<MediaItem>, onOpen: (Int) -> Unit) {
    val groups = remember(items) { items.withIndex().groupBy { dayLabel(it.value.dateMillis) } }
    LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((label, entries) in groups) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "h:$label:${entries.first().index}") {
                Text(label, color = AgentColors.TextMuted, fontFamily = AgentFonts.Mono, fontSize = 11.sp, letterSpacing = 2.sp,
                    modifier = Modifier.padding(start = 10.dp, top = 14.dp, bottom = 6.dp))
            }
            items(entries.size, key = { entries[it].value.key }) { i ->
                val (index, item) = entries[i]
                Thumbnail(item, Modifier.aspectRatio(1f).clickable { onOpen(index) })
            }
        }
    }
}

@Composable
private fun Thumbnail(item: MediaItem, modifier: Modifier) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.key) { value = MediaRepository.thumbnail(context, item) }
    Box(modifier.background(AgentColors.Surface)) {
        bmp?.let { Image(it.asImageBitmap(), item.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (item.isVideo) {
            Text(item.durationMs?.let { DateUtils.formatElapsedTime(it / 1000) } ?: "▶", color = Color.White, fontFamily = AgentFonts.Mono, fontSize = 10.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 4.dp, vertical = 1.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaViewer(items: List<MediaItem>, initialIndex: Int, onClose: () -> Unit, onDeleted: (MediaItem) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = initialIndex) { items.size }
    var showInfo by remember { mutableStateOf(false) }
    var confirmScanDelete by remember { mutableStateOf<MediaItem?>(null) }
    var pendingDelete by remember { mutableStateOf<MediaItem?>(null) }
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val item = pendingDelete
        pendingDelete = null
        if (result.resultCode == Activity.RESULT_OK && item != null) onDeleted(item)
    }
    val current = items.getOrNull(pager.currentPage)

    fun requestDelete(item: MediaItem) {
        if (item.scanId != null) { confirmScanDelete = item; return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android's own consent dialog — AgentOS never deletes phone media silently.
            pendingDelete = item
            val sender = MediaStore.createDeleteRequest(context.contentResolver, listOf(item.uri)).intentSender
            deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
        } else {
            runCatching { context.contentResolver.delete(item.uri, null, null) }.onSuccess { if (it > 0) onDeleted(item) }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { items[it].key }) { page ->
            val item = items[page]
            if (item.isVideo) VideoPage(item, active = page == pager.currentPage) else ImagePage(item)
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            current?.let {
                Text(SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(it.dateMillis)), color = Color.White, fontFamily = AgentFonts.Body, fontSize = 13.sp)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { showInfo = !showInfo }) { Icon(Icons.Filled.Info, "Details", tint = if (showInfo) AgentColors.AccentBright else Color.White) }
            IconButton(onClick = { current?.let(::requestDelete) }) { Icon(Icons.Filled.Delete, "Delete", tint = Color.White) }
        }
        if (showInfo && current != null) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().background(Color.Black.copy(alpha = 0.7f)).padding(16.dp)) {
                InfoLine("Name", current.displayName)
                InfoLine("Album", current.album.ifBlank { "—" })
                if (current.width > 0) InfoLine("Size", "${current.width} × ${current.height}")
                InfoLine("File", Formatter.formatShortFileSize(context, current.sizeBytes))
                current.durationMs?.let { InfoLine("Length", DateUtils.formatElapsedTime(it / 1000)) }
            }
        }
    }
    confirmScanDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmScanDelete = null },
            title = { Text("Delete this scan?") },
            text = { Text("It's stored only in AgentOS and can't be recovered.") },
            confirmButton = { TextButton(onClick = { confirmScanDelete = null; scope.launch { MediaRepository.deleteScan(context, item); onDeleted(item) } }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmScanDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(label.uppercase(), color = AgentColors.TextMuted, fontFamily = AgentFonts.Mono, fontSize = 10.sp, modifier = Modifier.size(width = 70.dp, height = 18.dp))
        Text(value, color = Color.White, fontFamily = AgentFonts.Body, fontSize = 13.sp)
    }
}

@Composable
private fun ImagePage(item: MediaItem) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.key) { value = MediaRepository.fullImage(context, item) }
    var scale by remember(item.key) { mutableStateOf(1f) }
    var offsetX by remember(item.key) { mutableStateOf(0f) }
    var offsetY by remember(item.key) { mutableStateOf(0f) }
    Box(
        Modifier.fillMaxSize().pointerInput(item.key) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 5f)
                if (scale > 1f) { offsetX += pan.x; offsetY += pan.y } else { offsetX = 0f; offsetY = 0f }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let {
            Image(it.asImageBitmap(), item.displayName, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offsetX, translationY = offsetY))
        } ?: Text("Loading…", color = AgentColors.TextMuted)
    }
}

@Composable
private fun VideoPage(item: MediaItem, active: Boolean) {
    val context = LocalContext.current
    var playing by remember(item.key) { mutableStateOf(false) }
    if (!active) playing = false
    if (playing) {
        val player = remember(item.key) {
            ExoPlayer.Builder(context).build().apply { setMediaItem(ExoMediaItem.fromUri(item.uri)); prepare(); playWhenReady = true }
        }
        DisposableEffect(player) { onDispose { player.release() } }
        AndroidView(factory = { PlayerView(it).apply { this.player = player } }, modifier = Modifier.fillMaxSize())
    } else {
        Box(Modifier.fillMaxSize().clickable { playing = true }, contentAlignment = Alignment.Center) {
            val bmp by produceState<Bitmap?>(null, item.key) { value = MediaRepository.thumbnail(context, item, 1024) }
            bmp?.let { Image(it.asImageBitmap(), item.displayName, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
            Icon(Icons.Filled.PlayCircle, "Play", tint = Color.White, modifier = Modifier.size(72.dp))
        }
    }
}
