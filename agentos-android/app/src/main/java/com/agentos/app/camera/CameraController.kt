package com.agentos.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.agentos.core.camera.CameraMode
import com.agentos.core.camera.FaceBox
import com.agentos.core.camera.FlashSetting
import com.agentos.core.camera.FocusStatus
import com.agentos.core.camera.FrameAnalyzer
import com.agentos.core.camera.FrameStats
import com.agentos.core.camera.Lens
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "CameraController"

/**
 * AGENTOS_CAMERA_PLAN.md — AgentOS's own camera (CameraX, Apache-2.0). One instance per open
 * [CameraScreen]. Binds per mode because the F34's cameras are hardware level LIMITED:
 * Preview + ImageCapture + ImageAnalysis for Photo/Macro, Preview + VideoCapture (+ analysis
 * when the device accepts it) for Video.
 *
 * Lenses map to the F34's app-visible Camera2 ids (probed 2026-11-04): main = "0" (50 MP sensor,
 * AF, 10 cm minimum focus, flash, OIS), ultra-wide = "2" (8 MP, fixed focus), front = "1". The
 * 2 MP macro sensor is not exposed to apps, so Macro is the main lens at 2× crop with continuous
 * AF — sharper than the macro sensor would be. On other devices, any back/front camera is used.
 *
 * Live focus/face/focus-distance data comes from Camera2 capture results (Camera2Interop), and
 * frame brightness/sharpness from [FrameAnalyzer] on the analysis stream; both feed
 * [com.agentos.core.camera.CameraAssist] via [state] and [frameStats].
 */
@SuppressLint("UnsafeOptInUsageError")
@OptIn(ExperimentalCamera2Interop::class)
class CameraController(private val context: Context) {
    data class State(
        val mode: CameraMode = CameraMode.PHOTO,
        val lens: Lens = Lens.MAIN,
        val bound: Boolean = false,
        val zoomRatio: Float = 1f,
        val maxZoom: Float = 1f,
        val evIndex: Int = 0,
        val evMin: Int = 0,
        val evMax: Int = 0,
        val evStep: Float = 0.1f,
        val flash: FlashSetting = FlashSetting.OFF,
        val flashAvailable: Boolean = false,
        val focus: FocusStatus = FocusStatus.UNKNOWN,
        val focusDiopters: Float? = null,
        val minFocusDiopters: Float = 0f,
        val faces: List<FaceBox> = emptyList(),
        val recording: Boolean = false,
        val recordingSinceMs: Long = 0L,
        val lastCapture: Uri? = null,
        val error: String? = null,
        /** What the sensor actually used for the latest frame (auto or manual). */
        val liveIso: Int? = null,
        val liveExposureNs: Long? = null,
        val manual: ManualSettings = ManualSettings(),
        val isoRange: IntRange? = null,
        val exposureRangeNs: LongRange? = null,
        /** Manual focus needs a calibrated lens with AF_MODE_OFF. */
        val manualFocusSupported: Boolean = false,
        val manualExposureSupported: Boolean = false,
        val aperture: Float? = null,
    )

    /**
     * Hardware ("Pro") settings applied through Camera2 capture-request options. Null = automatic.
     * ISO and shutter go together (AE_MODE_OFF needs both); focus is diopters (0 = infinity).
     */
    data class ManualSettings(
        val iso: Int? = null,
        val exposureNs: Long? = null,
        val focusDiopters: Float? = null,
        val whiteBalance: WhiteBalance = WhiteBalance.AUTO,
        val aeLocked: Boolean = false,
        val awbLocked: Boolean = false,
        /** Let auto-exposure use shutter speeds down to 1/8 s (AE target fps 8–30) in low light. */
        val longExposureAuto: Boolean = false,
    ) {
        val manualExposure get() = iso != null && exposureNs != null
    }

