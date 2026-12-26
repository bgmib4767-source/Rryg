package com.jarvis.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/** 16 kHz mono 16-bit PCM recorder streaming 20 ms (640-byte) chunks with hardware AEC. */
class MicRecorder(
    private val muteInitialMs: Long = 110L,
    private val onAudioLevel: (Float) -> Unit = {},
    private val onPcmChunk: (ByteArray) -> Unit,
    private val onError: (String) -> Unit = {},
) {
    private val recording = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (recording.get()) return true

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            onError("mic unavailable")
            return false
        }
        val bufSize = maxOf(minBuf, CHUNK_BYTES * 4)

        val record = openBestAudioRecord(bufSize)
        if (record == null) {
            onError("mic unavailable")
            return false
        }

        audioRecord = record
        attachAudioEffects(record.audioSessionId)

        runCatching { record.startRecording() }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            release()
            // Retry once with plain MIC source if VOICE_COMMUNICATION failed to start recording
            val fallback = openAudioRecord(MediaRecorder.AudioSource.MIC, bufSize)
            if (fallback == null) {
                onError("mic failed")
                return false
            }
            audioRecord = fallback
            attachAudioEffects(fallback.audioSessionId)
            runCatching { fallback.startRecording() }
            if (fallback.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                release()
                onError("mic failed")
                return false
            }
        }

        recording.set(true)
        val startMs = System.currentTimeMillis()
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(CHUNK_BYTES)
            while (recording.get()) {
                val rec = audioRecord ?: break
                val read = rec.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (read < 0) break
                    continue
                }
                val chunk = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                val muted = System.currentTimeMillis() - startMs < muteInitialMs
                if (!muted) {
                    onAudioLevel(computeLevel(chunk))
                    onPcmChunk(chunk)
                }
            }
            onAudioLevel(0f)
        }, "JarvisMicRecorder").apply { start() }
        return true
    }

    fun stop() {
        recording.set(false)
        onAudioLevel(0f)
        release()
        thread?.interrupt()
        thread = null
    }

    private fun release() {
        runCatching { aec?.release() }
        aec = null
        runCatching { ns?.release() }
        ns = null
        audioRecord?.let { rec ->
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
        audioRecord = null
    }

    @SuppressLint("MissingPermission")
    private fun openBestAudioRecord(bufSize: Int): AudioRecord? {
        return openAudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, bufSize)
            ?: openAudioRecord(MediaRecorder.AudioSource.MIC, bufSize)
    }

    @SuppressLint("MissingPermission")
    private fun openAudioRecord(source: Int, bufSize: Int): AudioRecord? {
        val rec = runCatching {
            AudioRecord(
                source,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize,
            )
        }.getOrNull() ?: return null
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            return null
        }
        return rec
    }

    private fun attachAudioEffects(sessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            runCatching {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
        if (NoiseSuppressor.isAvailable()) {
            runCatching {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_BYTES = 640 // 20 ms at 16 kHz mono 16-bit PCM

        private fun computeLevel(pcm: ByteArray): Float {
            if (pcm.size < 2) return 0f
            var sum = 0.0
            val samples = pcm.size / 2
            var i = 0
            while (i + 1 < pcm.size) {
                val lo = pcm[i].toInt() and 0xFF
                val hi = pcm[i + 1].toInt()
                val sample = ((hi shl 8) or lo).toShort().toDouble()
                sum += sample * sample
                i += 2
            }
            val rms = sqrt(sum / samples.coerceAtLeast(1)) / 6500.0
            return rms.toFloat().coerceIn(0f, 1f)
        }
    }
}
