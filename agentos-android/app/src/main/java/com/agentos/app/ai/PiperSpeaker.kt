package com.agentos.app.ai

import android.content.Context
import android.util.Log
import com.agentos.app.native.voice.AudioPlayback
import com.agentos.core.voice.Speaker
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "PiperSpeaker"
private const val MODEL_ASSET_DIR = "models/piper-ljspeech-medium"
private const val DATA_DIR_ASSET_PATH = "$MODEL_ASSET_DIR/espeak-ng-data"

/**
 * Real on-device spoken output — Piper "en_US-ljspeech-medium" voice via sherpa-onnx's offline
 * TTS engine, the same AAR already vendored for AudioCapture/WhisperTranscriber's STT.
 *
 * `model`/`tokens` load fine straight from the APK's AssetManager (newFromAsset), but
 * `dataDir` (espeak-ng's ~355-file phoneme dictionary tree) does not — confirmed by a
 * real on-device crash during testing: sherpa-onnx's underlying espeak-ng C library opens
 * dataDir with plain filesystem calls, which can't see into the APK's asset space. Its
 * own warning log points at the exact fix: copy that one subtree to real storage first
 * (mirroring sherpa-onnx's own reference `TtsEngine.kt#copyDataDir`), same as this
 * codebase's usual copy-to-internal-storage pattern (TesseractOcrEngine/PaddleOcrEngine).
 */
class PiperSpeaker(private val appContext: Context) : Speaker {
    private val tts: OfflineTts by lazy { buildTts() }
    private val playback = AudioPlayback()

    override suspend fun speak(text: String) = withContext(Dispatchers.IO) {
        val (samples, sampleRate) = generateSamples(text)
        playback.play(samples, sampleRate)
    }

    /**
     * Raw synthesis without playback — extracted out of [speak] (not duplicated) so
     * AGENTOS_F34_DEVICE_PLAN.md Phase 2's Whisper/Piper round-trip audit (generate
     * speech here, feed straight into WhisperTranscriber, compare text) has real
     * audio to work with instead of needing actual human speech recorded on-device.
     */
    suspend fun generateSamples(text: String): Pair<FloatArray, Int> = withContext(Dispatchers.IO) {
        val audio = tts.generate(text = text)
        Log.i(TAG, "Generated ${audio.samples.size} samples @ ${audio.sampleRate}Hz for: \"$text\"")
        audio.samples to audio.sampleRate
    }

    private fun buildTts(): OfflineTts {
        copyAssetTree(DATA_DIR_ASSET_PATH)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = "$MODEL_ASSET_DIR/en_US-ljspeech-medium.onnx",
                    tokens = "$MODEL_ASSET_DIR/tokens.txt",
                    dataDir = File(appContext.filesDir, DATA_DIR_ASSET_PATH).absolutePath,
                ),
                numThreads = 2,
            ),
        )
        return OfflineTts(assetManager = appContext.assets, config = config)
    }

    // Recursively mirrors an assets/ subtree onto real storage — assets.list(path) returns
    // an empty array for a leaf file, non-empty for a directory (there's no other way to
    // distinguish the two via AssetManager).
    private fun copyAssetTree(path: String) {
        val children = appContext.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            val outFile = File(appContext.filesDir, path)
            if (!outFile.exists()) {
                outFile.parentFile?.mkdirs()
                appContext.assets.open(path).use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
        } else {
            for (child in children) copyAssetTree("$path/$child")
        }
    }
}
