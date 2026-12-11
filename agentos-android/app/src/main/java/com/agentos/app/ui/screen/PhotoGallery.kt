package com.agentos.app.ui.screen

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ImageNotSupported
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.agentos.app.ui.theme.AgentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Downsampled off the main thread — same lesson as Phase 2's OCR-latency finding (never decode
 * a real capture at full resolution for something this small on screen). `sampleSize` targets
 * the request's own pixel size, not a fixed constant, so the same function serves both the
 * gallery grid's small thumbnails and the full-screen viewer's larger ones.
 */
@Composable
private fun rememberDownsampledBitmap(filePath: String, targetSizePx: Int): Bitmap? {
    val state = produceState<Bitmap?>(initialValue = null, key1 = filePath, key2 = targetSizePx) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(filePath, bounds)
                var sampleSize = 1
                while (bounds.outWidth / (sampleSize * 2) >= targetSizePx && bounds.outHeight / (sampleSize * 2) >= targetSizePx) {
                    sampleSize *= 2
                }
                BitmapFactory.decodeFile(filePath, BitmapFactory.Options().apply { inSampleSize = sampleSize })
            }.getOrNull()
        }
    }
    return state.value
}

/** One tile in the "view my photos" result card's thumbnail row. */
@Composable
fun PhotoThumbnail(filePath: String, onTap: () -> Unit) {
    val bitmap = rememberDownsampledBitmap(filePath, targetSizePx = 160)
    Box(
        Modifier
            .size(72.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AgentColors.Surface)
            .clickable(onClick = onTap),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Captured photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Filled.ImageNotSupported,
                contentDescription = "Photo unavailable",
                tint = AgentColors.TextMuted,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/** Horizontally-scrolling row of [PhotoThumbnail]s — shown inside GenericResultCard when a
 *  SynthesizedResult carries imagePaths (currently only view_photos). Tapping one opens
 *  [PhotoViewerScreen] full-screen, via the index it reports back through [onTap]. */
@Composable
fun PhotoThumbnailRow(filePaths: List<String>, onTap: (index: Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        filePaths.forEachIndexed { index, path ->
            PhotoThumbnail(filePath = path) { onTap(index) }
        }
    }
}

/**
 * Full-screen single-photo view — same "AgentOS is the OS, not a wrapper around another app's
 * viewer" pattern as CameraViewfinderScreen/VideoPlayerOverlay. Simple prev/next chevrons
 * rather than a swipeable pager — a gallery of a few dozen on-device captures doesn't need
 * more than that.
 */
@Composable
fun PhotoViewerScreen(filePaths: List<String>, initialIndex: Int, onClose: () -> Unit) {
    var index by remember { mutableIntStateOf(initialIndex) }
    val bitmap = rememberDownsampledBitmap(filePaths[index], targetSizePx = 1080)

    Box(Modifier.fillMaxSize().background(AgentColors.Background)) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Captured photo",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Filled.ImageNotSupported,
                contentDescription = "Photo unavailable",
                tint = AgentColors.TextMuted,
                modifier = Modifier.size(48.dp).align(Alignment.Center),
            )
        }

        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(20.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Close", tint = AgentColors.TextPrimary)
        }

        if (filePaths.size > 1) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                IconButton(onClick = { if (index > 0) index-- }, enabled = index > 0) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous photo", tint = AgentColors.TextPrimary)
                }
                IconButton(onClick = { if (index < filePaths.lastIndex) index++ }, enabled = index < filePaths.lastIndex) {
                    Icon(Icons.Filled.ChevronRight, contentDescription = "Next photo", tint = AgentColors.TextPrimary)
                }
            }
        }
    }
}
