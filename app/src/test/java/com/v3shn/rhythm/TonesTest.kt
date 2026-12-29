package com.v3shn.rhythm

import org.junit.Assert.*
import org.junit.Test

class TonesTest {
    private val size = Tones.SIDE * Tones.SIDE
    private fun cover(paint: (Int) -> Int) = IntArray(size) { paint(it) or (0xff shl 24) }
    private val seeds = listOf(0xff0000, 0xff8000, 0xffff00, 0x00ff00, 0x00ffff, 0x0000ff, 0x8000ff, 0xff00ff,
        0x000000, 0xffffff, 0x808080, 0x3a1f10, 0xf4d9c6, 0x14202e).map { it or (0xff shl 24) } + Tones.BRAND

    private fun red(c: Int) = c shr 16 and 255
    private fun green(c: Int) = c shr 8 and 255
    private fun blue(c: Int) = c and 255

    @Test fun shadesHaveTheRequestedTone() {
        for (tone in 5..95 step 10) for (turn in 0 until 12) {
            val angle = turn * Math.PI / 6
            val color = Tones.shade(tone.toDouble(), .2 * Math.cos(angle), .2 * Math.sin(angle))
            assertEquals("tone $tone, turn $turn", tone.toDouble(), Tones.tone(color), .8)
        }
        assertEquals(0xffffffff.toInt(), Tones.shade(100.0, 0.0, 0.0))
        assertEquals(0xff000000.toInt(), Tones.shade(0.0, 0.0, 0.0))
    }

    @Test fun textIsReadableForEveryCoverInBothThemes() {
        for (dark in listOf(true, false)) for (seed in seeds) Tones.scheme(seed, dark).run {
            val name = "${Integer.toHexString(seed)} dark=$dark"
            for ((text, back) in listOf(onPrimary to primary, onTertiary to tertiary,
                onPrimaryContainer to primaryContainer, onPrimaryContainer to well, onPrimaryContainerVariant to primaryContainer,
                primaryContainer to onPrimaryContainer, onSecondaryContainer to secondaryContainer,
                primary to surface, primary to surfaceContainerHigh, primary to well,
                onSurface to surfaceContainerHigh, onSurfaceVariant to surfaceContainerHigh))
                assertTrue("$name: ${Tones.contrast(text, back)}", Tones.contrast(text, back) >= 4.5)
            // Large controls and the seek bar sit directly on the player background.
            assertTrue(name, Tones.contrast(primary, primaryContainer) >= 3)
            assertTrue(name, Tones.contrast(tertiary, primaryContainer) >= 3)
        }
    }

    @Test fun darkThemeIsPureBlackForAmoled() {
        for (seed in seeds) assertEquals(0xff000000.toInt(), Tones.scheme(seed, true).surface)
    }

    @Test fun vividColorBeatsLargerDullArea() {
        val seed = Tones.seed(cover { if (it % 5 == 0) 0x1144dd else 0x5a5048 })
        assertTrue(blue(seed) > red(seed) + 60 && blue(seed) > green(seed) + 40)
    }

    @Test fun blackAndWhiteCoverStaysGray() {
        val seed = Tones.seed(cover { if (it % 2 == 0) 0x101010 else 0xeeeeee })
        assertTrue(Tones.chroma(seed) < .01)
        for (dark in listOf(true, false)) assertTrue(Tones.chroma(Tones.scheme(seed, dark).primary) < .03)
    }

    @Test fun differentCoversGiveDifferentThemes() {
        for (dark in listOf(true, false)) {
            val warm = Tones.scheme(Tones.seed(cover { 0xc23a22 }), dark).primaryContainer
            val cool = Tones.scheme(Tones.seed(cover { 0x1f6fb2 }), dark).primaryContainer
            assertTrue(red(warm) > blue(warm))
            assertTrue(blue(cool) > red(cool))
        }
    }

    @Test fun mixStartsAndEndsOnTheGivenSchemes() {
        val a = Tones.scheme(seeds[0], true)
        val b = Tones.scheme(seeds[5], true)
        assertEquals(a.primary, a.mix(b, 0f).primary)
        assertEquals(b.primaryContainer, a.mix(b, 1f).primaryContainer)
        assertEquals(0xff808080.toInt(), Tones.blend(0xff000000.toInt(), 0xffffffff.toInt(), .5f))
    }
}
