package com.v3shn.rhythm

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.RemoteControlClient
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.view.KeyEvent

/** The song on the lock screen and in the media controls of the system, and the buttons there. */
abstract class Remote {
    /** The song details that the system has. They change less often than the play state. */
    private var sent: List<Any?>? = null

    fun show(player: Player, t: Track, cover: Bitmap?) {
        start()
        val details = listOf(t.key, player.duration, cover)
        if (sent != details) {
            sent = details
            describe(t, player.duration.toLong(), cover)
        }
        state(player)
    }
    fun hide() {
        sent = null
        stop()
    }

    protected abstract fun start()
    protected abstract fun stop()
    protected abstract fun describe(t: Track, length: Long, cover: Bitmap?)
    protected abstract fun state(player: Player)
    open fun style(builder: Notification.Builder, cover: Bitmap?) {}
    open fun release() = hide()

    companion object {
        fun create(player: Player): Remote = if (Build.VERSION.SDK_INT >= 21) SessionRemote(player) else ClassicRemote(player)
    }
}

/** Android 4.1 to 4.4. The lock screen shows it while Rhythm has the audio focus. */
@Suppress("DEPRECATION")
private class ClassicRemote(private val context: Context) : Remote() {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val keys = ComponentName(context, MediaKeys::class.java)
    private var client: RemoteControlClient? = null

    @SuppressLint("UnspecifiedImmutableFlag") // Only used before Android 5, which has no such flag.
    override fun start() {
        if (client != null) return
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(keys)
        audio.registerMediaButtonEventReceiver(keys)
        client = RemoteControlClient(PendingIntent.getBroadcast(context, 0, intent, 0)).also {
            it.setTransportControlFlags(RemoteControlClient.FLAG_KEY_MEDIA_PREVIOUS or RemoteControlClient.FLAG_KEY_MEDIA_PLAY_PAUSE or
                RemoteControlClient.FLAG_KEY_MEDIA_PLAY or RemoteControlClient.FLAG_KEY_MEDIA_PAUSE or RemoteControlClient.FLAG_KEY_MEDIA_NEXT)
            audio.registerRemoteControlClient(it)
        }
    }

    override fun stop() {
        client?.let {
            it.setPlaybackState(RemoteControlClient.PLAYSTATE_STOPPED)
            audio.unregisterRemoteControlClient(it)
            audio.unregisterMediaButtonEventReceiver(keys)
        }
        client = null
    }

    override fun describe(t: Track, length: Long, cover: Bitmap?) {
        val editor = client!!.editMetadata(true)
            .putString(MediaMetadataRetriever.METADATA_KEY_TITLE, t.title)
            .putString(MediaMetadataRetriever.METADATA_KEY_ARTIST, t.artist)
            .putString(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST, t.artist)
            .putString(MediaMetadataRetriever.METADATA_KEY_ALBUM, t.album)
            .putLong(MediaMetadataRetriever.METADATA_KEY_DURATION, length)
        // The system recycles this picture when the next one comes, so give it a copy.
        if (cover != null) editor.putBitmap(RemoteControlClient.MetadataEditor.BITMAP_KEY_ARTWORK, cover.copy(Bitmap.Config.ARGB_8888, false))
        editor.apply()
    }

    /**
     * The lock screen hides its controls while one song replaces another, and shows them again only when
     * the state changes. So buffering has to be a state of its own, or the controls stay hidden after Next.
     */
    override fun state(player: Player) = client!!.setPlaybackState(when {
        !player.playing -> RemoteControlClient.PLAYSTATE_PAUSED
        player.buffering -> RemoteControlClient.PLAYSTATE_BUFFERING
        else -> RemoteControlClient.PLAYSTATE_PLAYING
    })
}

/** Buttons of the lock screen and of headsets, before Android 5. */
class MediaKeys : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return
        if (key.action != KeyEvent.ACTION_DOWN || key.repeatCount > 0) return
        val action = when (key.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> "toggle"
            KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> "pause"
            KeyEvent.KEYCODE_MEDIA_NEXT -> "next"
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "previous"
            else -> return
        }
        context.startService(Intent(context, Player::class.java).setAction(action))
    }
}

/** Android 5 and later. A notification tied to a session needs no permission on Android 13. */
@TargetApi(21)
private class SessionRemote(player: Player) : Remote() {
    @Suppress("DEPRECATION")
    private val session = MediaSession(player, "Rhythm").apply {
        setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = player.resume()
            override fun onPause() = player.pause()
            override fun onStop() = player.pause()
            override fun onSkipToNext() = player.next()
            override fun onSkipToPrevious() = player.previous()
            override fun onSeekTo(position: Long) = player.seek(position.toInt())
        })
    }

    override fun start() { if (!session.isActive) session.isActive = true }
    override fun stop() { session.isActive = false }
    override fun release() {
        hide()
        session.release()
    }

    override fun describe(t: Track, length: Long, cover: Bitmap?) = session.setMetadata(MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
        .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
        .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
        .putLong(MediaMetadata.METADATA_KEY_DURATION, length)
        .apply { if (cover != null) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover) }.build())

    override fun state(player: Player) {
        val moving = player.playing && !player.buffering
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO)
            .setState(if (moving) PlaybackState.STATE_PLAYING else if (player.playing) PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PAUSED,
                player.position.toLong(), if (moving) 1f else 0f).build())
    }

    override fun style(builder: Notification.Builder, cover: Bitmap?) {
        builder.setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .setVisibility(Notification.VISIBILITY_PUBLIC).setCategory(Notification.CATEGORY_TRANSPORT).setShowWhen(false)
        if (cover != null) builder.setLargeIcon(cover)
    }
}
