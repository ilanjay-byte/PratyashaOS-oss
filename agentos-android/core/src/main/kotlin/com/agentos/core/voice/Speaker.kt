package com.agentos.core.voice

/** Turns text into spoken audio — mirrors [VoiceTranscriber]'s shape. The real
 *  implementation ([com.agentos.app.ai.PiperSpeaker]) is Android-only (on-device
 *  Piper TTS via sherpa-onnx), so only the contract lives in `:core`. */
fun interface Speaker {
    suspend fun speak(text: String)
}
