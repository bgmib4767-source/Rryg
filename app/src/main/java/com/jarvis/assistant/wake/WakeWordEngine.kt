package com.jarvis.assistant.wake

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import com.google.gson.JsonParser
import org.vosk.Model
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean

/** Offline Vosk wake-word listener constrained to exact Jarvis wake phrases. */
class WakeWordEngine(
    private val onWakeDetected: () -> Unit,
    private val onError: (String) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private val lock = Any()

    @Volatile
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var recognizer: Recognizer? = null
    @Volatile
    private var workerThread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(model: Model): Boolean {
        synchronized(lock) {
            if (running.get()) return true

            val rec = runCatching { Recognizer(model, SAMPLE_RATE.toFloat(), GRAMMAR_JSON) }.getOrNull()
            if (rec == null) {
                onError("wake init failed")
                return false
            }

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) {
                runCatching { rec.close() }
                onError("mic unavailable")
                return false
            }

            val bufSize = maxOf(minBuf, CHUNK_SHORTS * 2 * 4)
            val record = openBestRecord(bufSize)
            if (record == null) {
                runCatching { rec.close() }
                onError("mic unavailable")
                return false
            }

            runCatching { record.startRecording() }
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                runCatching { record.release() }
                val fallback = openRecord(MediaRecorder.AudioSource.MIC, bufSize)
                if (fallback == null) {
                    runCatching { rec.close() }
                    onError("mic failed")
                    return false
                }
                runCatching { fallback.startRecording() }
                if (fallback.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    runCatching { fallback.release() }
                    runCatching { rec.close() }
                    onError("mic failed")
                    return false
                }
                audioRecord = fallback
            } else {
                audioRecord = record
            }

            recognizer = rec
            running.set(true)

            val thread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                val pcm = ShortArray(CHUNK_SHORTS)
                while (running.get()) {
                    val activeRec = audioRecord ?: break
                    val activeVosk = recognizer ?: break
                    val read = activeRec.read(pcm, 0, pcm.size)
                    if (read <= 0) {
                        if (read < 0) break
                        continue
                    }
                    if (activeVosk.acceptWaveForm(pcm, read)) {
                        val resultJson = activeVosk.result
                        if (isExactWakeMatch(resultJson)) {
                            running.set(false)
                            onWakeDetected()
                            break
                        }
                    }
                    // Ignore partialResult completely to avoid false positives.
                }
            }, "JarvisWakeWord").apply { start() }
            workerThread = thread
            return true
        }
    }

    /** Synchronously stops and releases AudioRecord and closes Recognizer before any live session starts. */
    fun stopSynchronously() {
        val threadToJoin: Thread?
        synchronized(lock) {
            running.set(false)
            threadToJoin = workerThread
            workerThread = null

            audioRecord?.let { rec ->
                runCatching {
                    if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        rec.stop()
                    }
                }
                runCatching { rec.release() }
            }
            audioRecord = null

            recognizer?.let { vosk ->
                runCatching { vosk.close() }
            }
            recognizer = null
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            threadToJoin.interrupt()
            runCatching { threadToJoin.join(350L) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openBestRecord(bufSize: Int): AudioRecord? {
        return openRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufSize)
            ?: openRecord(MediaRecorder.AudioSource.MIC, bufSize)
    }

    @SuppressLint("MissingPermission")
    private fun openRecord(source: Int, bufSize: Int): AudioRecord? {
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

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHUNK_SHORTS = 1600 // 100 ms chunks for responsive wake finalization

        val WAKE_PHRASES: Set<String> = setOf("hey jarvis", "ok jarvis", "jarvis")
        private const val GRAMMAR_JSON = """["hey jarvis","ok jarvis","jarvis","[unk]"]"""

        fun isExactWakeMatch(voskResultJson: String?): Boolean {
            if (voskResultJson.isNullOrBlank()) return false
            val text = runCatching {
                JsonParser.parseString(voskResultJson).asJsonObject.get("text")?.asString
            }.getOrNull()?.trim()?.lowercase() ?: return false
            return text in WAKE_PHRASES
        }
    }
}