    enum class WhiteBalance(val label: String, val mode: Int) {
        AUTO("Auto", CameraMetadata.CONTROL_AWB_MODE_AUTO),
        DAYLIGHT("Daylight", CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
        CLOUDY("Cloudy", CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
        FLUORESCENT("Fluorescent", CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT),
        INCANDESCENT("Tungsten", CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT),
        ;

        companion object {
            fun fromPreset(p: com.agentos.core.camera.WbPreset): WhiteBalance = when (p) {
                com.agentos.core.camera.WbPreset.AUTO -> AUTO
                com.agentos.core.camera.WbPreset.DAYLIGHT -> DAYLIGHT
                com.agentos.core.camera.WbPreset.CLOUDY -> CLOUDY
                com.agentos.core.camera.WbPreset.FLUORESCENT -> FLUORESCENT
                com.agentos.core.camera.WbPreset.TUNGSTEN -> INCANDESCENT
            }
        }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val _frameStats = MutableStateFlow<FrameStats?>(null)
    val frameStats: StateFlow<FrameStats?> = _frameStats

    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var activeArray: android.graphics.Rect? = null
    private var lastAnalysisMs = 0L
    private val bindMutex = kotlinx.coroutines.sync.Mutex()
    private var lastBindKey: List<Any>? = null

    fun updateManual(change: (ManualSettings) -> ManualSettings) {
        _state.update { it.copy(manual = change(it.manual)) }
        applyManual()
    }

    fun resetManual() = updateManual { ManualSettings() }

    /**
     * Rebuilds the single Camera2 option set from [State.manual] (Camera2CameraControl replaces,
     * not merges, so every setting goes through here). Real hardware controls only — nothing here
     * alters pixels after capture.
     */
    private fun applyManual() {
        val cam = camera ?: return
        val m = _state.value.manual
        val st = _state.value
        val control = androidx.camera.camera2.interop.Camera2CameraControl.from(cam.cameraControl)
        val b = androidx.camera.camera2.interop.CaptureRequestOptions.Builder()
        var any = false
        fun <T : Any> opt(key: CaptureRequest.Key<T>, value: T) { b.setCaptureRequestOption(key, value); any = true }
        if (m.manualExposure && st.manualExposureSupported) {
            opt(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            opt(CaptureRequest.SENSOR_SENSITIVITY, m.iso!!)
            opt(CaptureRequest.SENSOR_EXPOSURE_TIME, m.exposureNs!!)
            // A frame can't be shorter than its exposure; let long shutters lengthen the frame.
            opt(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(m.exposureNs, 33_333_333L))
        } else {
            if (m.aeLocked) opt(CaptureRequest.CONTROL_AE_LOCK, true)
            if (m.longExposureAuto) opt(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, android.util.Range(8, 30))
        }
        if (m.focusDiopters != null && st.manualFocusSupported) {
            opt(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            opt(CaptureRequest.LENS_FOCUS_DISTANCE, m.focusDiopters.coerceIn(0f, st.minFocusDiopters))
        }
        if (m.whiteBalance != WhiteBalance.AUTO) opt(CaptureRequest.CONTROL_AWB_MODE, m.whiteBalance.mode)
        if (m.awbLocked) opt(CaptureRequest.CONTROL_AWB_LOCK, true)
        // Portrait: the camera's own face-priority 3A (focus/exposure/WB weighted to faces).
        if (st.mode == CameraMode.PORTRAIT) {
            opt(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
            opt(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_FACE_PRIORITY)
        }
        if (any) control.setCaptureRequestOptions(b.build()) else control.clearCaptureRequestOptions()
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val fixedFocus = _state.value.minFocusDiopters <= 0f
            val focus = if (fixedFocus) FocusStatus.FIXED_FOCUS else when (result.get(CaptureResult.CONTROL_AF_STATE)) {
                CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN, CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN -> FocusStatus.SCANNING
                CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED, CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED -> FocusStatus.FOCUSED
                CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED, CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> FocusStatus.UNFOCUSED
                else -> FocusStatus.UNKNOWN
            }
            val distance = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
            val array = activeArray
            val faces = result.get(CaptureResult.STATISTICS_FACES)?.filter { it.score >= 50 }?.mapNotNull { face ->
                val r = face.bounds
                if (array == null || array.width() <= 0 || array.height() <= 0) return@mapNotNull null
                FaceBox(
                    (r.left - array.left).toFloat() / array.width(), (r.top - array.top).toFloat() / array.height(),
                    (r.right - array.left).toFloat() / array.width(), (r.bottom - array.top).toFloat() / array.height(),
                )
            } ?: emptyList()
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            val exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val current = _state.value
            if (current.focus != focus || current.focusDiopters != distance || current.faces != faces ||
                current.liveIso != iso || current.liveExposureNs != exposure) {
                _state.update { it.copy(focus = focus, focusDiopters = distance, faces = faces, liveIso = iso, liveExposureNs = exposure) }
            }
        }
    }

    private fun cameraIdFor(lens: Lens): String = when (lens) {
        Lens.MAIN -> "0"
        Lens.ULTRAWIDE -> "2"
        Lens.FRONT -> "1"
    }

    private fun selectorFor(lens: Lens, provider: ProcessCameraProvider): CameraSelector {
        val wanted = cameraIdFor(lens)
        val exact = CameraSelector.Builder().addCameraFilter { infos ->
            infos.filter { Camera2CameraInfo.from(it).cameraId == wanted }
        }.build()
        if (runCatching { provider.hasCamera(exact) }.getOrDefault(false)) return exact
        return if (lens == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
    }

    /** (Re)binds for [mode]/[lens]. Safe to call repeatedly — mode and lens switches go through here. */
    suspend fun bind(owner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider, mode: CameraMode, lens: Lens) {
        bindMutex.withLock { bindLocked(owner, surfaceProvider, mode, lens) }
    }

    private suspend fun bindLocked(owner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider, mode: CameraMode, lens: Lens) {
        // The screen's bind effect can fire twice for one open; an identical rebind is a no-op.
        val key = listOf(owner, surfaceProvider, mode, lens)
        if (camera != null && key == lastBindKey) return
        lastBindKey = key
        Log.i(TAG, "bind: mode=$mode lens=$lens")
        // NonCancellable: guava's await() cancels the future when the caller is cancelled, and
        // ProcessCameraProvider caches ONE process-wide init future — a Compose effect relaunch
        // cancelling it left every later getInstance() hanging forever (found on the F34).
        val cameraProvider = provider ?: withContext(NonCancellable) { ProcessCameraProvider.getInstance(context).await() }.also { provider = it }
        Log.i(TAG, "bind: provider ready")
        if (activeRecording != null) stopRecording()
        val effectiveLens = if (mode == CameraMode.MACRO) Lens.MAIN
            else if (mode == CameraMode.PORTRAIT && lens == Lens.ULTRAWIDE) Lens.MAIN else lens
        val selector = selectorFor(effectiveLens, cameraProvider)

        val previewBuilder = Preview.Builder()
        Camera2Interop.Extender(previewBuilder)
            .setSessionCaptureCallback(captureCallback)
            .setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE)
        val preview = previewBuilder.build().also { it.setSurfaceProvider(surfaceProvider) }

        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            .build()
            .also { it.setAnalyzer(analysisExecutor, ::analyze) }

        cameraProvider.unbindAll()
        imageCapture = null
        videoCapture = null
        val flash = _state.value.flash
        val bound: Camera = try {
            if (mode == CameraMode.VIDEO) {
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)))
                    .build()
                val video = VideoCapture.withOutput(recorder).also { videoCapture = it }
                runCatching { cameraProvider.bindToLifecycle(owner, selector, preview, video, analysis) }
                    .getOrElse {
                        Log.w(TAG, "video + analysis not supported together, binding without analysis", it)
                        _frameStats.value = null
                        cameraProvider.bindToLifecycle(owner, selector, preview, video)
                    }
            } else {
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setFlashMode(flash.toImageCapture())
                    .build()
                    .also { imageCapture = it }
                cameraProvider.bindToLifecycle(owner, selector, preview, capture, analysis)
            }
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            _state.update { it.copy(bound = false, error = "Camera unavailable: ${e.message}") }
            lastBindKey = null
            return
        }
        camera = bound
        active = this
        Log.i(TAG, "bind: bound camera ${Camera2CameraInfo.from(bound.cameraInfo).cameraId}")
        val info = Camera2CameraInfo.from(bound.cameraInfo)
        activeArray = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val minFocus = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val isoRange = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val expRange = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val aeModes = info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.toList().orEmpty()
        val afModes = info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList().orEmpty()
        val calibration = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)
        val aperture = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()
        val exposure = bound.cameraInfo.exposureState
        val zoomState = bound.cameraInfo.zoomState.value
        // Macro and Portrait use the main lens at 2× (Portrait: a flattering ~52 mm-equivalent view).
        val zoom = if ((mode == CameraMode.MACRO || mode == CameraMode.PORTRAIT) && effectiveLens == Lens.MAIN) 2f.coerceAtMost(zoomState?.maxZoomRatio ?: 2f) else 1f
        bound.cameraControl.setZoomRatio(zoom)
        bound.cameraControl.setExposureCompensationIndex(0)
        if (mode == CameraMode.VIDEO && flash == FlashSetting.ON) bound.cameraControl.enableTorch(true)
        _state.update {
            it.copy(
                mode = mode, lens = effectiveLens, bound = true, zoomRatio = zoom, maxZoom = zoomState?.maxZoomRatio ?: 1f,
                evIndex = 0, evMin = exposure.exposureCompensationRange.lower, evMax = exposure.exposureCompensationRange.upper,
                evStep = exposure.exposureCompensationStep.toFloat(), flashAvailable = bound.cameraInfo.hasFlashUnit(),
                minFocusDiopters = minFocus, focus = if (minFocus <= 0f) FocusStatus.FIXED_FOCUS else FocusStatus.UNKNOWN,
                faces = emptyList(), error = null,
                isoRange = isoRange?.let { r -> r.lower..r.upper }, exposureRangeNs = expRange?.let { r -> r.lower..r.upper },
                manualExposureSupported = CameraMetadata.CONTROL_AE_MODE_OFF in aeModes && isoRange != null && expRange != null,
                manualFocusSupported = minFocus > 0f && CameraMetadata.CONTROL_AF_MODE_OFF in afModes &&
                    calibration != CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED,
                aperture = aperture, manual = ManualSettings(),
            )
        }
        applyManual()
    }

