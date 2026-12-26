package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

/** Low-latency 24 kHz mono 16-bit PCM streamer with generation-tagged barge-in interruption. */
class PcmPlayer(
    private val onAudioLevel: (Float) -> Unit = {},
    private val onPlaybackIdle: () -> Unit = {},
) {
    private data class Chunk(val gen: Long, val pcm: ByteArray)

    private val queue = LinkedBlockingQueue<Chunk>()
    private val generation = AtomicLong(0L)
    private val running = AtomicBoolean(false)
    private val trackLock = Any()

    @Volatile
    private var audioTrack: AudioTrack? = null
    @Volatile
    private var playThread: Thread? = null
    @Volatile
    private var isCurrentlyPlaying = false

    fun start() {
        if (running.getAndSet(true)) return
        synchronized(trackLock) {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(2400)
            val bufferSize = maxOf(minBuf, 2400)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
                .also { it.play() }
        }

        playThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            while (running.get()) {
                val item = try {
                    queue.poll(80, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }
                if (item == null) {
                    if (isCurrentlyPlaying) {
                        isCurrentlyPlaying = false
                        onAudioLevel(0f)
                        onPlaybackIdle()
                    }
                    continue
                }
                if (item.gen != generation.get()) continue
                isCurrentlyPlaying = true
                onAudioLevel(computeRmsLevel(item.pcm))
                synchronized(trackLock) {
                    val track = audioTrack
                    if (track != null && item.gen == generation.get() && running.get()) {
                        track.write(item.pcm, 0, item.pcm.size, AudioTrack.WRITE_BLOCKING)
                    }
                }
            }
            onAudioLevel(0f)
        }, "JarvisPcmPlayer").apply { start() }
    }

    fun enqueue(pcmBytes: ByteArray) {
        if (!running.get() || pcmBytes.isEmpty()) return
        queue.offer(Chunk(generation.get(), pcmBytes))
    }

    fun interrupt() {
        generation.incrementAndGet()
        queue.clear()
        isCurrentlyPlaying = false
        onAudioLevel(0f)
        synchronized(trackLock) {
            val track = audioTrack ?: return
            runCatching {
                track.pause()
                track.flush()
                track.play()
            }
        }
    }

    fun hasPendingAudio(): Boolean = isCurrentlyPlaying || queue.isNotEmpty()

    fun waitUntilDrained(timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (running.get() && System.currentTimeMillis() < deadline) {
            if (!isCurrentlyPlaying && queue.isEmpty()) {
                Thread.sleep(60)
                if (!isCurrentlyPlaying && queue.isEmpty()) return
            }
            Thread.sleep(30)
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        generation.incrementAndGet()
        queue.clear()
        isCurrentlyPlaying = false
        onAudioLevel(0f)
        synchronized(trackLock) {
            audioTrack?.let { track ->
                runCatching {
                    track.pause()
                    track.flush()
                    track.stop()
                    track.release()
                }
            }
            audioTrack = null
        }
        playThread?.interrupt()
        playThread = null
    }

    companion object {
        const val SAMPLE_RATE = 24_000

        private fun computeRmsLevel(pcm: ByteArray): Float {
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
            val rms = sqrt(sum / samples.coerceAtLeast(1)) / 9500.0
            return rms.toFloat().coerceIn(0f, 1f)
        }
    }
}
