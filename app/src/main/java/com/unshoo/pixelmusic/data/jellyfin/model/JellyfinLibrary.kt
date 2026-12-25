// Adapted from PixelMusic 2.0 for Rhythm, 2026-12-21. GPL-3.0-or-later.
package com.unshoo.pixelmusic.data.jellyfin.model

/**
 * Represents a media library (user view) on a Jellyfin server.
 *
 * Based on the Jellyfin "/Users/{userId}/Views" response. Only libraries with
 * [collectionType] "music" contain syncable audio; other views (movies, shows, ...)
 * are surfaced in the picker but cannot be selected.
 *
 * @property id The unique identifier of the library
 * @property name The display name of the library
 * @property collectionType Jellyfin collection type ("music", "movies", ...), null for mixed folders
 */
data class JellyfinLibrary(
    val id: String,
    val name: String,
    val collectionType: String?
) {
    val isMusic: Boolean
        get() = collectionType == COLLECTION_TYPE_MUSIC

    companion object {
        const val COLLECTION_TYPE_MUSIC = "music"
    }
}
