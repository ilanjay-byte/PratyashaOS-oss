package com.agentos.app.native.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val SAMPLE_RATE_HZ = 16_000

/**
 * Raw 16kHz mono PCM16 mic capture — the caller (AgentOSScreen) owns start/stop around a
 * single utterance; there's no continuous background service since capture only ever runs
 * while ListeningOverlay is on screen. Feeds [com.agentos.app.ai.WhisperTranscriber], which
 * expects [-1, 1]-normalized float samples at this same sample rate.
 */
class AudioCapture {
    private var audioRecord: AudioRecord? = null
    private var readJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val chunks = mutableListOf<ShortArray>()

    // Caller (AgentOSScreen's mic button) must have already confirmed RECORD_AUDIO is
    // granted before calling start() — same convention as SensorFusionService's location
    // updates.
    @Suppress("MissingPermission")
    fun start() {
        // Guards against a re-entrant start() (e.g. a touch that reaches a mic button
        // underneath ListeningOverlay) spawning a second concurrent read loop onto the
        // same `chunks` list — that raced two unsynchronized ArrayList mutators and
        // crashed with ConcurrentModificationException during testing.
        if (readJob?.isActive == true) return
        synchronized(chunks) { chunks.clear() }
        val minBufferSizeBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBufferSizeBytes * 2,
        )
        audioRecord = record
        record.startRecording()
        readJob = scope.launch {
            val buffer = ShortArray(minBufferSizeBytes / 2)
            while (isActive) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) synchronized(chunks) { chunks.add(buffer.copyOf(read)) }
            }
        }
    }

    /** Stops recording and returns the captured utterance as [-1, 1]-normalized samples. */
    suspend fun stop(): FloatArray {
        readJob?.cancelAndJoin()
        readJob = null
        audioRecord?.stop()
        audioRecord?.release()
        audioRecord = null

        val snapshot = synchronized(chunks) { chunks.toList().also { chunks.clear() } }
        val totalSamples = snapshot.sumOf { it.size }
        val samples = FloatArray(totalSamples)
        var offset = 0
        for (chunk in snapshot) {
            for (value in chunk) samples[offset++] = value / 32768f
        }
        return samples
    }
}
