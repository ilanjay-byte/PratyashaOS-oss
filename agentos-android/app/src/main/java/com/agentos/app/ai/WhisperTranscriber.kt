package com.agentos.app.ai

import android.content.Context
import android.util.Log
import com.agentos.core.voice.VoiceTranscriber
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "WhisperTranscriber"
private const val SAMPLE_RATE_HZ = 16_000
/** 0.3 s — anything shorter has no speech to recognise. */
private const val MIN_SAMPLES = SAMPLE_RATE_HZ * 3 / 10
private const val MODEL_ASSET_DIR = "models/whisper-tiny-en"
private const val ENCODER_ASSET = "tiny.en-encoder.int8.onnx"
private const val DECODER_ASSET = "tiny.en-decoder.int8.onnx"
private const val TOKENS_ASSET = "tiny.en-tokens.txt"

/**
 * Real on-device speech-to-text — Whisper Tiny (English-only) via sherpa-onnx's prebuilt
 * offline (whole-utterance) recognizer. Replaces AgentFlowController.triggerDemo's typed
 * animation as the actual way `listening` produces a transcript; see AudioCapture for the
 * mic side. Non-streaming by design: sherpa-onnx's OfflineRecognizer decodes a full
 * utterance in one pass, matching ListeningOverlay's tap-to-stop-then-finalize flow.
 */
class WhisperTranscriber(private val appContext: Context) : VoiceTranscriber {
    private val recognizer: OfflineRecognizer by lazy { buildRecognizer() }

    override suspend fun transcribe(samples: FloatArray): String = withContext(Dispatchers.IO) {
        // sherpa-onnx's Whisper decode null-dereferenced natively and killed the whole app on
        // 2026-11-06 (SIGSEGV in OfflineRecognizer.decode). Guard both likely triggers: a
        // too-short/empty recording (mic tapped and released), and two decodes at once on the
        // one, non-thread-safe recognizer.
        if (samples.size < MIN_SAMPLES || samples.any { it.isNaN() }) {
            Log.w(TAG, "Skipping a ${samples.size}-sample recording (too short to transcribe)")
            return@withContext ""
        }
        decodeLock.withLock { decode(samples) }
    }

    private val decodeLock = kotlinx.coroutines.sync.Mutex()

    private fun decode(samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE_HZ)
            recognizer.decode(stream)
            val text = recognizer.getResult(stream).text
            Log.i(TAG, "Whisper transcript: \"$text\"")
            return text
        } finally {
            stream.release()
        }
    }

    private fun buildRecognizer(): OfflineRecognizer {
        val modelDir = File(appContext.filesDir, "whisper-tiny-en")
        val encoder = copyAssetToInternalStorage(modelDir, ENCODER_ASSET)
        val decoder = copyAssetToInternalStorage(modelDir, DECODER_ASSET)
        val tokens = copyAssetToInternalStorage(modelDir, TOKENS_ASSET)
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE_HZ, featureDim = 80),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = encoder.absolutePath,
                    decoder = decoder.absolutePath,
                ),
                tokens = tokens.absolutePath,
                modelType = "whisper",
            ),
        )
        return OfflineRecognizer(config = config)
    }

    private fun copyAssetToInternalStorage(modelDir: File, fileName: String): File {
        val outFile = File(modelDir, fileName)
        if (!outFile.exists()) {
            modelDir.mkdirs()
            appContext.assets.open("$MODEL_ASSET_DIR/$fileName").use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return outFile
    }
}
