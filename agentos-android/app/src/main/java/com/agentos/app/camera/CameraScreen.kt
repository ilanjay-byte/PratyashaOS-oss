package com.agentos.app.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material.icons.filled.Grid3x3
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.agentos.app.gallery.Album
import com.agentos.app.gallery.MediaItem
import com.agentos.app.gallery.MediaRepository
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.camera.AssistAction
import com.agentos.core.camera.AssistTip
import com.agentos.core.camera.CameraAssist
import com.agentos.core.camera.CameraMode
import com.agentos.core.camera.CameraSnapshot
import com.agentos.core.camera.FlashSetting
import com.agentos.core.camera.Lens
import com.agentos.core.camera.TipDebouncer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Gravity-derived roll (degrees from the nearest upright orientation) and gyro speed. */
private class MotionReadings {
    var roll by mutableStateOf<Float?>(null)
    var landscape by mutableStateOf(false)
    var angularSpeed by mutableStateOf<Float?>(null)
}

@Composable
private fun rememberMotion(context: Context): MotionReadings {
    val readings = remember { MotionReadings() }
    DisposableEffect(Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                when (e.sensor.type) {
                    Sensor.TYPE_GRAVITY -> {
                        val (gx, gy, gz) = Triple(e.values[0], e.values[1], e.values[2])
                        if (abs(gz) > 8.5f) { readings.roll = null; return } // flat: level is meaningless
                        val angle = Math.toDegrees(atan2(gx.toDouble(), gy.toDouble())).toFloat()
                        val nearest = (angle / 90f).roundToInt() * 90f
                        readings.roll = angle - nearest
                        readings.landscape = abs(nearest) == 90f
                    }
                    Sensor.TYPE_GYROSCOPE -> {
                        readings.angularSpeed = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
        onDispose { sm.unregisterListener(listener) }
    }
    return readings
}

/**
 * AGENTOS_CAMERA_PLAN.md — AgentOS's full-screen camera. Modes Photo / Macro / Video, lenses
 * 0.5× (ultra-wide) / 1× / 2× and selfie, flash, grid + level, tap-to-focus, and live assist tips
 * (goal 5: small chips on the right edge over the preview; tapping one applies its fix in place,
 * the camera never closes).
 */
@Composable
fun CameraScreen(
    request: SurfaceRequests.CameraRequest,
    onClose: () -> Unit,
    onOpenGallery: () -> Unit,
    /** Camera compound demo: a page was captured and staged (PendingCameraCapture) — run scan_document. */
    onScanDocument: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val controller = remember { CameraController(context) }
    val state by controller.state.collectAsState()
    val frame by controller.frameStats.collectAsState()
    val motion = rememberMotion(context)
    val debouncer = remember { TipDebouncer() }

    var mode by remember(request.id) { mutableStateOf(request.mode) }
    var lens by remember(request.id) { mutableStateOf(request.lens) }
    var showGrid by remember { mutableStateOf(false) }
    var notice by remember(request.id) { mutableStateOf(request.notice) }
    var tips by remember { mutableStateOf<List<AssistTip>>(emptyList()) }
    var focusRing by remember { mutableStateOf<Offset?>(null) }
    var capturing by remember { mutableStateOf(false) }
    var lastThumb by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }

    BackHandler(onBack = onClose)
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(Unit) { keyboard?.hide(); focusManager.clearFocus(force = true) }
    DisposableEffect(Unit) { onDispose { controller.release() } }
    var showPro by remember { mutableStateOf(false) }

    LaunchedEffect(previewView, mode, lens) {
        val view = previewView
        if (view == null) return@LaunchedEffect
        controller.bind(lifecycleOwner, view.surfaceProvider, mode, lens)
    }
    LaunchedEffect(notice, capturing) { if (notice != null && !capturing) { delay(4_000); notice = null } }
    LaunchedEffect(focusRing) { if (focusRing != null) { delay(1_200); focusRing = null } }
    LaunchedEffect(state.lastCapture) {
        val uri = state.lastCapture ?: return@LaunchedEffect
        val item = MediaItem("cap:$uri", uri, mode == CameraMode.VIDEO, System.currentTimeMillis(), null, 0, 0, "AgentOS", "", 0)
        lastThumb = MediaRepository.thumbnail(context, item, 160)
    }

    // Assist loop: ~3 times a second, evaluate rules over the latest frame + camera + motion state.
    LaunchedEffect(Unit) {
        var steadySince = System.currentTimeMillis()
        var unfocusedSince: Long? = null
        while (true) {
            val s = controller.state.value
            val now = System.currentTimeMillis()
            if ((motion.angularSpeed ?: 0f) > 0.03f) steadySince = now
            unfocusedSince = if (s.focus == com.agentos.core.camera.FocusStatus.UNFOCUSED) (unfocusedSince ?: now) else null
            if (s.bound) {
                val snapshot = CameraSnapshot(
                    mode = s.mode, lens = s.lens, frame = controller.frameStats.value, focus = s.focus,
                    focusDistanceDiopters = s.focusDiopters, minFocusDiopters = s.minFocusDiopters,
                    evIndex = s.evIndex, evMin = s.evMin, evMax = s.evMax, evStep = s.evStep, zoomRatio = s.zoomRatio,
                    flashAvailable = s.flashAvailable, flash = s.flash, faces = s.faces, rollDegrees = motion.roll,
                    angularSpeed = motion.angularSpeed, recording = s.recording, landscape = motion.landscape,
                    liveIso = s.liveIso, liveExposureNs = s.liveExposureNs,
                    isoMax = s.isoRange?.last ?: 3200, exposureMaxNs = s.exposureRangeNs?.last ?: 100_000_000L,
                    manualExposure = s.manual.manualExposure, manualFocus = s.manual.focusDiopters != null,
                    manualExposureSupported = s.manualExposureSupported, manualFocusSupported = s.manualFocusSupported,
                    longExposureAuto = s.manual.longExposureAuto, whiteBalanceAuto = s.manual.whiteBalance == CameraController.WhiteBalance.AUTO,
                    steadySeconds = (now - steadySince) / 1000f, unfocusedSeconds = unfocusedSince?.let { (now - it) / 1000f } ?: 0f,
                )
                tips = debouncer.update(System.currentTimeMillis(), CameraAssist.evaluate(snapshot))
            } else {
                tips = emptyList()
            }
            delay(330)
        }
    }

    fun apply(tip: AssistTip) {
        debouncer.suppress(tip.id, System.currentTimeMillis())
        tips = tips.filterNot { it.id == tip.id }
        when (tip.action) {
            AssistAction.FOCUS_SUBJECT, AssistAction.METER_SUBJECT -> controller.focusSubject()
            AssistAction.EXPOSURE_UP -> controller.adjustExposure(tip.actionAmount)
            AssistAction.EXPOSURE_DOWN -> controller.adjustExposure(-tip.actionAmount)
            AssistAction.FLASH_ON -> controller.setFlash(FlashSetting.ON)
            AssistAction.FLASH_OFF -> controller.setFlash(FlashSetting.OFF)
            AssistAction.SWITCH_MACRO -> mode = CameraMode.MACRO
            AssistAction.SWITCH_ULTRAWIDE -> { if (mode == CameraMode.MACRO) mode = CameraMode.PHOTO; lens = Lens.ULTRAWIDE }
            AssistAction.SWITCH_MAIN -> lens = Lens.MAIN
            AssistAction.ZOOM_RESET -> controller.setZoom(1f)
            AssistAction.SET_EXPOSURE -> controller.updateManual { it.copy(iso = tip.iso, exposureNs = tip.exposureNs, longExposureAuto = false) }
            AssistAction.LONG_EXPOSURE_ON -> controller.updateManual { it.copy(longExposureAuto = true) }
            AssistAction.WB_TUNGSTEN -> controller.updateManual { it.copy(whiteBalance = CameraController.WhiteBalance.INCANDESCENT) }
            AssistAction.WB_CLOUDY -> controller.updateManual { it.copy(whiteBalance = CameraController.WhiteBalance.CLOUDY) }
            AssistAction.WB_AUTO -> controller.updateManual { it.copy(whiteBalance = CameraController.WhiteBalance.AUTO) }
            AssistAction.MANUAL_FOCUS -> { controller.updateManual { it.copy(focusDiopters = state.focusDiopters ?: 1f) }; showPro = true }
            AssistAction.AUTO_EXPOSURE -> controller.updateManual { it.copy(iso = null, exposureNs = null) }
            AssistAction.APPLY_RECOMMENDED -> {
                tip.flash?.let { controller.setFlash(it) }
                controller.updateManual {
                    it.copy(
                        iso = tip.iso, exposureNs = tip.exposureNs, longExposureAuto = false,
                        whiteBalance = tip.whiteBalance?.let(CameraController.WhiteBalance::fromPreset) ?: it.whiteBalance,
                    )
                }
                notice = "Applied ${tip.text.removePrefix("Recommended: ")} — PRO › Reset returns to auto"
            }
            AssistAction.SCAN_DOCUMENT -> scope.launch {
                notice = "Scanning…"
                runCatching {
                    val bitmap = controller.captureBitmap()
                    val jpeg = java.io.ByteArrayOutputStream().use { out ->
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out); out.toByteArray()
                    }
                    bitmap.recycle()
                    com.agentos.app.native.executors.PendingCameraCapture.stage(jpeg)
                }.onSuccess { onScanDocument() }
                    .onFailure { notice = "Couldn't capture the page — try again" }
            }
            null -> Unit
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    setOnTouchListener { v, event ->
                        if (event.action == MotionEvent.ACTION_UP) {
                            controller.focusAt(meteringPointFactory.createPoint(event.x, event.y))
                            focusRing = Offset(event.x, event.y)
                            v.performClick()
                        }
                        true
                    }
                    previewView = this
                }
            },
        )

        if (showGrid) GridOverlay(motion.roll)
        focusRing?.let { FocusRing(it) }

        // ---- top bar ---------------------------------------------------------------------
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIcon(onClick = onClose) { Icon(Icons.Filled.Close, "Close camera", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            if (state.recording) RecordingTimer(state.recordingSinceMs)
            Spacer(Modifier.weight(1f))
            if (state.flashAvailable) {
                RoundIcon(onClick = {
                    val next = when (state.flash) {
                        FlashSetting.OFF -> if (mode == CameraMode.VIDEO) FlashSetting.ON else FlashSetting.AUTO
                        FlashSetting.AUTO -> FlashSetting.ON
                        FlashSetting.ON -> FlashSetting.OFF
                    }
                    controller.setFlash(next)
                }) {
                    Icon(
                        when (state.flash) { FlashSetting.OFF -> Icons.Filled.FlashOff; FlashSetting.AUTO -> Icons.Filled.FlashAuto; FlashSetting.ON -> Icons.Filled.FlashOn },
                        "Flash ${state.flash.name.lowercase()}", tint = if (state.flash == FlashSetting.OFF) Color.White else AgentColors.Warning,
                    )
                }
                Spacer(Modifier.size(8.dp))
            }
            Text(
                "PRO", color = if (showPro) AgentColors.Background else Color.White, fontFamily = AgentFonts.Body, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(if (showPro) AgentColors.AccentBright else Color.Black.copy(alpha = 0.4f))
                    .clickable { showPro = !showPro }.padding(horizontal = 12.dp, vertical = 10.dp),
            )
            Spacer(Modifier.size(8.dp))
            RoundIcon(onClick = { showGrid = !showGrid }) {
                Icon(Icons.Filled.Grid3x3, "Grid and level", tint = if (showGrid) AgentColors.AccentBright else Color.White)
            }
        }

        // ---- notice + EV badge -------------------------------------------------------------
        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedVisibility(notice != null, enter = fadeIn(), exit = fadeOut()) {
                Pill(notice ?: "", AgentColors.Warning)
            }
            if (state.evIndex != 0) {
                val ev = state.evIndex * state.evStep
                Pill("${if (ev > 0) "+" else ""}${"%.1f".format(ev)} EV · tap to reset", Color.White, Modifier.clickable { controller.setExposure(0) })
            }
            state.error?.let { Pill(it, AgentColors.Error) }
        }

        // ---- assist tips: tiny chips on the right edge (goal 5) -----------------------------
        // While the Pro panel is open it fills the lower half, so tips move up under the top bar.
        Column(
            (if (showPro) Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 64.dp) else Modifier.align(Alignment.CenterEnd))
                .padding(end = 8.dp).widthIn(max = 210.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.End,
        ) {
            for (tip in tips) TipChip(tip, onAction = { apply(tip) }, onDismiss = {
                debouncer.suppress(tip.id, System.currentTimeMillis()); tips = tips.filterNot { it.id == tip.id }
            })
        }

        // ---- bottom controls ---------------------------------------------------------------
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                .background(Color.Black.copy(alpha = 0.35f)).padding(top = 10.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (showPro) {
                ProPanel(state, mode, controller)
                Spacer(Modifier.height(8.dp))
            } else {
                LiveReadout(state)
            }
            if (lens != Lens.FRONT && (mode == CameraMode.PHOTO || mode == CameraMode.VIDEO)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZoomChip("0.5×", lens == Lens.ULTRAWIDE) { lens = Lens.ULTRAWIDE }
                    ZoomChip("1×", lens == Lens.MAIN && state.zoomRatio < 1.5f) { if (lens != Lens.MAIN) lens = Lens.MAIN else controller.setZoom(1f) }
                    ZoomChip("2×", lens == Lens.MAIN && state.zoomRatio >= 1.5f) { if (lens != Lens.MAIN) lens = Lens.MAIN; controller.setZoom(2f) }
                }
                Spacer(Modifier.height(10.dp))
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (m in CameraMode.entries) {
                    Text(
                        m.label.uppercase(),
                        color = if (m == mode) AgentColors.AccentBright else Color.White.copy(alpha = 0.75f),
                        fontFamily = AgentFonts.Body, fontSize = 13.sp, fontWeight = if (m == mode) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.clickable(enabled = !state.recording && !capturing) {
                            mode = m
                            if (m == CameraMode.MACRO) lens = Lens.MAIN
                            if (m == CameraMode.PORTRAIT && lens == Lens.ULTRAWIDE) lens = Lens.MAIN
                        }.padding(6.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.12f))
                        .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).clickable(onClick = onOpenGallery),
                    contentAlignment = Alignment.Center,
                ) {
                    lastThumb?.let { Image(it.asImageBitmap(), "Last capture", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                        ?: Icon(Icons.Filled.PhotoLibrary, "Gallery", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                ShutterButton(
                    video = mode == CameraMode.VIDEO, recording = state.recording,
                    busy = capturing,
                    onTap = {
                        if (mode == CameraMode.VIDEO) {
                            if (state.recording) controller.stopRecording() else controller.startRecording()
                        } else if (!capturing) {
                            capturing = true
                            scope.launch {
                                runCatching { controller.takePhoto(if (mode == CameraMode.PORTRAIT) "AgentOS_PORTRAIT" else "AgentOS") }
                                    .onFailure { notice = "Capture failed — try again" }
                                capturing = false
                            }
                        }
                    },
                )
                Spacer(Modifier.weight(1f))
                RoundIcon(size = 52, onClick = {
                    if (!state.recording) {
                        if (mode == CameraMode.MACRO) mode = CameraMode.PHOTO
                        lens = if (lens == Lens.FRONT) Lens.MAIN else Lens.FRONT
                    }
                }) { Icon(Icons.Filled.FlipCameraAndroid, "Switch camera", tint = Color.White) }
            }
        }
    }
}