    private fun analyze(image: androidx.camera.core.ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (now - lastAnalysisMs < 150) return // ~6 fps is plenty for coaching
            val plane = image.planes[0]
            val buffer = plane.buffer
            val bytes = ByteArray(buffer.remaining()).also(buffer::get)
            lastAnalysisMs = now
            val stats = FrameAnalyzer.analyze(bytes, image.width, image.height, plane.rowStride)
            // Chroma (U = Cb, V = Cr) for white-balance hints.
            val cb = image.planes.getOrNull(1)?.let { p -> val b = p.buffer; FrameAnalyzer.meanChroma(ByteArray(b.remaining()).also(b::get), image.width, image.height, p.rowStride, p.pixelStride) } ?: 128.0
            val cr = image.planes.getOrNull(2)?.let { p -> val b = p.buffer; FrameAnalyzer.meanChroma(ByteArray(b.remaining()).also(b::get), image.width, image.height, p.rowStride, p.pixelStride) } ?: 128.0
            val document = com.agentos.core.camera.DocumentDetector.analyze(bytes, image.width, image.height, plane.rowStride).looksLikeDocument
            _frameStats.value = stats.copy(meanCb = cb, meanCr = cr, document = document)
        } catch (e: Exception) {
            Log.w(TAG, "analysis failed", e)
        } finally {
            image.close()
        }
    }

