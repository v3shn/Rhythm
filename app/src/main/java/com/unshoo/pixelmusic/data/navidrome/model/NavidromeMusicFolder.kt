// Adapted from PixelMusic 2.0 for Rhythm, 2026-12-21. GPL-3.0-or-later.
package com.unshoo.pixelmusic.data.navidrome.model

/**
 * Represents a music folder (library) from a Navidrome/Subsonic server.
 *
 * Based on the Subsonic API "MusicFolder" entity.
 *
 * @property id The unique identifier of the music folder
 * @property name The display name of the music folder
 */
data class NavidromeMusicFolder(
    val id: String,
    val name: String
) {
    companion object {
        fun empty() = NavidromeMusicFolder(
            id = "",
            name = ""
        )
    }
}