@Composable
private fun TipChip(tip: AssistTip, onAction: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.55f))
            .border(0.5.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp))
            .clickable(onClick = { if (tip.action != null) onAction() else onDismiss() })
            .padding(start = 9.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(tip.text, color = Color.White, fontFamily = AgentFonts.Body, fontSize = 11.sp, lineHeight = 14.sp)
            tip.detail?.let { Text(it, color = Color.White.copy(alpha = 0.65f), fontFamily = AgentFonts.Body, fontSize = 9.5.sp, lineHeight = 12.sp) }
        }
        tip.action?.let {
            Text(
                it.label, color = AgentColors.Background, fontFamily = AgentFonts.Body, fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp)).background(AgentColors.AccentBright).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Icon(Icons.Filled.Close, "Dismiss tip", tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(18.dp).padding(start = 4.dp).clickable(onClick = onDismiss))
    }
}

@Composable
private fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text, color = color, fontFamily = AgentFonts.Body, fontSize = 12.sp,
        modifier = modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun RoundIcon(size: Int = 44, onClick: () -> Unit, content: @Composable () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(size.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.4f))) { content() }
}

@Composable
private fun ZoomChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label, color = if (selected) AgentColors.Background else Color.White, fontFamily = AgentFonts.Body, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(CircleShape).background(if (selected) AgentColors.AccentBright else Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun ShutterButton(video: Boolean, recording: Boolean, busy: Boolean, onTap: () -> Unit) {
    Box(
        Modifier.size(76.dp).clip(CircleShape).border(3.dp, Color.White, CircleShape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = !busy, onClick = onTap),
        contentAlignment = Alignment.Center,
    ) {
        when {
            video && recording -> Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(AgentColors.Error))
            video -> Box(Modifier.size(58.dp).clip(CircleShape).background(AgentColors.Error))
            else -> Box(Modifier.size(60.dp).clip(CircleShape).background(if (busy) Color.White.copy(alpha = 0.5f) else Color.White))
        }
    }
}

