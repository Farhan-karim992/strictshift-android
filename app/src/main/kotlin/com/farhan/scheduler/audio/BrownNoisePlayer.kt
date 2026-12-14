package com.farhan.scheduler.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.random.Random

class BrownNoisePlayer {
    @Volatile
    private var playing = false
    private var worker: Thread? = null
    private var track: AudioTrack? = null

    fun isPlaying(): Boolean = playing

    fun toggle(): Boolean {
        if (playing) stop() else start()
        return playing
    }

    fun start() {
        if (playing) return
        playing = true
        worker = thread(start = true, isDaemon = true, name = "BrownNoiseAudio") {
            val sampleRate = 22050
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            track = audioTrack
            val buffer = ShortArray(minBuf / 2)
            var last = 0.0
            try {
                audioTrack.play()
                while (playing) {
                    for (i in buffer.indices) {
                        val white = Random.nextDouble(-1.0, 1.0)
                        last = (last + 0.02 * white) / 1.02
                        buffer[i] = (last * 9000.0).toInt().coerceIn(-32000, 32000).toShort()
                    }
                    audioTrack.write(buffer, 0, buffer.size)
                }
            } catch (_: Throwable) {
                // Audio stopped cleanly
            } finally {
                try {
                    audioTrack.stop()
                    audioTrack.release()
                } catch (_: Throwable) {
                }
                track = null
            }
        }
    }

    fun stop() {
        playing = false
        try {
            worker?.interrupt()
        } catch (_: Throwable) {
        }
        worker = null
    }
}
