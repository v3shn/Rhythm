package com.v3shn.rhythm

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.InputStream

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Names a color of the current scheme, so a view can follow the music. */
typealias Role = Scheme.() -> Int

open class Views : Activity() {
    val app get() = application as Rhythm
    lateinit var scheme: Scheme
        private set
    private var dark = true
    private var worn = 0
    private var fade: ValueAnimator? = null
    private val sheets = ArrayList<Sheet>()
    private var edge: Role = { surface }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        dark = app.prefs.getString("theme", "dark") != "light"
        worn = app.prefs.getInt("seed", Tones.BRAND)
        scheme = Tones.scheme(worn, dark)
        if (Build.VERSION.SDK_INT >= 23) {
            window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        }
    }

    override fun onDestroy() {
        fade?.cancel()
        sheets.toList().forEach { it.dismiss() }
        super.onDestroy()
    }

    /** Move the whole interface to the colors of a new cover. */
    fun wear(seed: Int) {
        if (seed == worn) return
        worn = seed
        app.prefs.edit().putInt("seed", seed).apply()
        val from = scheme
        val to = Tones.scheme(seed, dark)
        fade?.cancel()
        fade = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450
            addUpdateListener {
                scheme = from.mix(to, it.animatedFraction)
                recolor(window.decorView)
                sheets.forEach { sheet -> recolor(sheet.window!!.decorView) }
                edges()
            }
            start()
        }
    }

    /** Set how a view uses the scheme. A later call for the same slot replaces the earlier one. */
    fun <T : View> T.dye(slot: String, paint: Scheme.() -> Unit): T {
        dyes()?.set(slot, paint) ?: setTag(R.id.dyes, hashMapOf(slot to paint))
        scheme.paint()
        return this
    }
    @Suppress("UNCHECKED_CAST")
    private fun View.dyes() = getTag(R.id.dyes) as? HashMap<String, Scheme.() -> Unit>

    fun recolor(view: View) {
        view.dyes()?.values?.forEach { scheme.it() }
        if (view is ViewGroup) for (i in 0 until view.childCount) recolor(view.getChildAt(i))
    }

    /** Color the system bars like the screen edges. */
    fun edges(color: Role = edge) {
        edge = color
        if (Build.VERSION.SDK_INT < 21) return
        // Before dark bar icons existed, bars on a light theme need a darker color.
        window.statusBarColor = if (dark || Build.VERSION.SDK_INT >= 23) scheme.color() else scheme.primary
        window.navigationBarColor = if (dark || Build.VERSION.SDK_INT >= 26) scheme.color() else scheme.primary
    }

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

    /** Give a view a colored shape, or change the one it has. [sideways] rounds left and right ends separately. */
    fun <T : View> T.fill(color: Role, start: Int = 24, end: Int = start, sideways: Boolean = false): T {
        val shape = background as? Shape ?: Shape(resources.displayMetrics.density).also { background = it }
        shape.corners(start, end, sideways)
        return dye("fill") { shape.color = color(); shape.press = onSurface }
    }
    fun View.touch(color: Role = { 0 }, radius: Int = 24, action: () -> Unit) {
        fill(color, radius)
        isFocusable = true
        setOnClickListener { action() }
    }

    fun label(value: CharSequence, size: Int, heavy: Boolean = false, color: Role = { onSurface }) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        typeface = if (heavy) app.black else app.bold
        includeFontPadding = false
        ink(color)
    }
    fun TextView.ink(color: Role) = dye("ink") { setTextColor(color()) }
    /** Slide a long title past, with soft edges. Short text stays still. */
    fun TextView.roll() = apply {
        ellipsize = TextUtils.TruncateAt.MARQUEE
        marqueeRepeatLimit = -1
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(18))
        isSelected = true
    }
    fun paragraph(value: String, size: Int = 15, color: Role = { onSurfaceVariant }) = label(value, size, false, color).apply {
        setSingleLine(false)
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    fun icon(id: Int, desc: String, tint: Role = { onSurface }, inset: Int = 11) = ImageView(this).apply {
        setImageResource(id)
        contentDescription = desc
        scaleType = ImageView.ScaleType.FIT_CENTER
        pad(inset)
        ink(tint)
    }
    fun ImageView.ink(color: Role) = dye("ink") { setColorFilter(color()) }

    fun button(id: Int, desc: String, bg: Role = { well }, fg: Role = { onPrimaryContainer }, inset: Int = 11,
               action: () -> Unit) = icon(id, desc, fg, inset).apply { touch(bg, 40, action) }

    /** Two buttons that read as one split pill. */
    fun pair(first: ImageView, second: ImageView, width: Int, height: Int): LinearLayout {
        first.fill({ well }, 40, 9, true)
        second.fill({ well }, 9, 40, true)
        return row().apply {
            add(first, dp(width), dp(height))
            gap(4)
            add(second, dp(width), dp(height))
        }
    }

    /** One choice from a row. The chosen one is filled and has a check mark. */
    fun chip(text: String, active: Boolean, action: () -> Unit) = row().apply {
        gravity = Gravity.CENTER
        setPadding(dp(if (active) 11 else 18), 0, dp(18), 0)
        if (active) {
            add(icon(R.drawable.ic_check, "Selected", { onPrimary }, 0), dp(19), dp(19))
            gap(8)
        }
        add(label(text, 15, true, if (active) ({ onPrimary }) else ({ onSecondaryContainer })), WRAP, dp(38))
        touch(if (active) ({ primary }) else ({ secondaryContainer }), 40, action)
    }

    /** A text button. The main action on a screen is [strong]. */
    fun pill(text: String, image: Int = 0, strong: Boolean = true, action: () -> Unit) = row().apply {
        gravity = Gravity.CENTER
        pad(20, 0)
        val ink: Role = if (strong) ({ onPrimary }) else ({ onSecondaryContainer })
        if (image != 0) {
            add(icon(image, "", ink, 0), dp(19), dp(19))
            gap(7)
        }
        add(label(text, 15, true, ink), WRAP, dp(42))
        touch(if (strong) ({ primary }) else ({ secondaryContainer }), 40, action)
    }

    /** Holo's blue edge glow does not belong to this design. */
    fun <T : View> T.plain(): T {
        if (Build.VERSION.SDK_INT < 21) overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        return this
    }
    fun scroll(view: View) = ScrollView(this).plain().apply { addView(view) }

    /** A Material 3 dialog that looks the same on every Android version. */
    inner class Sheet(title: String) : Dialog(this@Views, R.style.Sheet) {
        private val box = col().fill({ surfaceContainerHigh }, 30)
        private val actions = row()

        init {
            box.setPadding(0, dp(22), 0, dp(12))
            box.add(label(title, 22, true), margin = 24)
            box.gap(12)
            actions.gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
        }

        fun body(view: View, margin: Int = 24) = apply { box.add(view, MATCH, WRAP, 1f, margin) }

        fun items(names: List<String>, selected: Int = -1, pick: (Int) -> Unit) = body(ListView(this@Views).plain().apply {
            divider = null
            cacheColorHint = Color.TRANSPARENT
            adapter = object : BaseAdapter() {
                override fun getCount() = names.size
                override fun getItem(position: Int) = names[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
                    val line = convert as? TextView ?: label("", 16).apply { pad(15, 14) }
                    val on = position == selected
                    line.text = names[position]
                    line.typeface = if (on) app.black else app.bold
                    line.ink(if (on) ({ onPrimaryContainer }) else ({ onSurface }))
                    line.touch(if (on) ({ primaryContainer }) else ({ 0 }), 24) { dismiss(); pick(position) }
                    return line
                }
            }
            if (selected > 0) setSelection(selected)
        }, 9)

        /** Add a button. With [keep] the dialog stays open, for work that can fail. */
        fun action(text: String, keep: Boolean = false, run: () -> Unit = {}): TextView {
            val button = label(text, 15, true, { primary }).apply {
                gravity = Gravity.CENTER
                pad(13, 12)
                touch(radius = 24) { if (!keep) dismiss(); run() }
            }
            actions.add(button, WRAP)
            return button
        }

        fun open() = apply {
            if (actions.childCount > 0) { box.gap(8); box.add(actions, margin = 12) } else box.gap(8)
            setContentView(box)
            val screen = resources.displayMetrics.widthPixels
            window!!.setFormat(PixelFormat.TRANSLUCENT)
            window!!.setLayout(minOf(screen - dp(40), dp(480)), WRAP)
            setOnDismissListener { sheets.remove(this) }
            sheets.add(this)
            show()
        }
    }

    inner class Art(radius: Int) : View(this@Views) {
        /** Corner size. Anything past half the width gives a circle. */
        var radius = radius
            set(value) { if (field != value) { field = value; invalidate() } }
        private var key = ""
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var image: Bitmap? = null
        private val note = resources.getDrawable(R.drawable.ic_music_note)
        private val colors = intArrayOf(0xffb46243.toInt(), 0xff527664.toInt(), 0xff8472b3.toInt(), 0xff3c6f90.toInt())
        private val rect = RectF()
        private val transform = Matrix()
        private var shader: BitmapShader? = null

        /** Show a track's cover. [mood] receives its main color, which is worked out off the main thread. */
        fun load(t: Track, mood: ((Int) -> Unit)? = null) {
            key = t.key
            shader = null
            contentDescription = t.title
            image = app.bitmaps.get(key)
            invalidate()
            val known = if (mood == null) null else app.seeds.get(key)
            if (known != null) mood!!(known)
            val wanted = mood != null && known == null
            if (!wanted && (image != null || t.art.isEmpty())) return
            val requested = key
            app.images.execute {
                if (key != requested || isFinishing) return@execute
                val bitmap = app.bitmaps.get(requested) ?: if (t.art.isEmpty()) null else fetch(t)
                if (bitmap != null) app.bitmaps.put(requested, bitmap)
                val seed = if (!wanted) null else if (bitmap != null) main(bitmap) else blank(requested)
                // A cover that failed to load may work next time, so its stand-in is not kept.
                if (seed != null && (bitmap != null || t.art.isEmpty())) app.seeds.put(requested, seed)
                runOnUiThread {
                    if (key == requested && !isFinishing) {
                        if (bitmap != null) { image = bitmap; invalidate() }
                        if (seed != null) mood!!(seed)
                    }
                }
            }
        }

        private fun fetch(t: Track): Bitmap? = runCatching {
            if (t.source == Source.DEVICE) {
                val uri = Uri.parse("content://media/external/audio/albumart/${t.art}")
                contentResolver.openInputStream(uri)?.use { readImage(it) }
            } else {
                app.http.newCall(app.catalog.request(t, true)).execute().use {
                    if (it.isSuccessful) it.body()?.byteStream()?.use { input -> readImage(input) } else null
                }
            }
        }.getOrNull()

        private fun main(cover: Bitmap): Int {
            val small = Bitmap.createScaledBitmap(cover, Tones.SIDE, Tones.SIDE, true)
            val pixels = IntArray(Tones.SIDE * Tones.SIDE)
            small.getPixels(pixels, 0, Tones.SIDE, 0, 0, Tones.SIDE, Tones.SIDE)
            return Tones.seed(pixels)
        }

        private fun blank(key: String) = colors[key.hashCode() and 3]

        override fun onDraw(canvas: Canvas) {
            val size = minOf(height, width).toFloat()
            val x = (width - size) / 2
            val y = (height - size) / 2
            rect.set(x, y, x + size, y + size)
            val r = dp(radius).toFloat().coerceAtMost(size / 2)
            val b = image
            if (b == null) {
                paint.shader = null
                paint.color = blank(key)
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
}
