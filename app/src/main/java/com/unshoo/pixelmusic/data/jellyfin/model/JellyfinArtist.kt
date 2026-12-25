// Adapted from PixelMusic 2.0 for Rhythm, 2026-12-21. GPL-3.0-or-later.
package com.unshoo.pixelmusic.data.jellyfin.model

data class JellyfinArtist(
    val id: String,
    val name: String,
    val albumCount: Int = 0
) {
    companion object {
        fun empty() = JellyfinArtist(
            id = "",
            name = "",
            albumCount = 0
        )
    }
}