    /** Tap-to-focus / "calibrate": AF + AE + AWB metered on [point], held for 5 s. */
    fun focusAt(point: MeteringPoint) {
        val cam = camera ?: return
        if (_state.value.minFocusDiopters <= 0f) {
            // Fixed-focus lens: metering still fixes exposure on the tapped subject.
            cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AE).build())
            return
        }
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB)
            .setAutoCancelDuration(5, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    /** Focus on the first detected face, else the centre — the target for assist "Focus"/"Fix". */
    fun focusSubject() {
        val face = _state.value.faces.firstOrNull()
        val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
        focusAt(factory.createPoint(face?.centerX ?: 0.5f, face?.centerY ?: 0.5f))
    }

    fun adjustExposure(deltaSteps: Int) = setExposure(_state.value.evIndex + deltaSteps)

    fun setExposure(index: Int) {
        val s = _state.value
        val clamped = index.coerceIn(s.evMin, s.evMax)
        camera?.cameraControl?.setExposureCompensationIndex(clamped)
        _state.update { it.copy(evIndex = clamped) }
    }

    fun setZoom(ratio: Float) {
        val clamped = ratio.coerceIn(1f, _state.value.maxZoom.coerceAtLeast(1f))
        camera?.cameraControl?.setZoomRatio(clamped)
        _state.update { it.copy(zoomRatio = clamped) }
    }

    fun setFlash(flash: FlashSetting) {
        imageCapture?.flashMode = flash.toImageCapture()
        if (_state.value.mode == CameraMode.VIDEO) camera?.cameraControl?.enableTorch(flash == FlashSetting.ON)
        _state.update { it.copy(flash = flash) }
    }

    private fun FlashSetting.toImageCapture() = when (this) {
        FlashSetting.OFF -> ImageCapture.FLASH_MODE_OFF
        FlashSetting.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
    }

    private fun mediaValues(mime: String, prefix: String, ext: String) = ContentValues().apply {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        put(MediaStore.MediaColumns.DISPLAY_NAME, "${prefix}_$stamp.$ext")
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/AgentOS")
    }

    /** Captures a photo into DCIM/AgentOS; returns its MediaStore Uri. */
    suspend fun takePhoto(prefix: String = "AgentOS"): Uri {
        val capture = imageCapture ?: error("Not in a photo mode")
        val options = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, mediaValues("image/jpeg", prefix, "jpg"),
        ).build()
        val uri = suspendCancellableCoroutine { cont ->
            capture.takePicture(options, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val saved = output.savedUri
                    if (saved != null) cont.resume(saved) else cont.resumeWithException(IllegalStateException("No Uri returned"))
                }

                override fun onError(exception: ImageCaptureException) = cont.resumeWithException(exception)
            })
        }
        _state.update { it.copy(lastCapture = uri) }
        return uri
    }

    /** Captures into memory and returns an upright bitmap (Portrait mode processes it before saving). */
    suspend fun captureBitmap(): android.graphics.Bitmap {
        val capture = imageCapture ?: error("Not in a photo mode")
        val (bytes, rotation) = suspendCancellableCoroutine { cont ->
            capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: androidx.camera.core.ImageProxy) {
                    try {
                        val buffer = image.planes[0].buffer
                        val data = ByteArray(buffer.remaining()).also(buffer::get)
                        cont.resume(data to image.imageInfo.rotationDegrees)
                    } catch (e: Exception) {
                        cont.resumeWithException(e)
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) = cont.resumeWithException(exception)
            })
        }
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Couldn't decode capture")
        if (rotation == 0) return decoded
        val m = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
        return android.graphics.Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also { if (it !== decoded) decoded.recycle() }
    }

    /** Saves a bitmap to DCIM/AgentOS as JPEG. */
    suspend fun saveBitmap(bitmap: android.graphics.Bitmap, prefix: String): Uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = mediaValues("image/jpeg", prefix, "jpg").apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore insert failed")
        resolver.openOutputStream(uri)?.use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 94, it) } ?: error("Couldn't open $uri")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }
        _state.update { it.copy(lastCapture = uri) }
        uri
    }

    @SuppressLint("MissingPermission")
    fun startRecording() {
        val video = videoCapture ?: return
        if (activeRecording != null) return
        val options = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(mediaValues("video/mp4", "AgentOS_VID", "mp4"))
            .build()
        var pending = video.output.prepareRecording(context, options)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = pending.withAudioEnabled()
        }
        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> _state.update { it.copy(recording = true, recordingSinceMs = System.currentTimeMillis()) }
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    val uri = event.outputResults.outputUri.takeIf { !event.hasError() && it != Uri.EMPTY }
                    if (event.hasError()) Log.w(TAG, "recording error ${event.error}", event.cause)
                    _state.update { it.copy(recording = false, lastCapture = uri ?: it.lastCapture) }
                }
            }
        }
    }

    fun stopRecording() {
        activeRecording?.stop()
        activeRecording = null
    }

    companion object {
        /** The open camera, for the debug harness's hardware-control check. */
        @Volatile var active: CameraController? = null
    }

    fun release() {
        if (active === this) active = null
        stopRecording()
        provider?.unbindAll()
        camera = null
        lastBindKey = null
        analysisExecutor.shutdown()
    }
}
