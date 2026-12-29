package com.v3shn.rhythm

import com.unshoo.pixelmusic.data.jellyfin.model.JellyfinCredentials
import com.unshoo.pixelmusic.data.navidrome.model.NavidromeCredentials
import com.unshoo.pixelmusic.data.network.jellyfin.JellyfinApiService
import com.unshoo.pixelmusic.data.network.jellyfin.JellyfinResponseParser
import com.unshoo.pixelmusic.data.network.navidrome.NavidromeApiService
import com.unshoo.pixelmusic.data.network.navidrome.NavidromeResponseParser
import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

enum class Source(val title: String) {
    YOUTUBE("YouTube Music"), SAAVN("JioSaavn"), SUBSONIC("Subsonic"), JELLYFIN("Jellyfin"), DEVICE("On device")
}

// Keep canonical track identifiers, never temporary URLs or authentication parameters.
data class Track(val source: Source, val id: String, val title: String, val artist: String,
                 val album: String, val length: Int, val art: String, val account: String = "") {
    val key get() = "$source:$account:$id"
    fun json() = JSONArray().put(source.name).put(id).put(title).put(artist).put(album)
        .put(length).put(art).put(account)
    companion object {
        fun from(a: JSONArray) = Track(Source.valueOf(a.getString(0)), a.getString(1),
            a.getString(2), a.getString(3), a.getString(4), a.getInt(5), a.getString(6), a.optString(7))
    }
}

