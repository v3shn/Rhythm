package com.v3shn.rhythm

import android.media.AudioManager

/** The music volume of the device, for phones whose volume keys do not work. */
class Volume(private val audio: AudioManager) {
    val top: Int get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    /** One press of a volume key. Newer devices can have many more than 15 levels. */
    val step: Int get() = (top / 15).coerceAtLeast(1)

    var level: Int
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        set(value) {
            val goal = value.coerceIn(0, top)
            // Some devices refuse changes, for example with a fixed volume. The screen then shows the real level.
            runCatching {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, goal, 0)
                // Above the safe level for headphones, Android asks first. It shows that question only with this flag.
                if (level < goal) audio.setStreamVolume(AudioManager.STREAM_MUSIC, goal, AudioManager.FLAG_SHOW_UI)
            }
        }
}
