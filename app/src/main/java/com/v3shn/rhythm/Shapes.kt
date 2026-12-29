package com.v3shn.rhythm

import android.R.attr.state_focused
import android.R.attr.state_pressed
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A filled Material shape. Its two ends, top and bottom or left and right, can have different corners.
 * Corners spring to a new size when it changes or when pressed. It draws again only while something
 * moves, and allocates nothing while drawing.
 */
class Shape(private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var start = 0f
    private var end = 0f
    private var sideways = false
    private var pressed = false
    private var layer = 0f
    private var time = 0L
    /** Text fields show a cursor, so they do not also change color while in use. */
    var passive = false
    private val first = Spring()
    private val second = Spring()
    var color = 0
        set(value) {
            if (field != value) { field = value; invalidateSelf() }
        }
    /** Shown faintly over the shape while pressed: light on dark themes, dark on light ones. */
    var press = 0

    private class Spring {
        private var at = -1f
        private var speed = 0f
        /** Move toward [goal] and return true when settled. The first call goes straight there. */
        fun step(goal: Float, seconds: Float): Boolean {
            if (at < 0) at = goal
            speed += ((goal - at) * 700 - speed * 32) * seconds
            at += speed * seconds
            if (abs(goal - at) < .4f && abs(speed) < 12) { at = goal; speed = 0f }
            return at == goal
        }
        fun value(limit: Float) = at.coerceIn(0f, limit)
        fun reset() { at = -1f; speed = 0f }
    }

    /** Take the current size at once, for a list row that now shows something else. */
    fun settle() {
        first.reset()
        second.reset()
    }

    fun corners(start: Int, end: Int, sideways: Boolean) {
        val a = start * density
        val b = end * density
        if (this.start == a && this.end == b && this.sideways == sideways) return
        this.start = a
        this.end = b
        this.sideways = sideways
        invalidateSelf()
    }

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val down = !passive && (state_pressed in state || state_focused in state)
        if (down == pressed) return false
        pressed = down
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        rect.set(bounds)
        if (rect.isEmpty) return
        val now = SystemClock.uptimeMillis()
        val seconds = (now - time).coerceIn(1, 20) / 1000f
        time = now
        val limit = minOf(rect.width(), rect.height()) / 2
        // Material shapes tighten under a finger. Corners that are already small stay as they are.
        fun goal(size: Float) = size.coerceAtMost(limit).let { if (pressed && it > 12 * density) it * .62f else it }
        var still = first.step(goal(start), seconds)
        still = second.step(goal(end), seconds) && still
        val full = if (pressed) 1f else 0f
        if (layer != full) {
            layer = if (pressed) (layer + seconds * 9).coerceAtMost(1f) else (layer - seconds * 6).coerceAtLeast(0f)
            still = false
        }
        paint.color = color
        fill(canvas, limit)
        if (layer > 0) {
            paint.color = (press and 0xffffff) or ((layer * 0x24).toInt() shl 24)
            fill(canvas, limit)
        }
        if (!still) invalidateSelf()
    }

    private fun fill(canvas: Canvas, limit: Float) {
        if (paint.alpha == 0) return
        val a = first.value(limit)
        val b = second.value(limit)
        if (a == b) { canvas.drawRoundRect(rect, a, a, paint); return }
        // Two clipped round rectangles stay on the fast path of old GPUs, unlike a Path.
        val x = if (sideways) rect.centerX().toInt().toFloat() else rect.right
        val y = if (sideways) rect.bottom else rect.centerY().toInt().toFloat()
        canvas.save()
        canvas.clipRect(rect.left, rect.top, x, y)
        canvas.drawRoundRect(rect, a, a, paint)
        canvas.restore()
        canvas.save()
        canvas.clipRect(if (sideways) x else rect.left, if (sideways) rect.top else y, rect.right, rect.bottom)
        canvas.drawRoundRect(rect, b, b, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The Material 3 Expressive loading indicator: a turning shape that changes its number of petals. */
class Loader(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val frame = Runnable { invalidate() }
    var color = 0
        set(value) { field = value; invalidate() }
    var container = 0
        set(value) { field = value; invalidate() }

    init { contentDescription = "Loading" }

    override fun onDraw(canvas: Canvas) {
        val radius = minOf(width, height) / 2f
        paint.color = container
        canvas.drawCircle(width / 2f, height / 2f, radius, paint)
        val now = SystemClock.uptimeMillis() % (STEP * PETALS.size)
        val step = (now / STEP).toInt()
        val part = (now % STEP).toFloat() / STEP
        val change = ((part - .45f) / .55f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val from = PETALS[step]
        val to = PETALS[(step + 1) % PETALS.size]
        val turn = 2 * PI * now / (STEP * PETALS.size)
        path.rewind()
        for (i in 0 until POINTS) {
            val angle = 2 * PI * i / POINTS
            val wave = cos(from * angle) / (from + 2) * (1 - change) + cos(to * angle) / (to + 2) * change
            val r = radius * .56 * (1 + .75 * wave)
            val x = (width / 2 + r * cos(angle + turn)).toFloat()
            val y = (height / 2 + r * sin(angle + turn)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        paint.color = color
        canvas.drawPath(path, paint)
        // About 30 frames a second leaves an old processor free to load the music.
        removeCallbacks(frame)
        postDelayed(frame, 33)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val STEP = 700L
        const val POINTS = 90
        val PETALS = intArrayOf(8, 4, 6, 3, 5)
    }
}
