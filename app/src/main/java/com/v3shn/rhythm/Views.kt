package com.v3shn.rhythm

import android.app.Activity
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.InputStream

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

open class Views : Activity() {
    val app get() = application as Rhythm
    val cream = Color.rgb(255, 249, 239)
    val ink = Color.rgb(42, 34, 29)
    val muted = Color.rgb(111, 100, 90)
    val honey = Color.rgb(255, 206, 116)
    val sand = Color.rgb(245, 237, 224)
    val mint = Color.rgb(185, 232, 201)
    val forest = Color.rgb(27, 69, 56)
    fun dp(i: Int) = (i * resources.displayMetrics.density + .5f).toInt()
    fun View.pad(x: Int, y: Int = x) = setPadding(dp(x), dp(y), dp(x), dp(y))
    fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun LinearLayout.add(child: View, w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, margin: Int = 0) {
        val params = LinearLayout.LayoutParams(w, h, weight)
        params.setMargins(dp(margin), 0, dp(margin), 0)
        addView(child, params)
    }
    fun LinearLayout.gap(px: Int) = add(View(context), dp(px), dp(px))
    fun round(color: Int, r: Int = 24) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }
    fun View.touch(color: Int = Color.TRANSPARENT, radius: Int = 24, action: () -> Unit) {
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), round(0x38000000, radius))
            addState(intArrayOf(), round(color, radius))
        }
        isFocusable = true
        setOnClickListener { action() }
    }

    fun label(value: CharSequence, size: Int, bold: Boolean = false, color: Int = ink) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.SANS_SERIF
    }
    fun paragraph(value: String, size: Int = 15, color: Int = muted) = label(value, size, false, color).apply {
        setSingleLine(false)
        setLineSpacing(dp(2).toFloat(), 1f)
    }

    fun icon(id: Int, desc: String, tint: Int = ink, inset: Int = 11) = ImageView(this).apply {
        setImageResource(id)
        contentDescription = desc
        scaleType = ImageView.ScaleType.FIT_CENTER
        setColorFilter(tint)
        pad(inset)
    }

    fun button(id: Int, desc: String, bg: Int = sand, fg: Int = ink, inset: Int = 11, action: () -> Unit) =
        icon(id, desc, fg, inset).apply { touch(bg, 40, action) }

    fun chip(text: String, active: Boolean = false, action: () -> Unit) =
        label(text, 14, true, if (active) cream else ink).apply {
            gravity = Gravity.CENTER
            pad(16, 10)
            touch(if (active) forest else sand, 25, action)
        }

    fun View.square(size: Int) { layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)) }

    inner class Art(private val radius: Int) : View(this@Views) {
        private var key = ""
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var image: Bitmap? = null
        private val note = resources.getDrawable(R.drawable.ic_music_note)
        private val colors = intArrayOf(0xffb46243.toInt(), 0xff527664.toInt(), 0xff8472b3.toInt(), 0xff3c6f90.toInt())
        private val rect = RectF()
        private val transform = Matrix()
        private var shader: BitmapShader? = null
        fun load(t: Track, color: ((Int) -> Unit)? = null) {
            key = t.key
            shader = null
            contentDescription = t.title
            image = app.bitmaps.get(key)
            invalidate()
            image?.let { color?.invoke(tint(it)); return }
            if (t.art.isEmpty()) return
            val requested = key
            app.images.execute {
                if (key != requested || isFinishing) return@execute
                val bitmap = app.bitmaps.get(requested) ?: runCatching {
                    if (t.source == Source.DEVICE) {
                        val uri = Uri.parse("content://media/external/audio/albumart/${t.art}")
                        contentResolver.openInputStream(uri)?.use { readImage(it) }
                    } else {
                        app.http.newCall(app.catalog.request(t, true)).execute().use {
                            if (it.isSuccessful) it.body()?.byteStream()?.use { input -> readImage(input) } else null
                        }
                    }
                }.getOrNull() ?: return@execute
                app.bitmaps.put(requested, bitmap)
                runOnUiThread {
                    if (key == requested && !isFinishing) {
                        image = bitmap
                        invalidate()
                        color?.invoke(tint(bitmap))
                    }
                }
            }
        }

        private fun tint(b: Bitmap): Int {
            var red = 0; var green = 0; var blue = 0
            for (x in 0..7) for (y in 0..7) {
                val c = b.getPixel(x * b.width / 8, y * b.height / 8)
                red += Color.red(c); green += Color.green(c); blue += Color.blue(c)
            }
            return Color.rgb(158 + red / 170, 158 + green / 170, 158 + blue / 170)
        }

        override fun onDraw(canvas: Canvas) {
            val size = minOf(height, width).toFloat()
            val x = (width - size) / 2
            val y = (height - size) / 2
            rect.set(x, y, x + size, y + size)
            val r = dp(radius).toFloat()
            val b = image
            if (b == null) {
                paint.shader = null
                paint.color = colors[key.hashCode() and 3]
                canvas.drawRoundRect(rect, r, r, paint)
                val dx = (size * .27f).toInt()
                note.setBounds(x.toInt() + dx, y.toInt() + dx, (x + size).toInt() - dx, (y + size).toInt() - dx)
                note.draw(canvas)
            } else {
                val scale = size / minOf(b.width, b.height)
                val cover = shader ?: BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { shader = it }
                cover.setLocalMatrix(transform.apply {
                    setScale(scale, scale)
                    postTranslate(x + (size - b.width * scale) / 2, y + (size - b.height * scale) / 2)
                })
                paint.shader = cover
                canvas.drawRoundRect(rect, r, r, paint)
            }
        }
    }

    private fun readImage(input: InputStream): Bitmap? {
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            if (out.size() + count > 2 shl 20) return null
            out.write(chunk, 0, count)
        }
        val data = out.toByteArray()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 512) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        options.inPreferredConfig = Bitmap.Config.RGB_565
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }

    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    fun barColor(bg: Int) {
        if (Build.VERSION.SDK_INT >= 21) {
            window.statusBarColor = if (Build.VERSION.SDK_INT >= 23) bg else forest
            window.navigationBarColor = forest
        }
        if (Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    }
}
