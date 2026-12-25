package com.v3shn.rhythm

import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.text.InputType
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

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
    private var search = ""
    private var provider = Source.YOUTUBE
    private var results = emptyList<Track>()
    private var picks = emptyList<Track>()
    private var library = "Liked songs"
    private var resultKey = ""
    private var requestId = 0
    private var pickQuery = "Hindi hits"
    private var bound = false
    private val handler = Handler(Looper.getMainLooper())
    private val pulse = object : Runnable {
        override fun run() {
            tick?.invoke()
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
        root = col()
        setContentView(root)
        bound = bindService(Intent(this, Player::class.java), connection, BIND_AUTO_CREATE)
        showPage(page)
        full = state?.getBoolean("full") ?: false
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
        shownKey = ""
        requestId++
        root.removeAllViews()
        root.setBackgroundColor(cream)
        barColor(cream)
        content = FrameLayout(this)
        mini = row()
        tabs = row()
        root.add(content, MATCH, 0, 1f)
        root.add(mini, MATCH, WRAP, margin = 10)
        root.add(tabs, MATCH, dp(62))
        val labels = listOf("Home", "Search", "Library", "About")
        val icons = listOf(R.drawable.ic_home, R.drawable.ic_search, R.drawable.ic_library_music, R.drawable.ic_person)
        labels.forEachIndexed { i, name ->
            val active = i == page
            val tab = col().apply {
                gravity = Gravity.CENTER
                val mark = icon(icons[i], name, if (active) ink else muted, 4)
                if (active) mark.background = round(honey)
                add(mark, dp(54), dp(30))
                add(label(name, 12, active, if (active) ink else muted), WRAP)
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

    private fun changed() {
        val p = player
        val t = p?.current
        if (full) {
            if (t == null) showPage(page)
            else if (shownKey != t.key) nowPlaying() else repaint?.invoke()
            return
        }
        if (t == null) {
            mini.visibility = View.GONE
            shownKey = ""
            tick = null
            repaint = null
        } else if (shownKey != t.key) {
            shownKey = t.key
            mini.removeAllViews()
            mini.visibility = View.VISIBLE
            mini.pad(8, 6)
            mini.touch(mint, 19) { nowPlaying() }
            mini.add(Art(12).apply { load(t) }, dp(42), dp(42))
            mini.gap(10)
            val details = col()
            val subtitle = label(t.artist, 12, false, forest)
            details.add(label(t.title, 15, true))
            details.add(subtitle)
            val rail = MiniWave(this, forest)
            details.add(rail, MATCH, dp(10))
            mini.add(details, 0, WRAP, 1f)
            mini.gap(9)
            val play = button(R.drawable.ic_play_arrow_filled, "Play", forest, cream, 8) { p.toggle() }
            mini.add(play, dp(42), dp(42))
            mini.add(button(R.drawable.ic_skip_next_filled, "Next", Color.TRANSPARENT, forest, 7) { p.next() }, dp(42), dp(42))
            tick = { rail.sync(p) }
            repaint = {
                subtitle.text = p.error ?: if (p.buffering) "Loading audio…" else t.artist
                updatePlay(play, p)
                rail.sync(p)
            }
            repaint?.invoke()
        } else repaint?.invoke()
    }

    private fun updatePlay(button: ImageView, p: Player) {
        button.setImageResource(if (p.playing) R.drawable.ic_pause_filled else R.drawable.ic_play_arrow_filled)
        button.contentDescription = if (p.playing) "Pause" else "Play"
    }

    private fun header(title: String): LinearLayout = row().apply {
        pad(18, 12)
        add(label(title, 27, true), 0, WRAP, 1f)
    }
    private fun display(view: View) {
        content.removeAllViews()
        content.addView(view)
    }
    private fun scroll(view: View) = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(view) }
    private fun strip(choices: List<String>, current: String, onSelect: (String) -> Unit): HorizontalScrollView {
        val line = row().apply { pad(16, 5) }
        choices.forEach {
            line.add(chip(it, current == it) { onSelect(it) }, WRAP)
            line.gap(8)
        }
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(line) }
    }

    private fun home() {
        val body = col()
        val bar = row().apply {
            pad(16, 9)
            val brand = row().apply {
                background = round(0xffffe8b9.toInt())
                pad(6, 5)
                add(ImageView(context).apply { setImageResource(R.drawable.rhythm) }, dp(30), dp(30))
                gap(7)
                add(label("Rhythm", 19, true), WRAP)
                gap(9)
                touch(0xffffe8b9.toInt()) { showPage(3) }
            }
            add(brand, WRAP)
            add(View(context), 0, 1, 1f)
            add(button(R.drawable.ic_search, "Search music") { showPage(1) }, dp(42), dp(42))
            gap(8)
            add(button(R.drawable.ic_settings, "Music servers") { servers() }, dp(42), dp(42))
        }
        body.add(bar)
        body.add(label(getString(R.string.tagline), 25, true), margin = 17)
        body.gap(9)
        body.add(strip(listOf("Hindi hits", "Malayalam", "Tamil hits", "English pop", "Telugu hits", "Lo-fi", "Punjabi hits"), pickQuery) {
            pickQuery = it
            app.prefs.edit().putString("mix", it).apply()
            picks = emptyList()
            home()
        })
        val panel = col()
        body.add(panel)
        display(body)
        fun fill(songs: List<Track>) {
            val recent = app.saved("recent")
            val quick = (recent + songs).distinctBy { it.key }.take(12)
            val top = col()
            val title = row().apply {
                pad(17, 9)
                add(label("Quick picks", 21, true), 0, WRAP, 1f)
                add(button(R.drawable.ic_arrow_back, "More like this", sand, ink, 7) {
                    search = pickQuery; provider = Source.YOUTUBE; showPage(1)
                }.apply { rotation = 180f }, dp(48), dp(32))
            }
            top.add(title)
            val line = row()
            line.gap(16)
            val size = (resources.displayMetrics.widthPixels * .33f).toInt().coerceIn(dp(100), dp(150))
            quick.forEachIndexed { i, t ->
                val card = col()
                card.add(Art(19).apply { load(t) }, size, size)
                card.gap(5)
                card.add(label(t.title, 14, true))
                card.add(label(t.artist, 12, color = muted))
                card.touch { start(quick, i) }
                line.add(card, size)
                line.gap(12)
            }
            top.add(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(line) })
            top.gap(16)
            val mix = row().apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(forest, 0xff477255.toInt()))
                    .apply { cornerRadius = dp(21).toFloat() }
                pad(16, 12)
                val text = col()
                text.add(label("Your mix", 25, true, cream))
                text.add(label("$pickQuery  ·  Shuffle play", 13, color = mint))
                add(text, 0, WRAP, 1f)
                add(button(R.drawable.ic_shuffle, "Shuffle mix", mint, forest) { start(songs, 0, true) }, dp(48), dp(48))
                setOnClickListener { start(songs, 0, true) }
            }
            top.add(mix, margin = 16)
            top.gap(9)
            top.add(label("Daily mix", 20, true), margin = 18)
            top.gap(4)
            panel.removeAllViews()
            panel.add(trackList(songs, top))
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
        container.add(ProgressBar(this), dp(38), dp(38))
        (container.getChildAt(0).layoutParams as LinearLayout.LayoutParams).apply { gravity = Gravity.CENTER; topMargin = dp(38) }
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
                    if (e != null) android.util.Log.w("Rhythm", "Catalog failure: ${e.javaClass.simpleName}")
                    container.gap(22)
                    container.add(paragraph(msg), margin = 20)
                    container.gap(15)
                    container.add(chip("Try again", true, retry), WRAP, margin = 20)
                    if (page == 0 && app.saved("recent").isNotEmpty()) container.add(trackList(app.saved("recent")))
                }
            }
        }
    }

    private inner class SongRow {
        val cover = Art(12)
        val title = label("", 16, true)
        val info = label("", 13, color = muted)
        val length = label("", 12, color = muted)
        val heart = icon(R.drawable.ic_favorite_border, "Like", forest)
        val view = row().apply {
            pad(16, 6)
            add(cover, dp(49), dp(49))
            gap(12)
            val text = col()
            text.add(title)
            text.add(info)
            add(text, 0, WRAP, 1f)
            gap(5)
            add(length, WRAP)
            add(heart, dp(44), dp(46))
            tag = this@SongRow
        }
    }

    private fun trackList(songs: List<Track>, top: View? = null): ListView {
        val list = ListView(this).apply {
            divider = null
            isVerticalScrollBarEnabled = false
            cacheColorHint = Color.TRANSPARENT
            if (top != null) addHeaderView(top, null, false)
        }
        val likes = app.saved("likes").map { it.key }.toMutableSet()
        list.adapter = object : BaseAdapter() {
            override fun getCount() = songs.size
            override fun getItem(position: Int) = songs[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
                val row = convert?.tag as? SongRow ?: SongRow()
                val t = songs[position]
                row.title.text = t.title
                row.info.text = t.artist
                row.length.text = if (t.length > 0) clock(t.length) else ""
                row.cover.load(t)
                fun heart() {
                    val liked = t.key in likes
                    row.heart.setImageResource(if (liked) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
                    row.heart.contentDescription = if (liked) "Unlike" else "Like"
                }
                heart()
                row.heart.touch {
                    if (like(t)) likes.add(t.key) else likes.remove(t.key)
                    heart()
                    if (page == 2 && library == "Liked songs") collection()
                }
                row.view.touch { start(songs, position) }
                row.view.setOnLongClickListener { addToPlaylist(t); true }
                return row.view
            }
        }
        return list
    }

    private fun like(t: Track): Boolean {
        val list = app.saved("likes")
        val add = list.none { it.key == t.key }
        app.save("likes", if (add) listOf(t) + list else list.filterNot { it.key == t.key })
        return add
    }


    private fun field(hintText: String, text: String = "") = EditText(this).apply {
        setSingleLine()
        setTextColor(ink)
        setHintTextColor(muted)
        textSize = 16f
        hint = hintText
        setText(text)
        background = round(sand, 18)
        pad(15, 13)
    }

    private fun findMusic() {
        val body = col()
        body.add(header("Search").apply {
            add(button(R.drawable.ic_settings, "Music servers") { servers() }, dp(42), dp(42))
        })
        val query = field("Song, album or artist", search)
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
                panel.add(trackList(results))
                return
            }
            load(panel, { app.catalog.search(src, term) }, { runQuery() }) {
                resultKey = key
                results = it
                panel.add(trackList(it))
            }
        }
        query.setOnEditorActionListener { _, _, e ->
            if (e == null || e.action == KeyEvent.ACTION_DOWN) runQuery()
            true
        }
        val line = row()
        line.add(query, 0, dp(50), 1f)
        line.gap(8)
        line.add(button(R.drawable.ic_search, "Find songs", honey) { runQuery() }, dp(50), dp(50))
        body.add(line, margin = 16)
        body.gap(6)
        val sources = listOf(Source.YOUTUBE, Source.SAAVN, Source.SUBSONIC, Source.JELLYFIN)
        body.add(strip(sources.map { it.title }, provider.title) { name ->
            search = query.text.toString().trim()
            val src = sources.first { it.title == name }
            if (src != Source.YOUTUBE && !app.catalog.connected(src)) login(src)
            else { provider = src; findMusic() }
        })
        body.add(panel, MATCH, 0, 1f)
        display(body)
        if (provider != Source.YOUTUBE && !app.catalog.connected(provider)) {
            panel.add(chip("Connect to ${provider.title}", true) { login(provider) }, WRAP, margin = 16)
        } else if (search.isNotEmpty() || provider in listOf(Source.SUBSONIC, Source.JELLYFIN)) runQuery()
        else {
            panel.gap(12)
            panel.add(label("Explore music", 20, true), margin = 17)
            panel.gap(8)
            listOf("Arijit Singh", "A. R. Rahman", "Anirudh Ravichander", "Billie Eilish", "The Weeknd").forEach { name ->
                panel.add(row().apply {
                    add(icon(R.drawable.ic_search, "Search", muted), dp(46), dp(46))
                    add(label(name, 16))
                    touch { query.setText(name); runQuery() }
                }, margin = 8)
            }
        }
    }

    private fun servers() {
        val list = listOf(Source.SUBSONIC, Source.JELLYFIN)
        AlertDialog.Builder(this).setTitle("Music servers")
            .setItems(arrayOf("Subsonic / Navidrome", "Jellyfin")) { _, i ->
                val source = list[i]
                if (app.catalog.connected(source)) {
                    AlertDialog.Builder(this).setTitle(source.title).setItems(arrayOf("Browse music", "Disconnect")) { _, action ->
                        if (action == 0) { provider = source; search = ""; showPage(1) }
                        else {
                            if (player?.current?.source == source) player?.clear()
                            app.catalog.disconnect(source)
                            resultKey = ""
                            app.bitmaps.evictAll()
                            if (provider == source) provider = Source.YOUTUBE
                            showPage(page)
                        }
                    }.show()
                } else login(source)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun login(src: Source) {
        val form = col().apply { pad(18) }
        val url = field("https://music.example.com")
        val username = field("Username")
        val password = field("Password").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled = false
        }
        form.add(url); form.gap(9); form.add(username); form.gap(9); form.add(password); form.gap(10)
        val note = paragraph("Login lasts for this session. Use HTTPS to keep your sign-in private.", 14)
        form.add(note)
        val dialog = AlertDialog.Builder(this).setTitle("Connect ${src.title}").setView(scroll(form))
            .setPositiveButton("Connect", null).setNegativeButton("Cancel", null).show()
        val connect = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        connect.setOnClickListener {
            val base = url.text.toString().trim()
            val user = username.text.toString().trim()
            val secret = password.text.toString()
            connect.isEnabled = false
            note.text = "Connecting…"
            app.tasks.execute {
                val result = runCatching { app.catalog.connect(src, base, user, secret) }
                runOnUiThread {
                    if (isFinishing || !dialog.isShowing) return@runOnUiThread
                    connect.isEnabled = true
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
        AlertDialog.Builder(this).setTitle("Add to playlist").setItems(options.toTypedArray()) { _, i ->
            if (i == 0) {
                val input = field("Playlist name")
                AlertDialog.Builder(this).setTitle("New playlist").setView(input)
                    .setPositiveButton("Save") { _, _ -> saveTo(input.text.toString().trim()) }
                    .setNegativeButton("Cancel", null).show()
            } else if (i <= names.size) saveTo(names[i - 1])
            else {
                val key = "list_$library"
                app.save(key, app.saved(key).filterNot { it.key == t.key })
                if (!full) collection()
            }
        }.show()
    }

    private fun collection() {
        requestId++
        val body = col()
        body.add(header("Library").apply {
            add(button(R.drawable.ic_settings, "Music servers") { servers() }, dp(42), dp(42))
        })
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
                    else "Tap a heart to save a song. Hold a song to add it to a playlist."
                panel.add(paragraph(tip), margin = 18)
                panel.gap(14)
                panel.add(chip("Find music", true) { showPage(1) }, WRAP, margin = 18)
                return
            }
            val line = row().apply {
                pad(16, 9)
                add(label(if (items.size == 1) "1 song" else "${items.size} songs", 15, true), 0, WRAP, 1f)
                add(chip("Shuffle", true) { start(items, 0, true) }, WRAP)
            }
            panel.add(line)
            panel.add(trackList(items))
        }
        if (library == "On device") {
            val permission = if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_AUDIO" else "android.permission.READ_EXTERNAL_STORAGE"
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                panel.gap(18)
                panel.add(chip("Allow music access", true) { requestPermissions(arrayOf(permission), 7) }, WRAP, margin = 16)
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
        val intro = col().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = round(0xffffe7ba.toInt())
            pad(18)
            add(ImageView(context).apply { setImageResource(R.drawable.rhythm) }, dp(62), dp(62))
            gap(6)
            add(label("Rhythm", 28, true), WRAP)
            add(label(getString(R.string.tagline), 17), WRAP)
            gap(8)
            add(label("Developed by ${getString(R.string.developer)}", 15, true), WRAP)
        }
        body.add(intro, margin = 16)
        body.gap(18)
        body.add(label("Get in touch", 20, true), margin = 18)
        body.gap(9)
        val handle = getString(R.string.developer)
        fun contact(title: String, value: String, link: String) {
            val line = row().apply {
                pad(15, 7)
                add(label(title, 16, true), 0, WRAP, 1f)
                add(label(value, 15, color = muted), WRAP)
                add(icon(R.drawable.ic_chevron_right, "Open $title", muted, 6), dp(32), dp(36))
                touch(sand, 16) { openLink(link) }
            }
            body.add(line, margin = 16)
            body.gap(5)
        }
        contact("Instagram", handle, "https://www.instagram.com/${handle.drop(1)}/")
        contact("GitHub", handle, "https://github.com/${handle.drop(1)}")
        body.gap(10)
        body.add(paragraph("Rhythm 1.1.1 · Based on PixelMusic 2.0 and PixelPlayerOSS. Music search uses YouTube Music and JioSaavn. When full audio is unavailable, Rhythm checks for a matching recording via saavn.sumit.co. Lyrics by LRCLIB.", 13), margin = 20)
        body.gap(10)
        body.add(chip("Credits and licenses") {
            val text = listOf("credits.txt", "LICENSE.txt").joinToString("\n\n") { assets.open(it).bufferedReader().use { f -> f.readText() } }
            AlertDialog.Builder(this).setTitle("Credits and licenses").setMessage(text).setPositiveButton("Done", null).show()
        }, WRAP, margin = 16)
        body.gap(22)
        display(scroll(body))
    }


    private fun nowPlaying() {
        val p = player ?: return
        val t = p.current ?: return
        full = true
        requestId++
        shownKey = t.key
        root.removeAllViews()
        val screen = col()
        screen.pad(18, 8)
        root.add(screen, MATCH, MATCH)
        fun tint(c: Int) {
            if (shownKey == t.key && full) {
                root.setBackgroundColor(c)
                barColor(c)
            }
        }
        tint(mint)
        val glass = 0x72ffffff
        val bar = row()
        bar.add(button(R.drawable.ic_keyboard_arrow_down, "Minimize", glass) { showPage(page) }, dp(44), dp(44))
        bar.gap(12)
        bar.add(label("Now playing", 18, true), 0, WRAP, 1f)
        val timer = button(R.drawable.ic_timer, "Sleep timer", glass) {
            val values = listOf(0, 10, 20, 30, 45, 60)
            val names = values.map { if (it == 0) "Off" else "$it minutes" }
            AlertDialog.Builder(this).setTitle("Sleep timer").setSingleChoiceItems(names.toTypedArray(),
                values.indexOf(p.sleepMinutes)) { dialog, i -> p.sleep(values[i]); dialog.dismiss() }.show()
        }
        bar.add(timer, dp(44), dp(44)); bar.gap(6)
        bar.add(button(R.drawable.ic_queue_music, "Queue", glass) {
            val titles = p.queue.map { "${it.title}  ·  ${it.artist}" }.toTypedArray()
            AlertDialog.Builder(this).setTitle("Queue").setSingleChoiceItems(titles, p.index) { d, i ->
                d.dismiss(); p.select(i)
            }.setNegativeButton("Stop playback") { _, _ -> p.clear() }.setPositiveButton("Close", null).show()
        }, dp(44), dp(44))
        screen.add(bar)
        val panel = col()
        val bubble = label("", 18, true, cream).apply {
            pad(17, 7)
            background = round(0xea142c24.toInt())
            visibility = View.GONE
        }
        val art = FrameLayout(this).apply {
            addView(Art(24).apply { load(t, ::tint) }, FrameLayout.LayoutParams(MATCH, MATCH))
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
            screen.gap(10)
            screen.add(art, MATCH, 0, 1f)
            screen.add(panel)
        }
        panel.gap(10)
        val meta = row()
        val text = col()
        text.add(label(t.title, 23, true))
        text.add(label(t.artist, 16))
        meta.add(text, 0, WRAP, 1f)
        meta.add(button(R.drawable.ic_playlist_add, "Add to playlist", glass) { addToPlaylist(t) }, dp(44), dp(44))
        panel.add(meta)
        val status = label("", 13, true, forest)
        status.setSingleLine(false)
        status.maxLines = 2
        panel.add(status)
        val seek = WaveSeekBar(this, forest)
        panel.add(seek, MATCH, dp(52))
        val times = row()
        val elapsed = label("0:00", 13, true)
        val total = label("", 13, true)
        times.add(elapsed, 0, WRAP, 1f)
        val sourceName = label(t.source.title, 12, true, forest).apply {
            background = round(glass, 14)
            pad(10, 3)
        }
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
                bubble.text = "$time   ·   $sign${clock(kotlin.math.abs(diff))}"
            }
        }
        tick = {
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
        val play = button(R.drawable.ic_play_arrow_filled, "Play", honey, ink, 10) { p.toggle() }
        controls.add(button(R.drawable.ic_skip_previous_filled, "Previous", forest, cream, 13) { p.previous() }, 0, dp(61), 1f)
        controls.gap(8)
        controls.add(play, 0, dp(68), 1.12f)
        controls.gap(8)
        controls.add(button(R.drawable.ic_skip_next_filled, "Next", forest, cream, 13) { p.next() }, 0, dp(61), 1f)
        panel.gap(9); panel.add(controls); panel.gap(10)
        val tools = row().apply { background = round(glass); pad(4) }
        val shuffle = button(R.drawable.ic_shuffle, "Shuffle", Color.TRANSPARENT) { p.shuffle() }
        val cycle = button(R.drawable.ic_repeat, "Repeat", Color.TRANSPARENT) { p.cycle() }
        var liked = app.saved("likes").any { it.key == t.key }
        val heart = button(R.drawable.ic_favorite_border, "Like", Color.TRANSPARENT) { liked = like(t); repaint?.invoke() }
        val lyrics = button(R.drawable.ic_lyrics, "Lyrics", Color.TRANSPARENT) {
            val body = paragraph("Finding lyrics…", 17, ink).apply { pad(18) }
            val dialog = AlertDialog.Builder(this).setTitle(t.title).setView(scroll(body)).setPositiveButton("Close", null).show()
            app.tasks.execute {
                val result = runCatching { app.catalog.lyrics(t) }.getOrDefault("Could not load lyrics for this song.")
                runOnUiThread { if (dialog.isShowing) body.text = result }
            }
        }
        listOf(shuffle, cycle, heart, lyrics).forEach { tools.add(it, 0, dp(44), 1f) }
        panel.add(tools)
        repaint = {
            updatePlay(play, p)
            sourceName.text = p.playbackSource?.title ?: t.source.title
            status.text = p.error ?: if (p.buffering) "Loading audio…" else ""
            status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
            cycle.setImageResource(if (p.repeat == 2) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
            cycle.contentDescription = listOf("Repeat off", "Repeat queue", "Repeat one")[p.repeat]
            heart.setImageResource(if (liked) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            heart.contentDescription = if (liked) "Unlike" else "Like"
            timer.background = round(if (p.sleepMinutes > 0) honey else glass)
            shuffle.background = round(if (p.shuffled) honey else Color.TRANSPARENT)
            cycle.background = round(if (p.repeat != 0) honey else Color.TRANSPARENT)
            tick?.invoke()
        }
        repaint?.invoke()
    }

    private fun start(songs: List<Track>, i: Int, mix: Boolean = false) {
        player?.play(songs, i, mix)
        nowPlaying()
    }
}
