package com.agentos.app.native.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.delay

/**
 * Plays a fully-generated PCM float buffer — the playback counterpart to
 * [AudioCapture]. Used by [com.agentos.app.ai.PiperSpeaker], which generates the
 * whole utterance in one pass (not streamed), so MODE_STATIC + a single write() is
 * the natural fit.
 */
class AudioPlayback {
    suspend fun play(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty()) return
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(samples.size * 4) // ENCODING_PCM_FLOAT = 4 bytes/sample
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            track.play()
            val durationMs = (samples.size.toDouble() / sampleRate * 1000).toLong()
            delay(durationMs)
        } finally {
            track.stop()
            track.release()
        }
    }
}
