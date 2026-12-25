// Adapted from PixelMusic 2.0 for Rhythm, 2026-12-21. GPL-3.0-or-later.
package com.unshoo.pixelmusic.data.jellyfin.model

data class JellyfinAlbum(
    val id: String,
    val name: String,
    val artist: String,
    val artistId: String? = null,
    val songCount: Int = 0,
    val duration: Long = 0L,
    val year: Int = 0,
    val genre: String? = null
) {
    companion object {
        fun empty() = JellyfinAlbum(
            id = "",
            name = "",
            artist = "",
            artistId = null,
            songCount = 0,
            duration = 0L,
            year = 0,
            genre = null
        )
    }
}
