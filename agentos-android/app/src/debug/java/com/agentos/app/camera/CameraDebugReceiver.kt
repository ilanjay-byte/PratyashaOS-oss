package com.agentos.app.camera

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Log
import kotlinx.coroutines.launch

/**
 * Camera capability probe (debug only):
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.camera.debug.PROBE
 * Logs, per app-visible camera id: facing, focal lengths, min focus distance, AF modes, AE
 * compensation range/step, face-detect modes, scene modes, capabilities, physical ids, video
 * profiles, and Camera2 extensions (Bokeh/HDR/Night/FaceRetouch/Auto).
 */
class CameraDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "com.agentos.app.camera.debug.MANUAL_TEST") {
            // With the AgentOS camera open: sets manual ISO/shutter, manual focus and a WB preset,
            // and logs what the sensor actually reported back for each (CaptureResult), then resets.
            val pending = goAsync()
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                try {
                    val c = CameraController.active ?: error("open the AgentOS camera first")
                    fun live(label: String) { val s = c.state.value; Log.i(TAG, "MANUAL_TEST $label -> iso=${s.liveIso} exposureNs=${s.liveExposureNs} focus=${s.focusDiopters} supported(exp=${s.manualExposureSupported}, focus=${s.manualFocusSupported}) ranges iso=${s.isoRange} exp=${s.exposureRangeNs} f/${s.aperture}") }
                    live("auto")
                    c.updateManual { it.copy(iso = 800, exposureNs = 33_333_333L) }; kotlinx.coroutines.delay(1500); live("set ISO800 1/30s")
                    c.updateManual { it.copy(iso = 100, exposureNs = 4_000_000L) }; kotlinx.coroutines.delay(1500); live("set ISO100 1/250s")
                    c.updateManual { it.copy(iso = 3200, exposureNs = 100_000_000L) }; kotlinx.coroutines.delay(1500); live("set ISO3200 1/10s")
                    c.updateManual { it.copy(iso = null, exposureNs = null, focusDiopters = 10f) }; kotlinx.coroutines.delay(1500); live("set focus 10 diopters (10 cm)")
                    c.updateManual { it.copy(focusDiopters = 0.5f) }; kotlinx.coroutines.delay(1500); live("set focus 0.5 diopters (2 m)")
                    c.updateManual { it.copy(focusDiopters = null, longExposureAuto = true) }; kotlinx.coroutines.delay(1500); live("auto, long-exposure fps 8-30")
                    c.resetManual(); kotlinx.coroutines.delay(1000); live("reset")
                } catch (e: Exception) {
                    Log.e(TAG, "MANUAL_TEST failed", e)
                } finally {
                    pending.finish()
                }
            }
            return
        }
        if (intent.action != "com.agentos.app.camera.debug.PROBE") return
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        Log.i(TAG, "cameraIdList=${cm.cameraIdList.toList()}")
        for (id in cm.cameraIdList) {
            val c = cm.getCameraCharacteristics(id)
            val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraMetadata.LENS_FACING_BACK -> "BACK"; CameraMetadata.LENS_FACING_FRONT -> "FRONT"; else -> "EXTERNAL"
            }
            val ext = if (Build.VERSION.SDK_INT >= 31) runCatching { cm.getCameraExtensionCharacteristics(id).supportedExtensions }.getOrNull() else null
            Log.i(TAG, "id=$id facing=$facing focal=${c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList()} " +
                "minFocusDiopters=${c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)} " +
                "hyperfocal=${c.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE)} " +
                "pixels=${c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)} " +
                "hwLevel=${c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)}")
            Log.i(TAG, "   afModes=${c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList()} " +
                "aeRange=${c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)} aeStep=${c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)} " +
                "faceModes=${c.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.toList()} maxFaces=${c.get(CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT)} " +
                "scenes=${c.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES)?.toList()} " +
                "flash=${c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)} " +
                "zoomMax=${c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)} " +
                "zoomRange=${if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null}")
            Log.i(TAG, "   caps=${c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList()} " +
                "physical=${if (Build.VERSION.SDK_INT >= 28) c.physicalCameraIds else null} " +
                "extensions=${ext?.map { extName(it) }} " +
                "stabilization=${c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toList()} " +
                "ois=${c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toList()}")
            Log.i(TAG, "   geometry: physicalMm=${c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)} pixelArray=${c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)} " +
                "activeArray=${c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)} preCorrection=${c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)} " +
                "intrinsics=${if (Build.VERSION.SDK_INT >= 28) c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)?.toList() else null} " +
                "distortion=${if (Build.VERSION.SDK_INT >= 28) c.get(CameraCharacteristics.LENS_DISTORTION)?.toList() else null}")
            Log.i(TAG, "   controls: apertures=${c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList()} " +
                "iso=${c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)} exposureNs=${c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)} " +
                "awbModes=${c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toList()} aeModes=${c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.toList()} " +
                "aeFps=${c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList()} aeLock=${c.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE)} " +
                "awbLock=${c.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE)} maxRegions(ae/awb/af)=${c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE)}/${c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AWB)}/${c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF)} " +
                "nr=${c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.toList()} edge=${c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.toList()} " +
                "focusCalibration=${c.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)} controlModes=${if (Build.VERSION.SDK_INT >= 28) c.get(CameraCharacteristics.CONTROL_AVAILABLE_MODES)?.toList() else null}")
            if (Build.VERSION.SDK_INT >= 28) {
                for (pid in c.physicalCameraIds) {
                    val p = cm.getCameraCharacteristics(pid)
                    Log.i(TAG, "   physical $pid focal=${p.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList()} " +
                        "minFocusDiopters=${p.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)} pixels=${p.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)} " +
                        "afModes=${p.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList()}")
                }
            }
        }
    }

    private fun extName(e: Int) = when (e) { 0 -> "AUTO"; 1 -> "FACE_RETOUCH"; 2 -> "BOKEH"; 3 -> "HDR"; 4 -> "NIGHT"; else -> "ext$e" }

    companion object { private const val TAG = "CameraProbe" }
}