class Catalog(private val http: OkHttpClient, lookup: String = Saavn.SHARED, helper: String = "",
              searches: List<() -> Collection<String>> = emptyList()) {
    private val youtube = YouTube(http)
    private val computer = Helper(http, searches)
    /** Address of the yt-dlp helper as returned by [checkHelper], blank to find it automatically, or [Helper.OFF]. */
    @Volatile var helper = helper
        set(value) { field = value; foundHelper = null }
    /** Address found on this network. Kept only while the app runs, because it can change. */
    @Volatile var foundHelper: String? = null
        private set
    fun checkHelper(input: String) = computer.check(input)
    /** Search the network. Call this in the background. */
    fun findHelper(): String? = if (helper == Helper.OFF) null else computer.find()?.also { foundHelper = it }
    private val saavn = Saavn(http, lookup)
    /** JioSaavn lookup service in use. Assign only an address returned by [checkLookup]. */
    var lookup: String
        get() = saavn.api
        set(value) { saavn.api = value }
    fun checkLookup(input: String) = Saavn.check(http, input)
    private data class Server(val key: String, val nav: NavidromeApiService? = null, val jelly: JellyfinApiService? = null)
    @Volatile private var subsonic: Server? = null
    @Volatile private var jellyfin: Server? = null

    fun connected(source: Source) = when (source) {
        Source.SUBSONIC -> subsonic != null
        Source.JELLYFIN -> jellyfin != null
        else -> true
    }

    fun disconnect(source: Source) {
        if (source == Source.SUBSONIC) subsonic = null
        if (source == Source.JELLYFIN) jellyfin = null
    }

    fun connect(source: Source, url: String, user: String, password: String) {
        require(user.isNotBlank() && url.isNotBlank()) { "Enter a server address and username." }
        val input = if ("://" in url) url else "https://$url"
        val host = HttpUrl.parse(input)
        require(host != null && host.query() == null && host.fragment() == null) { "Check your server address." }
        val base = host.toString().trimEnd('/')
        val key = "$base|$user"
        when (source) {
            Source.SUBSONIC -> {
                val credentials = NavidromeCredentials(base, user, password)
                credentials.connectionValidationError()?.let { throw IllegalArgumentException(it) }
                val api = NavidromeApiService(http)
                api.setCredentials(credentials)
                api.ping().getOrThrow()
                subsonic = Server(key, nav = api)
            }
            Source.JELLYFIN -> {
                val credentials = JellyfinCredentials(base, user, password)
                credentials.connectionValidationError()?.let { throw IllegalArgumentException(it) }
                val api = JellyfinApiService(http)
                val (token, id) = api.authenticateByName(base, user, password).getOrThrow()
                require(CloudStreamSecurity.validateJellyfinItemId(id))
                api.setCredentials(credentials.copy(password = "", accessToken = token, userId = id))
                jellyfin = Server(key, jelly = api)
            }
            else -> error("Choose a music server.")
        }
    }

    fun search(source: Source, query: String): List<Track> {
        return when (source) {
            Source.YOUTUBE -> youtube.search(query)
            Source.SAAVN -> saavn.search(query)
            Source.SUBSONIC -> {
                val server = checkNotNull(subsonic)
                val rows = server.nav!!.searchSongs(query, 60).getOrThrow()
                NavidromeResponseParser.parseSongs(rows).filter { CloudStreamSecurity.validateNavidromeSongId(it.id) }
                    .map { Track(source, it.id, it.title, it.artist, it.album, it.duration.toInt(),
                        it.coverArt ?: it.id, server.key) }
            }
            Source.JELLYFIN -> {
                val server = checkNotNull(jellyfin)
                val api = server.jelly!!
                val rows = if (query.isEmpty()) api.getMusicItems(limit = 60).getOrThrow().second
                           else api.searchSongs(query, 60).getOrThrow()
                JellyfinResponseParser.parseSongs(rows).filter { CloudStreamSecurity.validateJellyfinItemId(it.id) }
                    .map { Track(source, it.id, it.title, it.artist, it.album, it.duration.toInt(),
                        it.albumId ?: it.id, server.key) }
            }
            Source.DEVICE -> error("Use MediaStore for device music")
        }
    }

    private fun server(t: Track) = (if (t.source == Source.SUBSONIC) subsonic else jellyfin)
        ?.takeIf { it.key == t.account } ?: throw IOException("Reconnect to ${t.source.title} to play this track.")

    fun request(track: Track, cover: Boolean = false): Request {
        val builder = Request.Builder()
        when (track.source) {
            Source.SAAVN -> {
                if (!cover) return saavn.stream(track)
                require(CloudStreamSecurity.isSafeRemoteStreamUrl(track.art, setOf("saavncdn.com")))
                builder.url(track.art)
            }
            Source.YOUTUBE -> {
                if (!cover) return youtube.stream(track.id)
                require(CloudStreamSecurity.isSafeRemoteStreamUrl(track.art, setOf("googleusercontent.com", "ytimg.com", "ggpht.com")))
                builder.url(track.art)
            }
            Source.SUBSONIC -> {
                val api = server(track).nav!!
                builder.url(if (cover) api.getCoverArtUrl(track.art, 400) else api.getStreamUrl(track.id, format = "mp3"))
            }
            Source.JELLYFIN -> {
                val api = server(track).jelly!!
                val id = track.art.takeIf { CloudStreamSecurity.validateJellyfinItemId(it) } ?: track.id
                builder.url(if (cover) api.getImageUrl(id) else api.getStreamUrl(track.id))
                    .header("Authorization", api.getAuthorizationHeader()!!)
            }
            Source.DEVICE -> error("Use content resolver")
        }
        return builder.build()
    }

    fun resolve(track: Track): Pair<Source, Request> {
        if (track.source != Source.YOUTUBE) return track.source to request(track)
        val setting = helper
        val known = if (setting == Helper.OFF) null else foundHelper ?: setting.ifEmpty { null }
        var problem: IOException? = null
        fun viaHelper(base: String) = try { computer.stream(base, track.id) } catch (e: IOException) {
            problem = e
            if (e is HelperOfflineException) foundHelper = null
            null
        }
        known?.let(::viaHelper)?.let { return Source.YOUTUBE to it }
        direct(track)?.let { return Source.YOUTUBE to it }
        return try { Source.SAAVN to saavn.stream(track) } catch (e: IOException) {
            // Most listeners have no helper, so search for one last. A known one may have a new address.
            if (known == null || problem is HelperOfflineException) {
                findHelper()?.let(::viaHelper)?.let { return Source.YOUTUBE to it }
            }
            // The listener can fix their own helper, so report that instead of the fallback.
            problem?.let { throw FinalLookupException(it.message.orEmpty(), e) }
            throw e
        }
    }

    /** Full audio straight from YouTube, or null when it is not offered. */
    private fun direct(track: Track): Request? {
        // Some signed-out player responses only allow the beginning of a track.
        // Check a late byte before committing the decoder to this representation.
        try {
            val stream = youtube.stream(track.id)
            val size = stream.url().queryParameter("clen")?.toLongOrNull()
            val pos = if (size != null && size > 1) size - 1 else 0L
            val check = stream.newBuilder().header("Range", "bytes=$pos-$pos").build()
            val full = http.newCall(check).execute().use { it.code() == 206 }
            if (full) return stream
        } catch (_: IOException) {
            // No direct AAC stream. Let the other sources try.
        }
        return null
    }

    fun lyrics(t: Track): String {
        val text = when (t.source) {
            Source.SUBSONIC -> server(t).nav!!.getLyricsBySongId(t.id).getOrNull()
            Source.JELLYFIN -> server(t).jelly!!.getLyrics(t.id).getOrNull()
            else -> null
        }
        if (!text.isNullOrBlank()) return text
        val url = HttpUrl.get("https://lrclib.net/api/search").newBuilder()
            .addQueryParameter("track_name", t.title).addQueryParameter("artist_name", t.artist).build()
        val request = Request.Builder().url(url).header("User-Agent", "Rhythm/1.0 (Android)").build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Lyrics service is unavailable.")
            val rows = JSONArray(response.body()!!.string())
            (0 until rows.length()).map { rows.getJSONObject(it) }
                .filter { !it.isNull("plainLyrics") }
                .minByOrNull { kotlin.math.abs(it.optInt("duration") * 1000 - t.length) }
                ?.optString("plainLyrics") ?: "No lyrics found for this track."
        }
    }
}
