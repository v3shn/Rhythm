package com.v3shn.rhythm

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class TrackWaveTest {
    private fun snapshot(wave: TrackWave) = FloatArray(TrackWave.BINS).also { wave.copyTo(it) }
    private fun pcm(value: Int) = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN).apply {
        for (i in 0 until 128) putShort(i * 2, value.toShort())
    }

    @Test fun positionsAreTimeIndexedAcrossSeeks() {
        val wave = TrackWave(10000)
        wave.sample(pcm(9000), 7500000, 1)
        wave.sample(pcm(1600), 2500000, 1)
        val heights = snapshot(wave)
        assertEquals(2, heights.count { it > 0 })
        assertTrue(heights[384] > heights[128])
        assertEquals(0f, heights[256], 0f)
    }

    @Test fun neverConsumesOrEditsPcm() {
        val wave = TrackWave(1000)
        val pcm = pcm(7400)
        pcm.position(32)
        pcm.limit(110)
        pcm.order(ByteOrder.BIG_ENDIAN)
        val before = pcm.array().copyOf()
        wave.sample(pcm, 0, 2)
        assertEquals(32, pcm.position())
        assertEquals(110, pcm.limit())
        assertEquals(ByteOrder.BIG_ENDIAN, pcm.order())
        assertArrayEquals(before, pcm.array())
        assertTrue(snapshot(wave)[0] > .5f)
    }

    @Test fun mapsExoRendererClockAfterSeek() {
        val wave = TrackWave(90000)
        wave.sampleRenderer(pcm(8000), 1_000_045_000_000L, 2)
        wave.sampleRenderer(pcm(8000), 0, 2)
        val heights = snapshot(wave)
        assertTrue(heights[256] > 0f)
        assertEquals(heights[256], heights[0], 0f)
    }

    @Test fun silenceAndLoudPassagesRemainDistinct() {
        val wave = TrackWave(1000)
        wave.sample(pcm(0), 0, 1)
        wave.sample(pcm(-32768), 500000, 1)
        val heights = snapshot(wave)
        assertTrue(heights[0] in 0.01f..0.1f)
        assertEquals(1f, heights[256], 0f)
        assertEquals(0f, heights[128], 0f)
    }

    @Test fun stereoIncludesRightChannel() {
        val wave = TrackWave(1000)
        val pcm = pcm(0)
        for (i in 2 until pcm.limit() step 4) pcm.putShort(i, 16000)
        wave.sample(pcm, 999999, 2)
        assertTrue(snapshot(wave).last() > .5f)
    }

    @Test fun unknownDurationAndTimestampsAreIgnored() {
        val wave = TrackWave(0)
        wave.sample(pcm(4000), 0, 2)
        wave.durationMs = 90000
        wave.sample(pcm(4000), -1, 2)
        wave.sample(pcm(4000), 90000000, 2)
        wave.sample(ByteBuffer.allocate(1), 0, 2)
        wave.sample(pcm(4000), 0, 0)
        assertTrue(snapshot(wave).all { it == 0f })
    }
}
