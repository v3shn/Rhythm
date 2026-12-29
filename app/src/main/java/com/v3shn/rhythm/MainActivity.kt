package com.v3shn.rhythm

import android.content.*
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.io.File
import java.io.IOException

@Suppress("DEPRECATION")
class MainActivity : Views() {
    private lateinit var root: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var mini: LinearLayout
    private lateinit var tabs: LinearLayout
    private var player: Player? = null
    private var page = 0
    private var full = false
    private var shownKey = ""
    private var repaint: (() -> Unit)? = null
    private var tick: (() -> Unit)? = null
    /** Keeps an open volume sheet right when something else changes the volume. */
    private var dial: (() -> Unit)? = null
    /** The song list on screen, which marks the song that is playing. */
    private var songRows: BaseAdapter? = null
    /** The part of the page that scrolls behind the player and the tabs. */
    private var scroller: ViewGroup? = null
    private var search = ""
    private var provider = Source.YOUTUBE
    private var results = emptyList<Track>()
    private var picks = emptyList<Track>()
    private var library = "Liked songs"
    private var resultKey = ""
    private var requestId = 0
    private var pickQuery = "Hindi hits"
    private var bound = false
    private var checking = false
    /** The user asked for the running update check, so its result needs an answer. */
    private var asked = false
    private var tried = 0L
    /** Work on other threads can end after the screen is gone, for example after a rotation. */
    private var gone = false
    private var offered: Sheet? = null
    private val handler = Handler(Looper.getMainLooper())
    private val pulse = object : Runnable {
        override fun run() {
            tick?.invoke()
            dial?.invoke()
            handler.postDelayed(this, if (full && player?.playing == true) 240 else 600)
        }
    }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            player = (binder as Player.Local).service.also { it.listener = ::changed }
            if (intent.action == "now" && player?.current != null) full = true
            changed()
        }
        override fun onServiceDisconnected(name: ComponentName) { player = null; changed() }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        page = state?.getInt("tab") ?: 0
        full = state?.getBoolean("full") ?: false
        search = state?.getString("term") ?: ""
        provider = Source.valueOf(state?.getString("source") ?: "YOUTUBE")
        library = state?.getString("library") ?: "Liked songs"
        pickQuery = app.prefs.getString("mix", "Hindi hits")!!
        volumeControlStream = AudioManager.STREAM_MUSIC
        root = col()
        setContentView(root)
        bound = bindService(Intent(this, Player::class.java), connection, BIND_AUTO_CREATE)
        showPage(page)
        full = state?.getBoolean("full") ?: false
        // Find the helper early, so the first song does not wait for the search.
        if (state == null) app.tasks.execute {
            runCatching { if (app.catalog.helper.isEmpty()) app.catalog.findHelper() }
        }
        if (state == null) {
            File(filesDir, Updater.FILE).delete()
            // Test builds can take updates from a computer instead of GitHub.
            val test = intent.getStringExtra("updates")
            if (test != null && applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) app.updater = Updater(app.http, test)
            if (app.prefs.getBoolean("crashed", false)) {
                app.prefs.edit().remove("crashed").apply()
                report("Rhythm had a problem")
            }
        }
        checkUpdate(12)
    }

    override fun onSaveInstanceState(b: Bundle) {
        super.onSaveInstanceState(b)
        b.putInt("tab", page)
        b.putBoolean("full", full)
        b.putString("term", search)
        b.putString("source", provider.name)
        b.putString("library", library)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.action == "now" && player?.current != null) nowPlaying()
    }

    override fun onResume() { super.onResume(); handler.post(pulse) }
    override fun onPause() { handler.removeCallbacks(pulse); super.onPause() }
    override fun onDestroy() {
        gone = true
        // A rotation closes the sheet, so let the new screen offer the update again.
        if (offered?.isShowing == true && !isFinishing) app.prefs.edit().remove("checked").apply()
        requestId++
        player?.listener = null
        if (bound) unbindService(connection)
        super.onDestroy()
    }
    override fun onBackPressed() {
        when {
            full -> showPage(page)
            page != 0 -> showPage(0)
            else -> super.onBackPressed()
        }
    }

    private fun showPage(next: Int) {
        page = next
        full = false
        tick = null
        repaint = null
        songRows = null
        scroller = null
        shownKey = ""
        requestId++
        root.removeAllViews()
        root.dye("fill") { root.setBackgroundColor(surface) }
        edges { surface }
        content = FrameLayout(this)
        mini = row()
        tabs = row().apply { pad(6, 0) }
        // The page runs on behind the player and the tabs, which float above it as one group.
        val dock = col()
        dock.add(mini)
        dock.gap(5)
        dock.add(tabs, MATCH, dp(66))
        val stage = FrameLayout(this)
        // End the page behind the middle of the tabs, so nothing shows below them.
        stage.addView(content, FrameLayout.LayoutParams(MATCH, MATCH).apply { bottomMargin = dp(40) })
        stage.addView(dock, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { setMargins(dp(9), 0, dp(9), dp(7)) })
        root.add(stage, MATCH, 0, 1f)
        val labels = listOf("Home", "Search", "Library", "About")
        val icons = listOf(R.drawable.ic_home, R.drawable.ic_search, R.drawable.ic_library_music, R.drawable.ic_person)
        labels.forEachIndexed { i, name ->
            val active = i == page
            val tab = col().apply {
                gravity = Gravity.CENTER
                val mark = icon(icons[i], name, if (active) ({ primary }) else ({ onSurfaceVariant }), 4)
                if (active) mark.fill({ well }, 20)
                add(mark, dp(56), dp(31))
                gap(4)
                add(label(name, 13, true, if (active) ({ onSurface }) else ({ onSurfaceVariant })), WRAP)
                touch { showPage(i) }
            }
            tabs.add(tab, 0, MATCH, 1f)
        }
        changed()
        when (page) {
            0 -> home()
            1 -> findMusic()
            2 -> collection()
            else -> about()
        }
    }

    /** Let a page scroll clear of whatever floats above its end. */
    private fun <T : ViewGroup> behind(view: T): T {
        scroller = view
        view.clipToPadding = false
        view.setPadding(0, 0, 0, dp(if (player?.current != null) 114 else 46))
        return view
    }

    private fun changed() {
        val p = player
        val t = p?.current
        if (full) {
            if (t == null) showPage(page)
            else if (shownKey != t.key) nowPlaying() else repaint?.invoke()
            return
        }
        if (shownKey != t?.key.orEmpty() || t == null) {
            mini.visibility = if (t == null) View.GONE else View.VISIBLE
            tabs.fill({ surfaceContainerHigh }, if (t == null) 33 else 11, 33)
            scroller?.let { behind(it) }
        }
        if (t == null) {
            if (shownKey != "") { shownKey = ""; songRows?.notifyDataSetChanged() }
            tick = null
            repaint = null
        } else if (shownKey != t.key) {
            shownKey = t.key
            songRows?.notifyDataSetChanged()
            mini.removeAllViews()
            mini.pad(9, 8)
            mini.touch({ primaryContainer }, 30) { nowPlaying() }
            mini.fill({ primaryContainer }, 30, 11)
            mini.add(Art(40).apply { load(t) { if (player?.current?.key == t.key) wear(it) } }, dp(44), dp(44))
            mini.gap(10)
            val details = col()
            val subtitle = label(t.artist, 13, color = { onPrimaryContainerVariant })
            details.add(label(t.title, 15, true, { onPrimaryContainer }))
            details.gap(2)
            details.add(subtitle)
            mini.add(details, 0, WRAP, 1f)
            mini.gap(8)
            mini.add(button(R.drawable.ic_skip_previous_filled, "Previous", inset = 9) { p.previous() }, dp(37), dp(37))
            mini.gap(6)
            val play = button(R.drawable.ic_play_arrow_filled, "Play", { primary }, { onPrimary }, 8) { p.toggle() }
            mini.add(play, dp(37), dp(37))
            mini.gap(6)
            mini.add(button(R.drawable.ic_skip_next_filled, "Next", inset = 9) { p.next() }, dp(37), dp(37))
            repaint = {
                subtitle.text = p.error ?: if (p.buffering) "Loading audio…" else t.artist
                updatePlay(play, p)
                play.fill({ primary }, if (p.playing) 12 else 40)
            }
            repaint?.invoke()
        } else repaint?.invoke()
    }

    private fun updatePlay(button: ImageView, p: Player) {
        button.setImageResource(if (p.playing) R.drawable.ic_pause_filled else R.drawable.ic_play_arrow_filled)
        button.contentDescription = if (p.playing) "Pause" else "Play"
    }

    private fun header(title: String): LinearLayout = row().apply {
        pad(17, 10)
        add(label(title, 30, true), 0, WRAP, 1f)
        add(settings(), dp(48), dp(48))
    }
    private fun settings() = button(R.drawable.ic_settings, "Settings", inset = 13) { options() }
    private fun display(view: View) {
        content.removeAllViews()
        content.addView(view)
    }
    private fun strip(choices: List<String>, current: String, onSelect: (String) -> Unit): HorizontalScrollView {
        val line = row().apply { pad(14, 6) }
        choices.forEach {
            line.add(chip(it, current == it) { onSelect(it) }, WRAP)
            line.gap(7)
        }
        return HorizontalScrollView(this).plain().apply { addView(line) }
    }

    private fun home() {
        val body = col()
        val bar = row().apply {
            pad(15, 9)
            val brand = row().apply {
                pad(7, 6)
                add(ImageView(context).apply { setImageResource(R.drawable.rhythm) }, dp(34), dp(34))
                gap(9)
                add(label("Rhythm", 20, true, { onPrimaryContainer }), WRAP)
                gap(11)
                touch({ primaryContainer }, 40) { showPage(3) }
            }
            add(brand, WRAP)
            add(View(context), 0, 1, 1f)
            add(button(R.drawable.ic_search, "Search music", { surfaceContainerHigh }, { onSurface }, 13) { showPage(1) }, dp(48), dp(48))
            gap(7)
            add(settings(), dp(48), dp(48))
        }
        body.add(bar)
        body.add(strip(listOf("Hindi hits", "Malayalam", "Tamil hits", "English pop", "Telugu hits", "Lo-fi", "Punjabi hits"), pickQuery) {
            pickQuery = it
            app.prefs.edit().putString("mix", it).apply()
            picks = emptyList()
            home()
        })
        val panel = col()
        body.add(panel, MATCH, 0, 1f)
        display(body)
        fun fill(songs: List<Track>) {
            val recent = app.saved("recent")
            val quick = (recent + songs).distinctBy { it.key }.take(12)
            val top = col()
            top.gap(6)
            top.add(label(getString(R.string.tagline), 26, true), margin = 17)
            val title = row().apply {
                pad(17, 10)
                add(label("Quick picks", 20, true, { primary }), 0, WRAP, 1f)
                add(button(R.drawable.ic_arrow_back, "More like this", { secondaryContainer }, { onSecondaryContainer }, 7) {
                    search = pickQuery; provider = Source.YOUTUBE; showPage(1)
                }.apply { rotation = 180f }, dp(48), dp(34))
            }
            top.add(title)
            val line = row()
            line.gap(15)
            val size = (resources.displayMetrics.widthPixels * .33f).toInt().coerceIn(dp(100), dp(150))
            quick.forEachIndexed { i, t ->
                val card = col()
                card.add(Art(24).apply { load(t) }, size, size)
                card.gap(7)
                card.add(label(t.title, 14, true))
                card.gap(2)
                card.add(label(t.artist, 12, color = { onSurfaceVariant }))
                card.touch { start(quick, i) }
                line.add(card, size)
                line.gap(10)
            }
            top.add(HorizontalScrollView(this).plain().apply { addView(line) })
            top.gap(16)
            val mix = row().apply {
                pad(21, 15)
                val text = col()
                text.add(label("Your mix", 25, true, { onPrimaryContainer }))
                text.gap(3)
                text.add(label("$pickQuery  •  Shuffle play", 13, color = { onPrimaryContainerVariant }))
                add(text, 0, WRAP, 1f)
                add(button(R.drawable.ic_shuffle, "Shuffle mix", { tertiary }, { onTertiary }, 15) { start(songs, 0, true) }
                    .apply { fill({ tertiary }, 20) }, dp(56), dp(56))
                touch({ primaryContainer }, 32) { start(songs, 0, true) }
            }
            top.add(mix, margin = 12)
            top.gap(17)
            top.add(label("Daily mix", 20, true, { primary }), margin = 18)
            top.gap(8)
            panel.removeAllViews()
            panel.add(trackList(songs, top), MATCH, MATCH)
        }
        if (picks.isNotEmpty()) fill(picks)
        else load(panel, { app.catalog.search(Source.YOUTUBE, pickQuery) }, { home() }) {
            picks = it
            fill(it)
        }
    }

    private fun load(container: LinearLayout, task: () -> List<Track>, retry: () -> Unit, done: (List<Track>) -> Unit) {
        val id = ++requestId
        container.removeAllViews()
        val loader = Loader(this)
        loader.dye("ink") { loader.color = primary; loader.container = primaryContainer }
        container.add(loader, dp(52), dp(52))
        (loader.layoutParams as LinearLayout.LayoutParams).apply { gravity = Gravity.CENTER; topMargin = dp(38) }
        app.tasks.execute {
            val result = runCatching(task)
            runOnUiThread {
                if (id != requestId || isFinishing || full) return@runOnUiThread
                container.removeAllViews()
                if (result.isSuccess && result.getOrThrow().isNotEmpty()) done(result.getOrThrow())
                else {
                    val e = result.exceptionOrNull()
                    val msg = when {
                        e == null -> "No songs found. Try another search."
                        e is java.net.UnknownHostException -> "No connection. Check your network or play music from Library."
                        e is javax.net.ssl.SSLException -> "Could not establish a secure connection. Check the device clock."
                        else -> e.message?.takeIf { "://" !in it }?.take(140) ?: "Music is unavailable right now."
                    }
                    if (e != null) {
                        android.util.Log.w("Rhythm", "Catalog failure: ${e.javaClass.simpleName}")
                        app.problem("Load songs", e)
                    }
                    container.gap(22)
                    container.add(paragraph(msg), margin = 20)
                    container.gap(15)
                    container.add(pill("Try again", action = retry), WRAP, margin = 20)
                    container.gap(15)
                    if (page == 0 && app.saved("recent").isNotEmpty()) container.add(trackList(app.saved("recent")), MATCH, 0, 1f)
                }
            }
        }
    }

    private inner class SongRow {
        val cover = Art(15)
        val title = label("", 16, true)
        val info = label("", 14, color = { onSurfaceVariant })
        val more = button(R.drawable.ic_more_vert, "More options", inset = 8) {}
        val card = row().apply {
            pad(11, 10)
            add(cover, dp(48), dp(48))
            gap(12)
            val text = col()
            text.add(title)
            text.gap(3)
            text.add(info)
            add(text, 0, WRAP, 1f)
            gap(8)
            add(more, dp(33), dp(37))
            isFocusable = true
        }
        val view = row().apply {
            pad(12, 4)
            add(card)
            tag = this@SongRow
        }
        private var worn = scheme

        /** The song that is playing becomes a colored pill with a round cover. */
        fun mark(current: Boolean) {
            card.fill(if (current) ({ primaryContainer }) else ({ surfaceContainer }), if (current) 40 else 24)
            cover.radius = if (current) 40 else 15
            title.ink(if (current) ({ onPrimaryContainer }) else ({ onSurface }))
            info.ink(if (current) ({ onPrimaryContainerVariant }) else ({ onSurfaceVariant }))
            more.fill(if (current) ({ onPrimaryContainer }) else ({ surfaceContainerHigh }), 40)
            more.ink(if (current) ({ primaryContainer }) else ({ onSurface }))
            (card.background as Shape).settle()
            // A row that was off screen missed any color change.
            if (worn !== scheme) { recolor(view); worn = scheme }
        }
    }

    private fun trackList(songs: List<Track>, top: View? = null): ListView {
        val list = behind(ListView(this).plain().apply {
            divider = null
            cacheColorHint = 0
            if (top != null) addHeaderView(top, null, false)
        })
        // The list detaches its header while scrolled away, so color it separately.
        if (top != null) list.dye("header") { recolor(top) }
        val rows = object : BaseAdapter() {
            override fun getCount() = songs.size
            override fun getItem(position: Int) = songs[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
                val row = convert?.tag as? SongRow ?: SongRow()
                val t = songs[position]
                row.title.text = t.title
                row.info.text = t.artist
                row.cover.load(t)
                row.mark(t.key == player?.current?.key)
                row.more.setOnClickListener { more(t) }
                row.card.setOnClickListener { start(songs, position) }
                row.card.setOnLongClickListener { more(t); true }
                return row.view
            }
        }
        list.adapter = rows
        songRows = rows
        return list
    }

    private fun liked(t: Track) = app.saved("likes").any { it.key == t.key }

    private fun more(t: Track) = Sheet(t.title).items(listOf(if (liked(t)) "Remove from liked songs" else "Add to liked songs",
        "Add to playlist")) { i ->
        if (i == 1) addToPlaylist(t)
        else {
            toast(if (like(t)) "Added to liked songs" else "Removed from liked songs")
            if (!full && page == 2 && library == "Liked songs") collection()
        }
    }.open()

    private fun like(t: Track): Boolean {
        val list = app.saved("likes")
        val add = list.none { it.key == t.key }
        app.save("likes", if (add) listOf(t) + list else list.filterNot { it.key == t.key })
        return add
    }


    private fun field(hintText: String, text: String = "", color: Role = { surface }) = EditText(this).apply {
        setSingleLine()
        dye("ink") { setTextColor(onSurface); setHintTextColor(onSurfaceVariant) }
        textSize = 16f
        typeface = app.bold
        hint = hintText
        setText(text)
        fill(color, 18)
        (background as Shape).passive = true
        pad(16, 14)
    }

    /** The best match, with the two things people do most with it. */
    private fun topResult(songs: List<Track>): View {
        val t = songs[0]
        val box = col().fill({ surfaceContainerHigh }, 28)
        box.pad(16, 15)
        box.add(label("Top result", 18, true, { primary }))
        box.gap(11)
        val line = row()
        line.add(Art(17).apply { load(t) }, dp(58), dp(58))
        line.gap(13)
        val text = col()
        text.add(label(t.title, 17, true))
        text.gap(4)
        text.add(label(t.artist, 14, color = { onSurfaceVariant }))
        line.add(text, 0, WRAP, 1f)
        box.add(line)
        box.gap(13)
        val buttons = row()
        buttons.add(pill("Play", R.drawable.ic_play_arrow_filled) { start(songs, 0) }, 0, WRAP, 1f)
        buttons.gap(8)
        val save = FrameLayout(this)
        fun show() {
            save.removeAllViews()
            save.addView(pill(if (liked(t)) "Saved" else "Save", strong = false) { like(t); show() })
        }
        show()
        buttons.add(save, 0, WRAP, 1f)
        box.add(buttons)
        return row().apply { setPadding(dp(12), dp(5), dp(12), dp(6)); add(box) }
    }

    private fun findMusic() {
        val body = col()
        val query = field("Song, album or artist", search, { 0 })
        query.pad(6, 0)
        query.imeOptions = EditorInfo.IME_ACTION_SEARCH
        val panel = col()
        fun runQuery() {
            search = query.text.toString().trim()
            if (search.isBlank() && provider in listOf(Source.YOUTUBE, Source.SAAVN)) { toast("Type a title or artist"); return }
            val src = provider
            val term = search
            val key = "$src/$term"
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(query.windowToken, 0)
            query.clearFocus()
            if (key == resultKey && results.isNotEmpty()) {
                panel.removeAllViews()
                panel.add(trackList(results, topResult(results)), MATCH, MATCH)
                return
            }
            load(panel, { app.catalog.search(src, term) }, { runQuery() }) {
                resultKey = key
                results = it
                panel.add(trackList(it, topResult(it)), MATCH, MATCH)
            }
        }
        query.setOnEditorActionListener { _, _, e ->
            if (e == null || e.action == KeyEvent.ACTION_DOWN) runQuery()
            true
        }
        val box = row().fill({ surfaceContainerHigh }, 40)
        box.add(button(R.drawable.ic_search, "Find songs", { 0 }, { onSurface }, 14) { runQuery() }, dp(50), dp(50))
        box.add(query, 0, dp(50), 1f)
        val clear = button(R.drawable.ic_close, "Clear", { 0 }, { onSurface }, 15) { query.setText(""); query.requestFocus() }
        clear.visibility = if (search.isEmpty()) View.GONE else View.VISIBLE
        box.add(clear, dp(50), dp(50))
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) { clear.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE }
        })
        val bar = row().apply { pad(13, 9) }
        bar.add(box, 0, WRAP, 1f)
        bar.gap(8)
        bar.add(settings(), dp(50), dp(50))
        body.add(bar)
        val sources = listOf(Source.YOUTUBE, Source.SAAVN, Source.SUBSONIC, Source.JELLYFIN)
        body.add(strip(sources.map { it.title }, provider.title) { name ->
            search = query.text.toString().trim()
            val src = sources.first { it.title == name }
            if (src != Source.YOUTUBE && !app.catalog.connected(src)) login(src)
            else { provider = src; findMusic() }
        })
        body.gap(3)
        body.add(panel, MATCH, 0, 1f)
        display(body)
        if (provider != Source.YOUTUBE && !app.catalog.connected(provider)) {
            panel.gap(8)
            panel.add(pill("Connect to ${provider.title}") { login(provider) }, WRAP, margin = 16)
        } else if (search.isNotEmpty() || provider in listOf(Source.SUBSONIC, Source.JELLYFIN)) runQuery()
        else {
            val ideas = col()
            ideas.gap(7)
            ideas.add(label("Explore music", 20, true, { primary }), margin = 18)
            ideas.gap(8)
            listOf("Arijit Singh", "A. R. Rahman", "Anirudh Ravichander", "Billie Eilish", "The Weeknd").forEach { name ->
                ideas.add(row().apply {
                    pad(8, 5)
                    add(icon(R.drawable.ic_search, "Search", { primary }), dp(46), dp(46))
                    gap(2)
                    add(label(name, 16, true))
                    touch({ surfaceContainer }) { query.setText(name); runQuery() }
                }, margin = 12)
                ideas.gap(7)
            }
            panel.add(behind(scroll(ideas)), MATCH, MATCH)
        }
    }

    private fun options() {
        val light = app.prefs.getString("theme", "dark") == "light"
        val bars = app.prefs.getBoolean("bars", false)
        Sheet("Settings").items(listOf("Theme: ${if (light) "Light" else "AMOLED dark"}", "Seek bar: ${if (bars) "Song waveform" else "Wavy line"}",
            "Check for updates", "Report a problem", "Subsonic / Navidrome", "Jellyfin", "JioSaavn lookup service", "YouTube helper (yt-dlp)")) { i ->
            when (i) {
                0 -> Sheet("Theme").items(listOf("AMOLED dark", "Light"), if (light) 1 else 0) {
                    app.prefs.edit().putString("theme", if (it == 1) "light" else "dark").apply()
                    recreate()
                }.open()
                1 -> Sheet("Seek bar").items(listOf("Wavy line", "Song waveform"), if (bars) 1 else 0) {
                    app.prefs.edit().putBoolean("bars", it == 1).apply()
                }.open()
                2 -> checkUpdate(0)
                3 -> report()
                4 -> server(Source.SUBSONIC)
                5 -> server(Source.JELLYFIN)
                6 -> lookupService()
                else -> youtubeHelper()
            }
        }.apply { action("Close") }.open()
    }

    /**
     * Look for a new version, unless the last look was less than [hours] ago.
     * Zero means the user asked, so say what happened either way.
     */
    private fun checkUpdate(hours: Int) {
        val now = System.currentTimeMillis()
        if (hours == 0) {
            asked = true
            toast("Checking for updates…")
        } else {
            if (now - app.prefs.getLong("checked", 0) in 0 until hours * 3600000L) return
            // Without a network, do not try again for every sign of a failed song.
            if (tried > 0 && SystemClock.elapsedRealtime() - tried < 60000) return
        }
        if (checking) return
        checking = true
        tried = SystemClock.elapsedRealtime()
        // Not on the shared threads, which load the music.
        Thread {
            val result = runCatching { app.updater!!.latest() }
            runOnUiThread {
                if (gone || isFinishing) return@runOnUiThread
                val answer = asked
                checking = false
                asked = false
                result.onSuccess { update ->
                    app.prefs.edit().putLong("checked", now).apply()
                    if (update != null && update.code > app.version.versionCode) offer(update)
                    else if (answer) toast(if (update == null) "No updates have been published yet" else "You have the latest version")
                }.onFailure { e ->
                    android.util.Log.w("Rhythm", "Update check failed: ${e.javaClass.simpleName}: ${e.message}")
                    if (answer) toast("Could not check for updates. Check your network.")
                }
            }
        }.start()
    }

    private fun offer(update: Update) {
        val note = paragraph(update.notes.ifEmpty { "A new version of Rhythm is ready." }, 15, { onSurface })
        val sheet = Sheet("Update to ${update.name}").body(scroll(note))
        offered = sheet
        sheet.action("Later")
        lateinit var go: TextView
        go = sheet.action("Update", keep = true) {
            go.ready(false)
            note.text = "Downloading…"
            Thread {
                val file = File(filesDir, Updater.FILE)
                val result = runCatching {
                    app.updater!!.download(update, file) { percent -> runOnUiThread { note.text = "Downloading… $percent%" } }
                    val found = packageManager.getPackageArchiveInfo(file.path, 0)
                    if (found?.packageName != packageName || found.versionCode <= app.version.versionCode) {
                        file.delete()
                        throw IOException("This update does not fit your app.")
                    }
                }
                runOnUiThread {
                    if (gone || isFinishing || !sheet.isShowing) return@runOnUiThread
                    go.ready(true)
                    result.onSuccess {
                        note.text = "Tap Install on the next screen. Your songs and playlists stay."
                        install(file)
                    }.onFailure { e ->
                        app.problem("Update to ${update.name}", e)
                        note.text = e.message?.takeIf { "://" !in it }?.take(140) ?: "Could not download the update."
                    }
                }
            }.start()
        }
        sheet.open()
    }

    /** Hand the file to Android's installer, which accepts only updates signed with the same key. */
    private fun install(file: File) {
        val uri = if (Build.VERSION.SDK_INT >= 24) Uri.parse("content://${Updater.AUTHORITY}/${Updater.FILE}")
            else { file.setReadable(true, false); Uri.fromFile(file) }
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) { toast("This device has no app installer") }
    }

    /** Show the exact report. It leaves the device only if the user sends it. */
    private fun report(title: String = "Report a problem") {
        val text = app.report()
        val body = col()
        body.add(paragraph("Send this to the person who gave you Rhythm.", 15, { onSurface }))
        body.gap(10)
        body.add(paragraph(text, 13))
        Sheet(title).body(scroll(body)).apply {
            action("Close")
            action("Copy") {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Rhythm", text))
                toast("Report copied")
            }
            action("Send") {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Rhythm problem").putExtra(Intent.EXTRA_TEXT, text), "Send report"))
            }
        }.open()
    }

    private fun server(source: Source) {
        if (!app.catalog.connected(source)) { login(source); return }
        Sheet(source.title).items(listOf("Browse music", "Disconnect")) { action ->
            if (action == 0) { provider = source; search = ""; showPage(1) }
            else {
                if (player?.current?.source == source) player?.clear()
                app.catalog.disconnect(source)
                resultKey = ""
                app.bitmaps.evictAll()
                app.seeds.evictAll()
                if (provider == source) provider = Source.YOUTUBE
                showPage(page)
            }
        }.open()
    }

    private fun lookupService() = addressDialog("JioSaavn lookup", "https://lookup.example.com",
        app.catalog.lookup.takeIf { it != Saavn.SHARED }.orEmpty(),
        "You do not need this. Rhythm finds JioSaavn songs by itself. Enter an address only if you run your own lookup service.",
        "Use default".takeIf { app.catalog.lookup != Saavn.SHARED }, Saavn.SHARED, { app.catalog.checkLookup(it) }) { address ->
        app.useLookup(address)
        resultKey = ""
        toast(if (address == Saavn.SHARED) "Using the default" else "Lookup service saved")
        showPage(page)
    }

    private fun youtubeHelper() {
        val saved = app.catalog.helper
        val status = when {
            saved == Helper.OFF -> "The helper is off. Tap Save to turn it on. "
            app.catalog.foundHelper != null -> "Connected to ${app.catalog.foundHelper}. "
            else -> ""
        }
        addressDialog("YouTube helper", "Find automatically", saved.takeIf { it != Helper.OFF }.orEmpty(),
            status + "Run start-helper.bat on your computer and keep it open. Leave this blank and Rhythm finds it on your network. If that fails, enter the address shown there.",
            "Turn off".takeIf { saved != Helper.OFF }, Helper.OFF, { app.catalog.checkHelper(it) }) { address ->
            app.useHelper(address)
            if (address.isNotEmpty()) toast(if (address == Helper.OFF) "YouTube helper is off" else "YouTube helper saved")
            else app.tasks.execute {
                val found = runCatching { app.catalog.findHelper() }.getOrNull()
                runOnUiThread {
                    if (!isFinishing) toast(if (found != null) "YouTube helper found" else "No helper found. Rhythm will look again when you play a song.")
                }
            }
        }
    }

    private fun TextView.ready(on: Boolean) { isEnabled = on; alpha = if (on) 1f else .4f }

    /** Edit a service address. The typed text is checked in the background before it is used. */
    private fun addressDialog(title: String, hint: String, current: String, info: String, resetLabel: String?,
                              resetTo: String, check: (String) -> String, use: (String) -> Unit) {
        val form = col()
        val url = field(hint, current).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        form.add(url); form.gap(10)
        val note = paragraph(info, 14)
        form.add(note)
        val dialog = Sheet(title).body(scroll(form))
        if (resetLabel != null) dialog.action(resetLabel) { use(resetTo) }
        dialog.action("Cancel")
        lateinit var save: TextView
        save = dialog.action("Save", keep = true) {
            val typed = url.text.toString()
            save.ready(false)
            note.text = "Checking…"
            app.tasks.execute {
                val result = runCatching { check(typed) }
                runOnUiThread {
                    if (isFinishing || !dialog.isShowing) return@runOnUiThread
                    save.ready(true)
                    result.onSuccess { dialog.dismiss(); use(it) }.onFailure { e ->
                        note.text = e.message?.takeIf { "://" !in it }?.take(140) ?: "Could not reach that address."
                    }
                }
            }
        }
        dialog.open()
    }

    private fun login(src: Source) {
        val form = col()
        val url = field("https://music.example.com")
        val username = field("Username")
        val password = field("Password").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled = false
        }
        form.add(url); form.gap(9); form.add(username); form.gap(9); form.add(password); form.gap(10)
        val note = paragraph("Login lasts for this session. Use HTTPS to keep your sign-in private.", 14)
        form.add(note)
        val dialog = Sheet("Connect ${src.title}").body(scroll(form))
        dialog.action("Cancel")
        lateinit var connect: TextView
        connect = dialog.action("Connect", keep = true) {
            val base = url.text.toString().trim()
            val user = username.text.toString().trim()
            val secret = password.text.toString()
            connect.ready(false)
            note.text = "Connecting…"
            app.tasks.execute {
                val result = runCatching { app.catalog.connect(src, base, user, secret) }
                runOnUiThread {
                    if (isFinishing || !dialog.isShowing) return@runOnUiThread
                    connect.ready(true)
                    if (result.isSuccess) {
                        dialog.dismiss()
                        provider = src
                        resultKey = ""
                        search = ""
                        showPage(1)
                    } else {
                        note.text = (result.exceptionOrNull() as? IllegalArgumentException)?.message
                            ?: "Check your address, login and network."
                    }
                }
            }
        }
        dialog.open()
    }

    private fun playlistNames() = app.prefs.getStringSet("playlists", emptySet()).orEmpty().sorted()
    private fun addToPlaylist(t: Track) {
        val names = playlistNames()
        val remove = page == 2 && library in names
        val options = listOf("New playlist") + names + if (remove) listOf("Remove from $library") else emptyList()
        fun saveTo(name: String) {
            if (name.isBlank() || name in listOf("Liked songs", "Recent", "On device")) {
                toast("Choose a different name")
                return
            }
            app.prefs.edit().putStringSet("playlists", (names + name).toSet()).apply()
            val list = app.saved("list_$name")
            app.save("list_$name", (list + t).distinctBy { it.key })
            toast("Saved to $name")
            if (page == 2 && !full) collection()
        }
        Sheet("Add to playlist").items(options) { i ->
            if (i == 0) {
                val input = field("Playlist name")
                Sheet("New playlist").body(input).apply {
                    action("Cancel")
                    action("Save") { saveTo(input.text.toString().trim()) }
                }.open()
            } else if (i <= names.size) saveTo(names[i - 1])
            else {
                val key = "list_$library"
                app.save(key, app.saved(key).filterNot { it.key == t.key })
                if (!full) collection()
            }
        }.open()
    }

    private fun collection() {
        requestId++
        songRows = null
        scroller = null
        val body = col()
        body.add(header("Library"))
        body.add(strip(listOf("Liked songs", "Recent", "On device") + playlistNames(), library) {
            library = it
            collection()
        })
        val panel = col()
        body.add(panel, MATCH, 0, 1f)
        display(body)
        fun fill(items: List<Track>) {
            if (items.isEmpty()) {
                panel.gap(28)
                val tip = if (library == "Recent") "Songs you play will appear here."
                    else "Tap the dots beside a song to like it or add it to a playlist."
                panel.add(paragraph(tip), margin = 18)
                panel.gap(14)
                panel.add(pill("Find music", R.drawable.ic_search) { showPage(1) }, WRAP, margin = 18)
                return
            }
            val line = row().apply {
                pad(18, 7)
                add(label(if (items.size == 1) "1 song" else "${items.size} songs", 16, true, { primary }), 0, WRAP, 1f)
                add(pill("Shuffle", R.drawable.ic_shuffle) { start(items, 0, true) }, WRAP)
            }
            panel.add(line)
            panel.add(trackList(items), MATCH, 0, 1f)
        }
        if (library == "On device") {
            val permission = if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_AUDIO" else "android.permission.READ_EXTERNAL_STORAGE"
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                panel.gap(18)
                panel.add(pill("Allow music access") { requestPermissions(arrayOf(permission), 7) }, WRAP, margin = 16)
            } else load(panel, { app.library() }, { collection() }) { fill(it) }
        } else {
            fill(app.saved(when (library) {
                "Liked songs" -> "likes"
                "Recent" -> "recent"
                else -> "list_$library"
            }))
        }
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        if (code == 7 && !full && page == 2) collection()
    }

    private fun openLink(link: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
        catch (e: ActivityNotFoundException) {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Rhythm", link))
            toast("Link copied")
        }
    }

    private fun about() {
        val body = col()
        body.add(header("About"))
        val intro = col().fill({ primaryContainer }, 34).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            pad(18, 20)
            add(ImageView(context).apply { setImageResource(R.drawable.rhythm) }, dp(68), dp(68))
            gap(9)
            add(label("Rhythm", 30, true, { onPrimaryContainer }), WRAP)
            gap(4)
            add(label(getString(R.string.tagline), 17, color = { onPrimaryContainerVariant }), WRAP)
            gap(10)
            add(label("Developed by ${getString(R.string.developer)}", 15, true, { onPrimaryContainer }), WRAP)
            gap(4)
            add(label("Version ${app.version.versionName}", 15, color = { onPrimaryContainerVariant }), WRAP)
            gap(14)
            add(pill("Check for updates") { checkUpdate(0) }, WRAP)
        }
        body.add(intro, margin = 12)
        body.gap(18)
        body.add(label("Get in touch", 20, true, { primary }), margin = 18)
        body.gap(9)
        val handle = getString(R.string.developer)
        fun contact(title: String, value: String, link: String) {
            val line = row().apply {
                pad(18, 12)
                add(label(title, 16, true), 0, WRAP, 1f)
                add(label(value, 15, color = { onSurfaceVariant }), WRAP)
                add(icon(R.drawable.ic_chevron_right, "Open $title", { onSurfaceVariant }, 6), dp(32), dp(36))
                touch({ surfaceContainer }) { openLink(link) }
            }
            body.add(line, margin = 12)
            body.gap(7)
        }
        contact("Instagram", handle, "https://www.instagram.com/${handle.drop(1)}/")
        contact("GitHub", handle, "https://github.com/${handle.drop(1)}")
        body.gap(8)
        body.add(paragraph("Based on PixelMusic 2.0 and PixelPlayerOSS. Colors follow the cover of the song you play. Music search uses YouTube Music and JioSaavn. When full audio is unavailable, Rhythm checks JioSaavn for a matching recording, with saavn.sumit.co as a backup. Lyrics by LRCLIB.", 13), margin = 20)
        body.gap(12)
        body.add(pill("Credits and licenses", strong = false) {
            val text = listOf("credits.txt", "fonts/OFL.txt", "LICENSE.txt").joinToString("\n\n") { assets.open(it).bufferedReader().use { f -> f.readText() } }
            Sheet("Credits and licenses").body(scroll(paragraph(text, 14))).apply { action("Done") }.open()
        }, WRAP, margin = 14)
        body.gap(12)
        display(behind(scroll(body)))
    }


    /** A volume control, for phones whose volume keys do not work. */
    private fun volume() {
        val volume = app.volume
        val top = volume.top
        val amount = label("", 30, true).apply { gravity = Gravity.CENTER }
        val bar = WaveSeekBar(this, false).apply {
            contentDescription = "Volume"
            max = top
            keyProgressIncrement = volume.step
        }
        bar.dye("ink") { bar.colors(primary, primaryContainer) }
        var held = false
        fun show() {
            val now = volume.level
            val text = if (now == 0) "Muted" else "${now * 100 / top}%"
            if (amount.text.toString() != text) amount.text = text
            if (!held) bar.progress = now
            bar.invalidate()
        }
        fun set(value: Int) {
            volume.level = value
            show()
            tick?.invoke()
        }
        bar.preview = { value ->
            held = value != null
            if (value != null) set(value) else show()
        }
        bar.commit = { set(it) }
        val body = col()
        body.add(amount)
        body.gap(6)
        body.add(bar, MATCH, dp(48))
        body.gap(8)
        val keys = row()
        val quieter = button(R.drawable.ic_volume_down, "Quieter", { primary }, { onPrimary }, 13) { set(volume.level - volume.step) }
        val louder = button(R.drawable.ic_volume_up, "Louder", { primary }, { onPrimary }, 13) { set(volume.level + volume.step) }
        keys.add(quieter.fill({ primary }, 40, 9, true), 0, dp(56), 1f)
        keys.gap(5)
        keys.add(louder.fill({ primary }, 9, 40, true), 0, dp(56), 1f)
        body.add(keys)
        val sheet = Sheet("Volume").body(body)
        sheet.action("Close")
        dial = { if (sheet.isShowing) show() else dial = null }
        show()
        sheet.open()
    }

    private fun nowPlaying() {
        val p = player ?: return
        val t = p.current ?: return
        full = true
        requestId++
        songRows = null
        scroller = null
        shownKey = t.key
        root.removeAllViews()
        root.dye("fill") { root.setBackgroundColor(primaryContainer) }
        edges { primaryContainer }
        val screen = col()
        screen.pad(18, 8)
        root.add(screen, MATCH, MATCH)
        // Short screens such as the Galaxy S2 give more of their height to the cover.
        val short = resources.displayMetrics.run { heightPixels / density } < 600
        val main: Role = { onPrimaryContainer }
        val bar = row()
        val side = if (short) 42 else 46
        bar.add(button(R.drawable.ic_keyboard_arrow_down, "Minimize") { showPage(page) }, dp(side), dp(side))
        bar.gap(13)
        bar.add(label("Now Playing", if (short) 18 else 20, true, main), 0, WRAP, 1f)
        bar.gap(8)
        val timer = button(R.drawable.ic_timer, "Sleep timer") {
            val values = listOf(0, 10, 20, 30, 45, 60)
            Sheet("Sleep timer").items(values.map { if (it == 0) "Off" else "$it minutes" }, values.indexOf(p.sleepMinutes)) {
                p.sleep(values[it])
            }.open()
        }
        val queue = button(R.drawable.ic_queue_music, "Queue") {
            Sheet("Queue").items(p.queue.map { "${it.title}  •  ${it.artist}" }, p.index) { p.select(it) }.apply {
                action("Stop playback") { p.clear() }
                action("Close")
            }.open()
        }
        bar.add(pair(timer, queue, if (short) 48 else 54, side), WRAP)
        screen.add(bar)
        val panel = col()
        val bubble = label("", 18, true, { onPrimary }).fill({ primary }).apply {
            pad(18, 10)
            visibility = View.GONE
        }
        val art = FrameLayout(this).apply {
            addView(Art(20).apply { load(t) { if (shownKey == t.key && full) wear(it) } }, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(bubble, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        }
        val landscape = resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels
        if (landscape) {
            val split = row()
            screen.add(split, MATCH, 0, 1f)
            split.add(art, 0, MATCH, .9f)
            split.gap(16)
            split.add(scroll(panel), 0, WRAP, 1.1f)
        } else {
            screen.gap(if (short) 9 else 22)
            screen.add(art, MATCH, 0, 1f)
            screen.gap(if (short) 0 else 14)
            screen.add(panel)
        }
        panel.gap(11)
        val meta = row()
        val text = col()
        text.add(label(t.title, 23, true, main).roll())
        text.gap(3)
        text.add(label(t.artist, 16, true, { onPrimaryContainerVariant }).roll())
        meta.add(text, 0, WRAP, 1f)
        meta.gap(11)
        val lyrics = button(R.drawable.ic_lyrics, "Lyrics") {
            val body = paragraph("Finding lyrics…", 17, { onSurface })
            val dialog = Sheet(t.title).body(scroll(body))
            dialog.action("Close")
            dialog.open()
            app.tasks.execute {
                val result = runCatching { app.catalog.lyrics(t) }.getOrDefault("Could not load lyrics for this song.")
                runOnUiThread { if (dialog.isShowing) body.text = result }
            }
        }
        meta.add(pair(lyrics, button(R.drawable.ic_playlist_add, "Add to playlist") { addToPlaylist(t) }, 47, 47), WRAP)
        panel.add(meta)
        val status = label("", 13, true, { onPrimaryContainerVariant })
        status.setSingleLine(false)
        status.maxLines = 3
        status.setOnClickListener { if (p.error != null) report() }
        panel.add(status)
        val seek = WaveSeekBar(this, app.prefs.getBoolean("bars", false))
        seek.dye("ink") { seek.colors(primary, primaryContainer) }
        panel.add(seek, MATCH, dp(if (short) 40 else 52))
        val times = row()
        val elapsed = label("0:00", 13, true, main)
        val total = label("", 13, true, main)
        times.add(elapsed, 0, WRAP, 1f)
        val sourceName = label(t.source.title, 12, true, main).fill({ well }, 14).apply { pad(12, 5) }
        times.add(sourceName, WRAP)
        total.gravity = Gravity.RIGHT
        times.add(total, 0, WRAP, 1f)
        panel.add(times)
        var previewStart = 0
        var lastSecond = -1
        var lastLength = -1
        seek.commit = { value -> if (p.current?.key == t.key) p.seek(value) }
        seek.preview = { value ->
            if (value == null) {
                bubble.visibility = View.GONE
                lastSecond = -1
                tick?.invoke()
            } else {
                if (bubble.visibility != View.VISIBLE) previewStart = p.position
                bubble.visibility = View.VISIBLE
                val diff = value - previewStart
                val sign = if (diff < 0) "−" else "+"
                val time = clock(value)
                elapsed.text = time
                bubble.text = "$time   •   $sign${clock(kotlin.math.abs(diff))}"
            }
        }
        fun ImageView.toggle(on: Boolean, start: Int, end: Int) {
            fill(if (on) ({ primary }) else ({ secondaryContainer }), if (on) 40 else start, if (on) 40 else end, true)
            ink(if (on) ({ onPrimary }) else ({ onSecondaryContainer }))
        }
        val sound = button(R.drawable.ic_volume_up, "Volume") { volume() }
        var heard = -1
        tick = {
            val now = app.volume.level
            if (heard != now) {
                heard = now
                sound.setImageResource(if (now == 0) R.drawable.ic_volume_off else if (now * 2 < app.volume.top) R.drawable.ic_volume_down else R.drawable.ic_volume_up)
                // A silent player lights the button up, so it is clear why there is no sound.
                sound.toggle(now == 0, 9, 9)
            }
            if (bubble.visibility != View.VISIBLE) {
                seek.sync(p)
                val second = seek.progress / 1000
                if (lastSecond != second) {
                    lastSecond = second
                    elapsed.text = clock(seek.progress)
                }
                if (lastLength != p.duration) {
                    lastLength = p.duration
                    total.text = clock(lastLength)
                }
            }
        }
        val controls = row().apply { gravity = Gravity.CENTER }
        val tall = dp(if (short) 60 else 76)
        val inset = if (short) 17 else 23
        val play = button(R.drawable.ic_play_arrow_filled, "Play", { tertiary }, { onTertiary }, inset - 3) { p.toggle() }
        controls.add(button(R.drawable.ic_skip_previous_filled, "Previous", { primary }, { onPrimary }, inset) { p.previous() }, 0, tall, 1f)
        controls.gap(6)
        controls.add(play, 0, tall, 1f)
        controls.gap(6)
        controls.add(button(R.drawable.ic_skip_next_filled, "Next", { primary }, { onPrimary }, inset) { p.next() }, 0, tall, 1f)
        panel.gap(if (short) 9 else 18); panel.add(controls, margin = if (short) 2 else 10); panel.gap(if (short) 8 else 18)
        // Toggles and the volume in one pill. Each fills with color when on.
        val tools = row().fill({ well }, 40)
        tools.pad(5)
        val shuffle = button(R.drawable.ic_shuffle, "Shuffle") { p.shuffle() }
        val cycle = button(R.drawable.ic_repeat, "Repeat") { p.cycle() }
        var liked = liked(t)
        val heart = button(R.drawable.ic_favorite_border, "Like") { liked = like(t); repaint?.invoke() }
        listOf(shuffle, cycle, sound, heart).forEachIndexed { i, tool ->
            if (i > 0) tools.gap(5)
            tools.add(tool, 0, dp(if (short) 40 else 50), 1f)
        }
        panel.add(tools, margin = if (short) 14 else 24)
        panel.gap(if (short) 2 else 14)
        repaint = {
            updatePlay(play, p)
            play.fill({ tertiary }, if (p.playing) (if (short) 20 else 27) else 40)
            sourceName.text = listOf((p.playbackSource ?: t.source).title, p.quality).filter { it.isNotEmpty() }.joinToString(" • ")
            // A new version may already fix whatever stopped this song.
            if (p.error != null) checkUpdate(1)
            status.text = p.error?.let { if (it == Player.OFFLINE) it else "${if (it.length > 75) it.take(75).trim() + "…" else it}\nTap here to report." } ?: if (p.buffering) "Loading audio…" else ""
            status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
            cycle.setImageResource(if (p.repeat == 2) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
            cycle.contentDescription = listOf("Repeat off", "Repeat queue", "Repeat one")[p.repeat]
            heart.setImageResource(if (liked) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            heart.contentDescription = if (liked) "Unlike" else "Like"
            timer.ink(if (p.sleepMinutes > 0) ({ tertiary }) else main)
            shuffle.toggle(p.shuffled, 40, 9)
            cycle.toggle(p.repeat != 0, 9, 9)
            heart.toggle(liked, 9, 40)
            tick?.invoke()
        }
        repaint?.invoke()
    }

    private fun start(songs: List<Track>, i: Int, mix: Boolean = false) {
        player?.play(songs, i, mix)
        nowPlaying()
    }
}
