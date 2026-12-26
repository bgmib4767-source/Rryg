package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Plays a brief synthetic two-tone start chime on connect without external audio assets. */
object ChimePlayer {
    private const val SAMPLE_RATE = 24_000

    fun playStartChime() {
        thread(name = "JarvisChime", isDaemon = true) {
            runCatching {
                val pcm = buildTwoToneChime()
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val format = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(130)
                track.stop()
                track.release()
            }
        }
    }

    private fun buildTwoToneChime(): ShortArray {
        val tone1Samples = (SAMPLE_RATE * 0.045).toInt()
        val tone2Samples = (SAMPLE_RATE * 0.055).toInt()
        val out = ShortArray(tone1Samples + tone2Samples)

        for (i in 0 until tone1Samples) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-t * 36.0) * (1.0 - exp(-t * 400.0))
            out[i] = (sin(2.0 * PI * 660.0 * t) * env * 6000.0).toInt().toShort()
        }
        for (i in 0 until tone2Samples) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-t * 28.0) * (1.0 - exp(-t * 400.0))
            out[tone1Samples + i] = (sin(2.0 * PI * 880.0 * t) * env * 6500.0).toInt().toShort()
        }
        return out
    }
}
