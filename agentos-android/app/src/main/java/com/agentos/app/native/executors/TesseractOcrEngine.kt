package com.agentos.app.native.executors

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

// Defense-in-depth alongside CameraXStillCapture's own capture-resolution cap
// (AGENTOS_F34_DEVICE_PLAN.md Phase 2 audit — camera_ocr measured at 63.5s before
// either fix, root-caused to Tesseract running full-resolution recognition on a
// ~50MP bitmap). Bounding it again here means this engine's recognition time stays
// predictable even if some future caller ever hands it an oversized bitmap from
// somewhere other than that one capture path.
private const val MAX_OCR_DIMENSION = 1920

/**
 * Wraps TessBaseAPI (tesseract4android — Apache-2.0, fully offline, no Play
 * Services dependency). Tesseract's native API requires a real filesystem
 * path, so the bundled `assets/tessdata/eng.traineddata` (~15MB, downloaded
 * from the official tesseract-ocr/tessdata_best release — swapped 2026-09-18
 * from tessdata_fast's speed-optimized ~4MB model; OCR here already runs as
 * a background executor, not blocking real-time UI, so trading some speed
 * for accuracy is the right call on a medical-dosing feature) is copied to
 * internal storage on first use, not read directly from the APK.
 */
class TesseractOcrEngine(private val appContext: Context) {

    private val tessDataRoot: File by lazy { ensureTrainedDataCopied() }

    /** Returns (recognizedText, meanConfidence 0f..1f). */
    fun recognize(bitmap: Bitmap): Pair<String, Float> {
        val api = TessBaseAPI()
        try {
            check(api.init(tessDataRoot.absolutePath, "eng")) { "Tesseract init failed" }
            // Sauvola's local/adaptive binarization (ThresholdMethod::Sauvola = 2, see
            // tesseract's own src/ccmain/thresholder.h) instead of the untouched default
            // (legacy global Otsu, value 0) — added 2026-09-18. A phone-camera photo of a
            // prescription routinely has uneven lighting across the page (a shadow from the
            // hand/phone holding it, a window glare on one corner); a *global* threshold picks
            // one cutoff for the whole image and can lose real text under a shadow, while
            // Sauvola thresholds each local neighborhood independently, which is exactly the
            // failure mode a photographed (not flatbed-scanned) document hits. This is a
            // built-in Tesseract 5.x engine parameter, not custom bitmap-processing code, so
            // it inherits Tesseract's own well-tested implementation rather than a hand-rolled
            // one. Set after init(), before setImage() — this parameter governs
            // ImageThresholder's behavior during SetImage, not model loading at Init time, so
            // (unlike some Tesseract config vars) it's a normal runtime variable here.
            api.setVariable("thresholding_method", "2")
            api.setImage(downscaleIfNeeded(bitmap))
            val text = api.getUTF8Text() ?: ""
            val confidence = api.meanConfidence() / 100f
            return text to confidence
        } finally {
            api.recycle()
        }
    }

    private fun downscaleIfNeeded(bitmap: Bitmap): Bitmap {
        val longestEdge = maxOf(bitmap.width, bitmap.height)
        if (longestEdge <= MAX_OCR_DIMENSION) return bitmap
        val scale = MAX_OCR_DIMENSION.toFloat() / longestEdge
        val targetWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val targetHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, /* filter = */ true)
    }

    // TessBaseAPI.init(dataPath, lang) expects dataPath to be the PARENT of
    // a "tessdata" directory (i.e. dataPath/tessdata/eng.traineddata) —
    // the same convention as classic Tesseract, not tesseract4android-specific.
    //
    // Re-copies whenever the bundled asset's size differs from what's already cached —
    // not just "if missing". A bare `!target.exists()` check (the original shape here)
    // would silently keep serving a stale cached copy forever on any device that already
    // ran an earlier APK version, even after this file's own bundled asset is swapped for
    // a different model (e.g. the 2026-09-18 tessdata_fast -> tessdata_best upgrade) —
    // real risk on the already-provisioned F34, which had already cached the old ~4MB
    // fast model to internal storage. Comparing size (not a hash) is enough here: the two
    // traineddata variants this project would ever bundle differ by ~11MB, not by a few
    // bytes, so a same-size false negative isn't a real risk worth hashing to avoid.
    //
    // Real bug found and fixed on the real F34, 2026-09-18: an earlier version of this
    // method used `assets.openFd(...).length` to get the bundled size, which throws
    // `FileNotFoundException: ...it is probably compressed` — AAPT compresses .traineddata
    // like most asset types by default, and openFd() only works on assets stored
    // uncompressed in the APK. `assets.open(...).available()` works regardless of
    // compression (Android's asset InputStream knows the decompressed size upfront), so it
    // doesn't require declaring `.traineddata` as a noCompress extension in build.gradle.kts.
    private fun ensureTrainedDataCopied(): File {
        val root = File(appContext.filesDir, "tesseract")
        val tessdataDir = File(root, "tessdata")
        val target = File(tessdataDir, "eng.traineddata")
        val bundledSize = appContext.assets.open("tessdata/eng.traineddata").use { it.available() }
        if (!target.exists() || target.length() != bundledSize.toLong()) {
            tessdataDir.mkdirs()
            appContext.assets.open("tessdata/eng.traineddata").use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return root
    }
}
