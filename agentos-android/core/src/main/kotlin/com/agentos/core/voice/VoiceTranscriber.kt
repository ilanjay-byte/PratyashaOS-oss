package com.agentos.core.voice

/** Turns a captured utterance into text — mirrors [com.agentos.core.classify.IntentClassifier]'s
 *  shape. The real implementation ([com.agentos.app.ai.WhisperTranscriber]) is Android-only
 *  (on-device Whisper Tiny via sherpa-onnx), so only the contract lives in `:core`. */
fun interface VoiceTranscriber {
    suspend fun transcribe(samples: FloatArray): String
}
