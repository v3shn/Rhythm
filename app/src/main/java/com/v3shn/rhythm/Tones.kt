package com.v3shn.rhythm

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** The Material 3 color roles Rhythm uses. */
class Scheme(private val colors: IntArray) {
    val primary get() = colors[0]
    val onPrimary get() = colors[1]
    val primaryContainer get() = colors[2]
    val onPrimaryContainer get() = colors[3]
    val onPrimaryContainerVariant get() = colors[4]
    /** For buttons that sit on a primary container. */
    val well get() = colors[5]
    val secondaryContainer get() = colors[6]
    val onSecondaryContainer get() = colors[7]
    val tertiary get() = colors[8]
    val onTertiary get() = colors[9]
    val surface get() = colors[10]
    val surfaceContainer get() = colors[11]
    val surfaceContainerHigh get() = colors[12]
    val onSurface get() = colors[13]
    val onSurfaceVariant get() = colors[14]
    val outline get() = colors[15]

    fun mix(to: Scheme, amount: Float) =
        Scheme(IntArray(colors.size) { Tones.blend(colors[it], to.colors[it], amount) })
}

/**
 * Colors taken from album art. Hue and chroma are handled in OKLab, and tone is CIE L*, as in
 * Material 3. Contrast depends on tone alone, so text stays readable for every cover.
 * There are no Android calls here, so plain unit tests can check it.
 */
object Tones {
    /** Rhythm's own green, used until the first song plays. */
    const val BRAND = 0xff2f8f68.toInt()
    /** Covers are sampled at this many pixels per side. */
    const val SIDE = 24
    private const val HUES = 24

    private val linear = DoubleArray(256) {
        val v = it / 255.0
        if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
    }

    private fun light(rgb: Int) =
        .2126729 * linear[rgb shr 16 and 255] + .7151522 * linear[rgb shr 8 and 255] + .0721750 * linear[rgb and 255]

    /** CIE L*, from 0 for black to 100 for white. */
    fun tone(rgb: Int): Double {
        val y = light(rgb)
        return if (y > .008856) 116 * Math.cbrt(y) - 16 else 903.3 * y
    }

    fun contrast(one: Int, two: Int): Double {
        val a = light(one) + .05
        val b = light(two) + .05
        return maxOf(a, b) / minOf(a, b)
    }

