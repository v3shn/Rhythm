package com.v3shn.rhythm

import java.nio.ByteBuffer
import kotlin.math.sqrt

/** Compact, time-indexed envelope shared between the playback and UI threads.
 * The decoder can skip or revisit any interval, so never append based on wall time. */
internal class TrackWave(@Volatile var durationMs: Int) {
    private val heights = FloatArray(BINS)
    private val counts = IntArray(BINS)

    // ExoPlayer 2.17 starts each single-period source on a shifted renderer clock.
    // Keep the media offset after seeks rather than treating the first sample as zero.
    fun sampleRenderer(pcm: ByteBuffer, presentationUs: Long, channels: Int) {
        val mediaUs = if (presentationUs >= RENDERER_ORIGIN_US) presentationUs - RENDERER_ORIGIN_US else presentationUs
        sample(pcm, mediaUs, channels)
    }

    /** A sparse RMS sample of interleaved little-endian signed 16-bit PCM.
     * Absolute reads leave the buffer's position, limit and byte order untouched. */
    fun sample(pcm: ByteBuffer, timeUs: Long, channels: Int) {
        val duration = durationMs * 1000L
        if (timeUs < 0 || timeUs >= duration || channels !in 1..32 || pcm.remaining() < 2) return
        val bin = (timeUs * BINS / duration).toInt()
        val step = channels * 2 * 17
        var i = pcm.position()
        var energy = 0.0
        var count = 0
        while (i + 1 < pcm.limit()) {
            val value = (pcm.get(i + 1).toInt() shl 8) or (pcm.get(i).toInt() and 255)
            energy += value * value
            count++
            // Include the other channel on stereo material, including hard-panned recordings.
            if (channels > 1 && i + 3 < pcm.limit()) {
                val right = (pcm.get(i + 3).toInt() shl 8) or (pcm.get(i + 2).toInt() and 255)
                energy += right * right
                count++
            }
            i += step
        }
        val rms = sqrt(energy / count) / 32768.0
        // Gently compress the dynamic range so quieter passages remain visible.
        val level = (.035 + 1.38 * sqrt(rms)).coerceAtMost(1.0).toFloat()
        synchronized(this) {
            val n = (counts[bin] + 1).coerceAtMost(128)
            counts[bin] = n
            heights[bin] += (level - heights[bin]) / n
        }
    }

    /** Zero means unseen. Decoded silence has a short, visible bar. */
    @Synchronized fun copyTo(target: FloatArray) {
        heights.copyInto(target)
    }

    companion object {
        const val BINS = 512
        // MediaPeriodQueue.INITIAL_RENDERER_POSITION_OFFSET_US is package-private.
        private const val RENDERER_ORIGIN_US = 1_000_000_000_000L
    }
}