@Composable
private fun RecordingTimer(sinceMs: Long) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sinceMs) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val secs = ((now - sinceMs) / 1000).coerceAtLeast(0)
    Text(
        "● %d:%02d".format(secs / 60, secs % 60), color = Color.White, fontFamily = AgentFonts.Mono, fontSize = 13.sp,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(AgentColors.Error.copy(alpha = 0.85f)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun GridOverlay(roll: Float?) {
    Canvas(Modifier.fillMaxSize()) {
        val line = Color.White.copy(alpha = 0.35f)
        for (i in 1..2) {
            drawLine(line, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1f)
            drawLine(line, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1f)
        }
        // Level: a centre bar that turns cyan when within 1°.
        roll?.let { r ->
            val level = abs(r) < 1f
            val half = size.width * 0.18f
            val rad = Math.toRadians(-r.toDouble())
            val dx = (half * kotlin.math.cos(rad)).toFloat()
            val dy = (half * kotlin.math.sin(rad)).toFloat()
            val c = Offset(size.width / 2, size.height / 2)
            drawLine(if (level) Color(0xFF64FFDA) else Color.White, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), 4f)
        }
    }
}

@Composable
private fun FocusRing(at: Offset) {
    val density = LocalDensity.current
    val r = with(density) { 34.dp.toPx() }
    Box(
        Modifier.offset { IntOffset((at.x - r).roundToInt(), (at.y - r).roundToInt()) }
            .size(68.dp).border(2.dp, AgentColors.AccentBright, CircleShape),
    )
}

private val ISO_STOPS = listOf(50, 100, 200, 400, 800, 1600, 3200)
private val SHUTTER_STOPS_NS = listOf(4000, 1000, 500, 250, 125, 60, 30, 15, 10).map { 1_000_000_000L / it }

private fun distanceLabel(diopters: Float): String = when {
    diopters <= 0.05f -> "∞"
    1f / diopters >= 1f -> "%.1f m".format(1f / diopters)
    else -> "${(100f / diopters).roundToInt()} cm"
}

/** One-line "ISO 800 · 1/30 s · f/1.8 · 1.2 m" readout of what the sensor is actually doing. */
@Composable
private fun LiveReadout(state: CameraController.State) {
    val parts = buildList {
        state.liveIso?.let { add("ISO $it") }
        state.liveExposureNs?.let { add(com.agentos.core.camera.shutterLabel(it)) }
        state.aperture?.let { add("f/$it") }
        if (state.minFocusDiopters > 0f) state.focusDiopters?.let { add(distanceLabel(it)) }
        if (state.manual.manualExposure) add("M")
    }
    if (parts.isEmpty()) return
    Text(
        parts.joinToString(" · "), color = Color.White.copy(alpha = 0.85f), fontFamily = AgentFonts.Mono, fontSize = 11.sp,
        modifier = Modifier.padding(bottom = 8.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun ProChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label, color = if (selected) AgentColors.Background else Color.White, fontFamily = AgentFonts.Body, fontSize = 11.5.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (selected) AgentColors.AccentBright else Color.White.copy(alpha = 0.12f))
            .clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 5.dp),
    )
}

