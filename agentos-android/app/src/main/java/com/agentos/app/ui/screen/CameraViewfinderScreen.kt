package com.agentos.app.ui.screen

import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.agentos.app.native.executors.CameraViewfinderSession
import com.agentos.app.native.executors.PendingCameraCapture
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import kotlinx.coroutines.launch

/**
 * The real camera_ocr viewfinder — replaces a fully headless, blind capture with a live
 * preview the user actually looks at before the shutter tap. Shown in place of the
 * generic [ConfirmSheet] specifically for `camera_ocr` (see AgentOSScreen's sheet
 * routing) — tapping the shutter both stages the photo (via [PendingCameraCapture], for
 * [com.agentos.app.native.executors.CameraOcrExecutor] to pick up) and serves as this
 * action's confirmation, so there's no separate generic "Allow?" tap in front of it.
 */
@Composable
fun CameraViewfinderScreen(onCaptured: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val session = remember { CameraViewfinderSession(context) }
    var capturing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { session.unbind() }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scope.launch { session.bind(lifecycleOwner, this@apply.surfaceProvider) }
                }
            },
        )

        IconButton(
            onClick = onCancel,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(20.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f)),
        ) {
            Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = Color.White)
        }

        errorText?.let { message ->
            Text(
                message,
                color = AgentColors.Warning,
                fontFamily = AgentFonts.Body,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 20.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }

        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "Point the camera at the text, then tap to capture",
                color = Color.White.copy(alpha = 0.85f),
                fontFamily = AgentFonts.Body,
                fontSize = 13.5.sp,
                modifier = Modifier.padding(bottom = 18.dp),
            )
            ShutterButton(
                capturing = capturing,
                onTap = {
                    if (!capturing) {
                        capturing = true
                        errorText = null
                        scope.launch {
                            try {
                                val bytes = session.capture()
                                PendingCameraCapture.stage(bytes)
                                onCaptured()
                            } catch (e: Exception) {
                                errorText = "Capture failed — try again"
                            } finally {
                                capturing = false
                            }
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun ShutterButton(capturing: Boolean, onTap: () -> Unit) {
    Box(
        Modifier
            .size(76.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .border(3.dp, Color.White, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !capturing,
                onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (capturing) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
        } else {
            Box(Modifier.size(60.dp).clip(CircleShape).background(Color.White))
        }
    }
}
