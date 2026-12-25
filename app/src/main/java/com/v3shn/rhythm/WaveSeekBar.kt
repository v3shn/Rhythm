package com.v3shn.rhythm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.widget.SeekBar
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** Both player sizes draw the same track envelope, with no per-frame bitmap allocation. */
private class WavePainter(private val density: Float, private val color: Int, private val small: Boolean) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val samples = FloatArray(TrackWave.BINS)
    private val guide = FloatArray(160) { i ->
        // A regular, low-contrast pattern marks audio we haven't heard yet.
        (.12 + .32 * abs(sin(i * .215)) + .17 * sin(i * .91) + .08 * sin(i * 1.9))
            .toFloat().coerceIn(.08f, .66f)
    }
    var buffered = 0f

    fun read(wave: TrackWave) = wave.copyTo(samples)

    fun draw(canvas: Canvas, width: Int, height: Int, fraction: Float, active: Boolean) {
        val pad = if (small) density else 6 * density
        val span = width - 2 * pad
        if (span <= 0 || height <= 0) return
        val middle = height / 2f
        val count = (span / (density * if (small) 3.5f else 4.4f)).roundToInt().coerceIn(2, guide.size)
        val gap = span / (count - 1)
        val thickness = minOf(gap * .62f, density * if (small) 1.85f else 3.1f)
        val scale = middle * if (small) .86f else .75f
        val cursor = pad + span * fraction
        pen.strokeWidth = thickness
        pen.color = color
        for (i in 0 until count) {
            val x = pad + i * gap
            if (!small && abs(x - cursor) < 4 * density) continue
            val begin = i * samples.size / count
            val end = (i + 1) * samples.size / count
            var level = 0f
            var known = 0
            for (j in begin until end) {
                if (samples[j] > 0) {
                    level += samples[j]
                    known++
                }
            }
            val measured = known > 0
            val amplitude = if (measured) level / known else guide[i]
            pen.alpha = when {
                x <= cursor -> if (measured) 255 else 192
                measured -> 148
                x <= pad + buffered * span -> 114
                else -> 76
            }
            val half = (amplitude * scale).coerceAtLeast(.25f)
            canvas.drawLine(x, middle - half, x, middle + half, pen)
        }
        if (small) return

        // High-contrast playhead remains visible on both warm and cool artwork tints.
        val extent = middle * if (active) .78f else .67f
        pen.color = color
        pen.strokeWidth = density * if (active) 7f else 5f
        canvas.drawLine(cursor, middle - extent, cursor, middle + extent, pen)
        pen.color = Color.rgb(255, 206, 116)
        pen.strokeWidth = density * if (active) 3.5f else 2.25f
        canvas.drawLine(cursor, middle - extent, cursor, middle + extent, pen)
    }
}

/** Retain native SeekBar gestures, D-pad support and accessibility actions on Android 4.1. */
internal class WaveSeekBar(context: Context, color: Int) : SeekBar(context) {
    private val wave = WavePainter(resources.displayMetrics.density, color, false)
    private var tracking = false
    private var cancelled = false
    var preview: (Int?) -> Unit = {}
    var commit: (Int) -> Unit = {}

    init {
        contentDescription = "Seek through song"
        background = null
        thumb = null
        val inset = (resources.displayMetrics.density * 6).roundToInt()
        setPadding(inset, 0, inset, 0)
        setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seek: SeekBar) {
                tracking = true
                preview(progress)
                invalidate()
            }

            override fun onProgressChanged(seek: SeekBar, value: Int, user: Boolean) {
                if (!user) return
                if (tracking) preview(value) else commit(value)
            }

            override fun onStopTrackingTouch(seek: SeekBar) {
                tracking = false
                if (!cancelled) commit(progress)
                preview(null)
                invalidate()
            }
        })
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
        return super.onTouchEvent(event)
    }

    fun sync(player: Player) {
        if (tracking) return
        val length = player.duration
        isEnabled = length > 0 && player.error == null
        if (max != length.coerceAtLeast(1)) {
            max = length.coerceAtLeast(1)
            keyProgressIncrement = minOf(5000, (max / 10).coerceAtLeast(1))
        }
        progress = player.position.coerceIn(0, max)
        wave.buffered = player.buffered.toFloat() / max
        wave.read(player.wave)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        wave.draw(canvas, width, height, progress.toFloat() / max.coerceAtLeast(1), tracking || isFocused)
    }
}

internal class MiniWave(context: Context, color: Int) : View(context) {
    private val wave = WavePainter(resources.displayMetrics.density, color, true)
    private var fraction = 0f

    fun sync(player: Player) {
        val length = player.duration.coerceAtLeast(1)
        fraction = (player.position.toFloat() / length).coerceIn(0f, 1f)
        wave.read(player.wave)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) = wave.draw(canvas, width, height, fraction, false)
}
