// Adapted from PixelMusic 2.0 for Rhythm, 2026-12-21. GPL-3.0-or-later.
package com.unshoo.pixelmusic.data.jellyfin.model

data class JellyfinPlaylist(
    val id: String,
    val name: String,
    val songCount: Int = 0,
    val duration: Long = 0L,
    val created: Long = 0L,
    val changed: Long = 0L
) {
    companion object {
        fun empty() = JellyfinPlaylist(
            id = "",
            name = "",
            songCount = 0,
            duration = 0L,
            created = 0L,
            changed = 0L
        )
    }
}
