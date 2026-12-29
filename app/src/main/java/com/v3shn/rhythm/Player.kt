package com.v3shn.rhythm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.DefaultLoadControl
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player as State
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.upstream.DefaultDataSource
import com.google.android.exoplayer2.upstream.DataSource
import com.google.android.exoplayer2.upstream.DefaultLoadErrorHandlingPolicy
import com.google.android.exoplayer2.upstream.LoadErrorHandlingPolicy
import com.google.android.exoplayer2.util.MimeTypes
import java.io.IOException

@Suppress("DEPRECATION")
class Player : Service() {
    private val app get() = application as Rhythm
    companion object { const val OFFLINE = "No internet connection. Check your network, then tap play." }
    inner class Local : Binder() { val service get() = this@Player }
    override fun onBind(intent: Intent) = Local()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var engine: ExoPlayer
    private lateinit var renderers: WaveRenderers
    // Each retry repeats the whole provider lookup, so give up at once when that cannot help.
    private val retries = object : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo) =
            if (info.exception is FinalLookupException)C.TIME_UNSET else super.getRetryDelayMsFor(info)
    }
    private val waves = android.util.LruCache<String, TrackWave>(24)
    internal var wave = TrackWave(0)
        private set
    var listener: (() -> Unit)? = null
    var queue = emptyList<Track>()
        private set
    private var original = emptyList<Track>()
    var index = -1
        private set
    var shuffled = false
        private set
    var repeat = 0
        private set
    var error: String? = null
        private set
    var sleepMinutes = 0
        private set
    private var counted = false
    private var restoring = false
    private lateinit var remote: Remote
    /** A small cover for the system, and the song it belongs to. */
    private var cover: Bitmap? = null
    private var coverKey = ""
    var playbackSource: Source? = null
        private set
    val current get() = queue.getOrNull(index)
    val playing get() = engine.playWhenReady && error == null && engine.playbackState != State.STATE_ENDED
    val buffering get() = engine.playbackState == State.STATE_BUFFERING
    val position get() = engine.currentPosition.coerceAtLeast(0).toInt()
    val buffered get() = engine.bufferedPosition.coerceAtLeast(0).toInt()
    /** Bit rate and codec of the song, as far as its file states them. */
    val quality: String get() = engine.audioFormat?.run {
        listOfNotNull(bitrate.takeIf { it > 0 }?.let { "${(it + 500) / 1000} kbps" }, when (sampleMimeType) {
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_OPUS -> "OPUS"
            MimeTypes.AUDIO_VORBIS -> "OGG"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            else -> null
        }).joinToString(" \u2022 ")
    }.orEmpty()
    val duration get() = if (engine.duration > 0) engine.duration.toInt() else current?.length ?: 0
    private val timer = Runnable {
        sleepMinutes = 0
        engine.pause()
        update()
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel("playback", "Music playback", NotificationManager.IMPORTANCE_LOW))
        }
        remote = Remote.create(this)
        renderers = WaveRenderers(this)
        engine = ExoPlayer.Builder(this, renderers)
            .setLoadControl(DefaultLoadControl.Builder()
                .setBufferDurationsMs(8000, 24000, 1100, 2200).setTargetBufferBytes(2 shl 20).build())
            .build()
        engine.setAudioAttributes(AudioAttributes.DEFAULT, true)
        engine.setHandleAudioBecomingNoisy(true)
        engine.setWakeMode(C.WAKE_MODE_LOCAL)
        engine.addListener(object : State.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (restoring) return
                if (state == State.STATE_READY && duration > 0) wave.durationMs = duration
                if (state == State.STATE_ENDED) {
                    when {
                        repeat == 2 -> select(index)
                        index + 1 < queue.size || repeat == 1 -> next()
                        else -> { engine.pause(); update() }
                    }
                } else update()
            }
            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) = update()
            override fun onIsPlayingChanged(active: Boolean) {
                if (active && !counted) {
                    counted = true
                    current?.let { app.remember(it) }
                }
                update()
            }
            override fun onPlayerError(e: PlaybackException) {
                val cause = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<IOException>()
                    .firstOrNull { it.message != null && !it.message.orEmpty().contains("://") }
                error = if (cause is java.net.UnknownHostException) OFFLINE
                    else cause?.message?.take(140) ?: "This track could not play. Tap play to retry."
                app.problem("Play \"${current?.title}\" from ${current?.source?.title}", e)
                engine.pause()
                update()
            }
        })
    }

    fun play(list: List<Track>, at: Int, mix: Boolean = false) {
        if (at !in list.indices) return
        original = list.toList()
        shuffled = mix
        queue = if (mix) original.shuffled() else original
        select(if (mix) 0 else at)
    }

    fun select(at: Int) {
        val track = queue.getOrNull(at) ?: return
        startService(Intent(this, Player::class.java))
        restoring = true
        engine.stop()
        index = at
        val selected = waves.get(track.key) ?: TrackWave(track.length).also { waves.put(track.key, it) }
        wave = selected
        // Order this switch between stopping the previous renderer and preparing the next.
        engine.createMessage { _, _ -> renderers.target = selected }.send()
        error = null
        counted = false
        val local = track.source == Source.DEVICE
        playbackSource = track.source
        val resolved by lazy { app.catalog.resolve(track).also { choice ->
            handler.post {
                if (current === track) {
                    playbackSource = choice.first
                    update()
                }
            }
        } }
        val factory = if (local) DefaultDataSource.Factory(this) else DataSource.Factory { AudioSource(app) { resolved } }
        val uri = if (local) Uri.parse(track.id) else Uri.parse("rhythm://audio/$at")
        engine.setMediaSource(ProgressiveMediaSource.Factory(factory).setLoadErrorHandlingPolicy(retries)
            .createMediaSource(MediaItem.fromUri(uri)))
        restoring = false
        engine.prepare()
        engine.play()
        update()
    }

    fun toggle() {
        if (current == null) return
        if (error != null || engine.playbackState == State.STATE_ENDED) select(index)
        else if (playing) engine.pause() else engine.play()
    }

    fun resume() { if (!playing) toggle() }
    fun pause() { if (playing) toggle() }

    fun seek(ms: Int) {
        engine.seekTo(ms.toLong())
        current?.let { remote.show(this, it, cover) }
    }
    fun next() { if (queue.isNotEmpty()) select((index + 1) % queue.size) }
    fun previous() {
        if (position > 3500) seek(0)
        else if (queue.isNotEmpty()) select((index + queue.size - 1) % queue.size)
    }
    fun shuffle() {
        val t = current ?: return
        shuffled = !shuffled
        queue = if (shuffled) listOf(t) + queue.filterIndexed { i, _ -> i != index }.shuffled() else original
        index = queue.indexOf(t)
        update()
    }
    fun cycle() { repeat = (repeat + 1) % 3; update() }
    fun sleep(minutes: Int) {
        handler.removeCallbacks(timer)
        sleepMinutes = minutes
        if (minutes > 0) handler.postDelayed(timer, minutes * 60000L)
        update()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "toggle" -> toggle()
            "play" -> resume()
            "pause" -> pause()
            "next" -> next()
            "previous" -> previous()
            "close" -> clear()
        }
        if (current == null) stopSelf()
        return START_NOT_STICKY
    }

    fun clear() {
        queue = emptyList()
        original = emptyList()
        index = -1
        sleep(0)
        engine.stop()
        engine.clearMediaItems()
        remote.hide()
        stopForeground(true)
        stopSelf()
        listener?.invoke()
    }

    /** Get the cover for the system once for each song. */
    private fun dress(t: Track) {
        if (coverKey == t.key) return
        coverKey = t.key
        cover = null
        app.images.execute {
            val full = app.cover(t) ?: return@execute
            // Other processes receive a copy with every change, so keep it small.
            val side = minOf(full.width, full.height)
            val square = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
            val small = if (side > 256) Bitmap.createScaledBitmap(square, 256, 256, true) else square
            handler.post { if (coverKey == t.key && current?.key == t.key) { cover = small; update() } }
        }
    }

    /** Old Android hides the buttons of a notification until it is opened, so put them in the bar itself. */
    private fun bar(t: Track, command: (String) -> PendingIntent) = RemoteViews(packageName, R.layout.notification).apply {
        setTextViewText(R.id.title, t.title)
        setTextViewText(R.id.artist, error ?: t.artist)
        cover?.let { setImageViewBitmap(R.id.cover, it) } ?: setImageViewResource(R.id.cover, R.drawable.rhythm)
        setImageViewResource(R.id.toggle, if (playing) R.drawable.ic_pause_filled else R.drawable.ic_play_arrow_filled)
        setContentDescription(R.id.toggle, getString(if (playing) R.string.pause else R.string.play))
        setOnClickPendingIntent(R.id.previous, command("previous"))
        setOnClickPendingIntent(R.id.toggle, command("toggle"))
        setOnClickPendingIntent(R.id.next, command("next"))
    }

    private fun update() {
        if (restoring) return
        listener?.invoke()
        val t = current ?: return
        dress(t)
        remote.show(this, t, cover)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        fun command(action: String) = PendingIntent.getService(this, 0, Intent(this, Player::class.java).setAction(action), flags)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).setAction("now"), flags)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "playback") else Notification.Builder(this)
        builder.setContentTitle(t.title).setContentText(error ?: t.artist)
            .setSmallIcon(R.drawable.ic_music_note).setContentIntent(open)
            .setOngoing(playing).setDeleteIntent(command("close"))
        if (Build.VERSION.SDK_INT >= 21) {
            builder.addAction(R.drawable.ic_skip_previous_filled, getString(R.string.previous), command("previous"))
                .addAction(if (playing) R.drawable.ic_pause_filled else R.drawable.ic_play_arrow_filled,
                    getString(if (playing) R.string.pause else R.string.play), command("toggle"))
                .addAction(R.drawable.ic_skip_next_filled, getString(R.string.next), command("next"))
            remote.style(builder, cover)
        } else builder.setPriority(Notification.PRIORITY_HIGH).setContent(bar(t, ::command))
        val notification = builder.build()
        if (playing) startForeground(10, notification)
        else {
            stopForeground(false)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(10, notification)
        }
    }

    override fun onDestroy() {
        listener = null
        restoring = true
        handler.removeCallbacksAndMessages(null)
        remote.release()
        engine.release()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(10)
        super.onDestroy()
    }
}