@Composable
private fun ProRow(title: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = AgentColors.TextMuted, fontFamily = AgentFonts.Mono, fontSize = 10.sp, modifier = Modifier.widthIn(min = 64.dp).padding(start = 12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}

/**
 * The camera's own hardware controls (no post-processing): ISO + shutter (manual exposure — they
 * go together, the other is seeded from the live auto value), manual focus, white balance, AE
 * lock and long-exposure auto. Aperture is shown but fixed: phone lenses have no iris.
 */
@Composable
private fun ProPanel(state: CameraController.State, mode: CameraMode, controller: CameraController) {
    val m = state.manual
    val exposureAllowed = state.manualExposureSupported && mode != CameraMode.VIDEO
    Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(vertical = 6.dp)) {
        LiveReadout(state)
        if (exposureAllowed) {
            val isoRange = state.isoRange ?: 50..3200
            ProRow("ISO") {
                ProChip("Auto", !m.manualExposure) { controller.updateManual { it.copy(iso = null, exposureNs = null) } }
                for (iso in ISO_STOPS.filter { it in isoRange }) ProChip("$iso", m.manualExposure && m.iso == iso) {
                    controller.updateManual { it.copy(iso = iso, exposureNs = it.exposureNs ?: state.liveExposureNs ?: 16_666_667L, longExposureAuto = false) }
                }
            }
            val expRange = state.exposureRangeNs ?: 42_000L..100_000_000L
            ProRow("SHUTTER") {
                ProChip("Auto", !m.manualExposure) { controller.updateManual { it.copy(iso = null, exposureNs = null) } }
                for (ns in SHUTTER_STOPS_NS.filter { it in expRange }) ProChip(com.agentos.core.camera.shutterLabel(ns), m.manualExposure && m.exposureNs == ns) {
                    controller.updateManual { it.copy(exposureNs = ns, iso = it.iso ?: state.liveIso ?: 400, longExposureAuto = false) }
                }
            }
        }
        if (state.manualFocusSupported) {
            ProRow("FOCUS") {
                ProChip("Auto", m.focusDiopters == null) { controller.updateManual { it.copy(focusDiopters = null) } }
                val d = m.focusDiopters ?: state.focusDiopters ?: 1f
                Text(distanceLabel(d), color = Color.White, fontFamily = AgentFonts.Mono, fontSize = 11.sp, modifier = Modifier.widthIn(min = 44.dp))
                androidx.compose.material3.Slider(
                    value = d, onValueChange = { v -> controller.updateManual { it.copy(focusDiopters = v) } },
                    valueRange = 0f..state.minFocusDiopters, modifier = Modifier.widthIn(min = 180.dp, max = 220.dp).height(28.dp),
                    colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = AgentColors.AccentBright, activeTrackColor = AgentColors.Accent),
                )
            }
        }
        ProRow("WB") {
            for (wb in CameraController.WhiteBalance.entries) ProChip(wb.label, m.whiteBalance == wb) { controller.updateManual { it.copy(whiteBalance = wb) } }
        }
        ProRow("MORE") {
            if (!m.manualExposure) {
                ProChip("AE lock", m.aeLocked) { controller.updateManual { it.copy(aeLocked = !it.aeLocked) } }
                if (exposureAllowed) ProChip("Long exposure", m.longExposureAuto) { controller.updateManual { it.copy(longExposureAuto = !it.longExposureAuto) } }
            }
            ProChip("Reset", false) { controller.resetManual() }
            state.aperture?.let { Text("Aperture f/$it (fixed lens)", color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 10.5.sp) }
        }
    }
}
