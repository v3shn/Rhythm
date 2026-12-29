package com.v3shn.rhythm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.SeekBar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** Draws the measured loudness of the track as bars, with no per-frame allocation. */
private class WavePainter(private val density: Float) {
    var color = 0
    var accent = 0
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
        val pad = 6 * density
        val span = width - 2 * pad
        if (span <= 0 || height <= 0) return
        val middle = height / 2f
        val count = (span / (density * 4.4f)).roundToInt().coerceIn(2, guide.size)
        val gap = span / (count - 1)
        val scale = middle * .75f
        val cursor = pad + span * fraction
        pen.strokeWidth = minOf(gap * .62f, density * 3.1f)
        pen.color = color
        for (i in 0 until count) {
            val x = pad + i * gap
            if (abs(x - cursor) < 4 * density) continue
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

        // A contrasting core inside the playhead stays visible on every cover color.
        val extent = middle * if (active) .78f else .67f
        pen.color = color
        pen.strokeWidth = density * if (active) 7f else 5f
        canvas.drawLine(cursor, middle - extent, cursor, middle + extent, pen)
        pen.color = accent
        pen.strokeWidth = density * if (active) 3.5f else 2.25f
        canvas.drawLine(cursor, middle - extent, cursor, middle + extent, pen)
    }
}

/** The Material 3 Expressive slider: a moving wave for the time played and a line for the rest. */
private class SwellPainter(private val density: Float) {
    var color = 0
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private var lift = 0f

    /** Returns true while the wave moves and needs another frame. */
    fun draw(canvas: Canvas, width: Int, height: Int, fraction: Float, held: Boolean, moving: Boolean): Boolean {
        val pad = 9 * density
        val end = width - pad
        val middle = height / 2f
        val cursor = pad + (end - pad) * fraction
        // The wave calms down to a line when the song pauses or a finger holds the slider.
        val goal = if (moving && !held) 1f else 0f
        lift = if (lift < goal) (lift + .12f).coerceAtMost(1f) else (lift - .16f).coerceAtLeast(goal)
        pen.color = color
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 5 * density
        if (lift == 0f) canvas.drawLine(pad, middle, cursor, middle, pen)
        else {
            val length = 37 * density
            val phase = (SystemClock.uptimeMillis() % 2400) / 2400.0 * 2 * PI
            path.rewind()
            var x = pad
            var first = true
            while (true) {
                val y = middle + (sin((x - pad) / length * 2 * PI - phase) * 3.4 * density * lift).toFloat()
                if (first) path.moveTo(x, y) else path.lineTo(x, y)
                first = false
                if (x >= cursor) break
                x = (x + 3 * density).coerceAtMost(cursor)
            }
            canvas.drawPath(path, pen)
        }
        val rest = cursor + 15 * density
        if (rest < end) {
            pen.alpha = 72
            canvas.drawLine(rest, middle, end, middle, pen)
            pen.alpha = 255
        }
        pen.style = Paint.Style.FILL
        if (rest < end) canvas.drawCircle(end, middle, 1.6f * density, pen)
        canvas.drawCircle(cursor, middle, (if (held) 10f else 8f) * density, pen)
        return moving && !held || lift != goal
    }
}

/** Retain native SeekBar gestures, D-pad support and accessibility actions on Android 4.1. */
internal class WaveSeekBar(context: Context, private val loudness: Boolean) : SeekBar(context) {
    private val wave = WavePainter(resources.displayMetrics.density)
    private val swell = SwellPainter(resources.displayMetrics.density)
    private var moving = false
    private var tracking = false
    private var cancelled = false
    // One pending frame at a time, however often the player updates the position.
    private val frame = Runnable { invalidate() }
    var preview: (Int?) -> Unit = {}
    var commit: (Int) -> Unit = {}

    init {
        contentDescription = "Seek through song"
        background = null
        thumb = null
        val inset = (resources.displayMetrics.density * if (loudness) 6 else 9).roundToInt()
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

    fun colors(bars: Int, playhead: Int) {
        wave.color = bars
        wave.accent = playhead
        swell.color = bars
        invalidate()
    }

    fun sync(player: Player) {
        moving = player.playing && !player.buffering
        if (tracking) return
        val length = player.duration
        isEnabled = length > 0 && player.error == null
        if (max != length.coerceAtLeast(1)) {
            max = length.coerceAtLeast(1)
            keyProgressIncrement = minOf(5000, (max / 10).coerceAtLeast(1))
        }
        progress = player.position.coerceIn(0, max)
        if (loudness) {
            wave.buffered = player.buffered.toFloat() / max
            wave.read(player.wave)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val fraction = progress.toFloat() / max.coerceAtLeast(1)
        val held = tracking || isFocused
        if (loudness) wave.draw(canvas, width, height, fraction, held)
        else if (swell.draw(canvas, width, height, fraction, held, moving)) {
            // About 25 frames a second is smooth at this speed and light on an old processor.
            removeCallbacks(frame)
            postDelayed(frame, 40)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }
}