    /** Write the OKLab a and b of a color to [out]. */
    private fun tint(rgb: Int, out: DoubleArray) {
        val r = linear[rgb shr 16 and 255]
        val g = linear[rgb shr 8 and 255]
        val b = linear[rgb and 255]
        val l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b)
        val m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b)
        val s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b)
        out[0] = 1.9779984951 * l - 2.4285922050 * m + .4505937099 * s
        out[1] = .0259040371 * l + .7827717662 * m - .8086757660 * s
    }

    fun chroma(rgb: Int): Double = DoubleArray(2).let { tint(rgb, it); hypot(it[0], it[1]) }

    /** Find the lightness that gives luminance [y] for this tint. True if the screen can show it. */
    private fun solve(y: Double, a: Double, b: Double, rgb: DoubleArray): Boolean {
        var low = 0.0
        var high = 1.2
        repeat(18) {
            val mid = (low + high) / 2
            val l = (mid + .3963377774 * a + .2158037573 * b).pow(3)
            val m = (mid - .1055613458 * a - .0638541728 * b).pow(3)
            val s = (mid - .0894841775 * a - 1.2914855480 * b).pow(3)
            rgb[0] = 4.0767416621 * l - 3.3077115913 * m + .2309699292 * s
            rgb[1] = -1.2684380046 * l + 2.6097574011 * m - .3413193965 * s
            rgb[2] = -.0041960863 * l - .7034186147 * m + 1.7076147010 * s
            if (.2126729 * rgb[0] + .7151522 * rgb[1] + .0721750 * rgb[2] < y) low = mid else high = mid
        }
        return rgb.all { it in -.001..1.001 }
    }

    /** The color with this exact tone and hue. Chroma is reduced only if the screen cannot show it. */
    fun shade(tone: Double, a: Double, b: Double): Int {
        val y = if (tone > 8) ((tone + 16) / 116).pow(3) else tone / 903.3
        val rgb = DoubleArray(3)
        if (!solve(y, a, b, rgb)) {
            var low = 0.0
            var high = 1.0
            repeat(9) {
                val mid = (low + high) / 2
                if (solve(y, a * mid, b * mid, rgb)) low = mid else high = mid
            }
            solve(y, a * low, b * low, rgb)
        }
        var packed = 0xff
        for (v in rgb) {
            val c = v.coerceIn(0.0, 1.0)
            val encoded = if (c <= .0031308) 12.92 * c else 1.055 * c.pow(1 / 2.4) - .055
            packed = packed shl 8 or (encoded * 255).roundToInt()
        }
        return packed
    }

    fun blend(from: Int, to: Int, amount: Float): Int {
        var packed = 0
        for (shift in intArrayOf(24, 16, 8, 0)) {
            val a = from ushr shift and 255
            val b = to ushr shift and 255
            packed = packed or ((a + (b - a) * amount).roundToInt() shl shift)
        }
        return packed
    }

    /** The most striking color of a cover. Black and white covers give a gray. */
    fun seed(pixels: IntArray): Int {
        val weight = DoubleArray(HUES)
        val sumA = DoubleArray(HUES)
        val sumB = DoubleArray(HUES)
        val tint = DoubleArray(2)
        var allA = 0.0
        var allB = 0.0
        var colored = 0
        for (p in pixels) {
            tint(p, tint)
            allA += tint[0]
            allB += tint[1]
            val c = hypot(tint[0], tint[1])
            if (c < .035) continue
            colored++
            val hue = ((atan2(tint[1], tint[0]) / (2 * PI) + 1) * HUES).toInt() % HUES
            // Large areas count, and vivid ones count more. Near-black and near-white count little.
            val w = c * c * if (tone(p) in 14.0..94.0) 1.0 else .2
            weight[hue] += w
            sumA[hue] += tint[0] * w
            sumB[hue] += tint[1] * w
        }
        if (colored < pixels.size * .04) return shade(50.0, allA / pixels.size, allB / pixels.size)
        // Neighbors share a color that falls on the edge between two groups.
        val best = (0 until HUES).maxByOrNull {
            weight[it] + .6 * (weight[(it + 1) % HUES] + weight[(it + HUES - 1) % HUES])
        }!!
        var a = 0.0
        var b = 0.0
        var total = 0.0
        for (i in intArrayOf(best, (best + 1) % HUES, (best + HUES - 1) % HUES)) {
            a += sumA[i]; b += sumB[i]; total += weight[i]
        }
        return shade(50.0, a / total, b / total)
    }

    fun scheme(seed: Int, dark: Boolean): Scheme {
        val tint = DoubleArray(2)
        tint(seed, tint)
        val chroma = hypot(tint[0], tint[1])
        val hue = atan2(tint[1], tint[0])
        // A gray cover keeps a quiet, nearly gray interface.
        val strength = (chroma / .05).coerceAtMost(1.0)
        fun role(tone: Int, amount: Double, turn: Double = 0.0): Int {
            val c = amount * strength
            return shade(tone.toDouble(), c * cos(hue + turn), c * sin(hue + turn))
        }
        val third = PI / 3
        return Scheme(if (dark) intArrayOf(
            role(80, chroma.coerceIn(.09, .125)), role(18, .05),
            role(28, .08), role(90, .09), role(75, .075), role(20, .055),
            role(28, .03), role(91, .025),
            role(81, .06, third), role(14, .04, third),
            // Pure black switches AMOLED pixels off.
            role(0, 0.0), role(8, .01), role(13, .012),
            role(92, .008), role(72, .012), role(34, .012)
        ) else intArrayOf(
            role(40, chroma.coerceIn(.09, .17)), role(100, 0.0),
            role(87, .08), role(16, .06), role(33, .06), role(95, .035),
            role(90, .045), role(20, .045),
            role(40, .1, third), role(100, 0.0),
            role(98, .008), role(94, .016), role(90, .024),
            role(10, .015), role(32, .022), role(75, .02)
        ))
    }
}
