package com.v3shn.rhythm

import android.annotation.SuppressLint
import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/** No source can play this for now. Retrying immediately would only repeat every lookup. */
open class FinalLookupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The lookup service refused more requests for now. */
class LookupLimitException(message: String) : FinalLookupException(message)

/** JioSaavn lookup for direct search and matched playback when YouTube offers no full AAC file. */
class Saavn(private val http: OkHttpClient, api: String = SHARED, private val site: String = SITE,
            private val clock: () -> Long = System::currentTimeMillis) {
    private val streams = object : LinkedHashMap<String, Request>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Request>?) = size > 80
    }
    private class Limit(val until: Long, val message: String)
    // A limit belongs to the service that set it, even if the address changes during a request.
    private class Service(val api: String) { @Volatile var limit: Limit? = null }
    @Volatile private var service = Service(api)
    var api: String
        get() = service.api
        set(value) { service = Service(value) }

    private fun get(path: String, vararg query: Pair<String, String>): JSONObject {
        val target = service
        target.limit?.let { if (clock() < it.until) throw LookupLimitException(it.message) }
        val url = HttpUrl.get("${target.api}/$path").newBuilder()
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        val request = Request.Builder().url(url.build()).header("Accept", "application/json").build()
        return http.newCall(request).execute().use { r ->
            if (r.code() == 429) throw limited(target, r.header("Retry-After"), r.body()?.string().orEmpty())
            if (!r.isSuccessful) throw IOException("JioSaavn lookup returned HTTP ${r.code()}.")
            JSONObject(r.body()!!.string())
        }
    }

    /** Stop calling the service for a while instead of adding to its load. */
    private fun limited(target: Service, retryAfter: String?, body: String): LookupLimitException {
        val now = clock()
        // Cloudflare 1027 means the service spent its daily quota, which resets at midnight UTC.
        val message = if ("1027" in body) {
            val reset = Date((now / DAY + 1) * DAY)
            "JioSaavn lookup is over its daily limit. Try again after ${DateFormat.getTimeInstance(DateFormat.SHORT).format(reset)}."
        } else "JioSaavn lookup is busy. Try again in a few minutes."
        val seconds = (retryAfter?.trim()?.toLongOrNull() ?: 300L).coerceIn(1L, 900L)
        target.limit = Limit(now + seconds * 1000, message)
        return LookupLimitException(message)
    }

    /** Ask JioSaavn itself, so listeners do not share a quota. Skipped when they chose their own service.
     * Its private format can change. Null means the lookup service should be tried instead. */
    private fun ask(call: String, list: String, vararg query: Pair<String, String>): List<Track>? {
        if (service.api != SHARED) return null
        val url = HttpUrl.get(site).newBuilder().addQueryParameter("__call", call).addQueryParameter("_format", "json")
            .addQueryParameter("_marker", "0").addQueryParameter("api_version", "4").addQueryParameter("ctx", "web6dot0")
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        val rows = try {
            http.newCall(Request.Builder().url(url.build()).header("Accept", "application/json").build()).execute().use { r ->
                if (r.isSuccessful) JSONObject(r.body()!!.string()).optJSONArray(list) else null
            }
        } catch (_: IOException) { null } catch (_: JSONException) { null }
        if (rows == null) return null
        val songs = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.filter { song ->
            // Other codes mark songs that JioSaavn does not offer to signed-out listeners.
            song.optJSONObject("more_info")?.optJSONObject("rights")?.optString("code", "0") ?: "0" == "0"
        }
        val tracks = songs.mapNotNull(::decodeSite)
        return if (tracks.isEmpty() && songs.isNotEmpty()) null else tracks
    }

    private fun decodeSite(song: JSONObject): Track? {
        val id = song.optString("id")
        val info = song.optJSONObject("more_info") ?: return null
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,100}"))) return null
        val audio = audioUrl(info.optString("encrypted_media_url")) ?: return null
        synchronized(streams) { streams[id] = Request.Builder().url(audio).build() }
        val artists = info.optJSONObject("artistMap")?.optJSONArray("primary_artists") ?: JSONArray()
        val artist = (0 until artists.length()).mapNotNull { artists.optJSONObject(it)?.optString("name") }.joinToString(", ")
        val art = song.optString("image").replace(Regex("^http:"), "https:").replace("150x150", "500x500")
            .takeIf { CloudStreamSecurity.isSafeRemoteStreamUrl(it, setOf("saavncdn.com")) }.orEmpty()
        return Track(Source.SAAVN, id, clean(song.optString("title")), clean(artist),
            clean(info.optString("album")), info.optInt("duration") * 1000, art)
    }

    private fun decode(song: JSONObject): Track? {
        val id = song.optString("id")
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,100}"))) return null
        val audio = files(song.optJSONArray("downloadUrl"), listOf("160kbps", "96kbps", "320kbps", "48kbps"))
        if (audio == null) return null
        synchronized(streams) { streams[id] = Request.Builder().url(audio).build() }
        val artists = song.optJSONObject("artists")?.optJSONArray("primary") ?: JSONArray()
        val artist = (0 until artists.length()).joinToString(", ") { artists.getJSONObject(it).optString("name") }
        val art = files(song.optJSONArray("image"), listOf("500x500", "150x150", "50x50")).orEmpty()
        return Track(Source.SAAVN, id, clean(song.optString("name")), clean(artist),
            clean(song.optJSONObject("album")?.optString("name").orEmpty()), song.optInt("duration") * 1000, art)
    }

    private fun files(items: JSONArray?, preferred: List<String>): String? {
        if (items == null) return null
        val options = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
        for (quality in preferred) {
            val link = options.firstOrNull { it.optString("quality") == quality }?.optString("url") ?: continue
            if (CloudStreamSecurity.isSafeRemoteStreamUrl(link, setOf("saavncdn.com"))) return link
        }
        return null
    }

    fun search(query: String): List<Track> {
        ask("search.getResults", "results", "q" to query, "p" to "1", "n" to "25")?.let { return it }
        val data = get("search/songs", "query" to query, "limit" to "25")
            .optJSONObject("data")?.optJSONArray("results") ?: return emptyList()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it)?.let(::decode) }
    }

    fun stream(track: Track): Request {
        val t = if (track.source == Source.SAAVN) track else {
            val title = track.title.substringBefore(" (From").substringBefore(" [From")
            val artist = track.artist.substringBefore(",").substringBefore(" & ")
            search("$title $artist").firstOrNull { matches(track, it) }
                ?: search(title).firstOrNull { matches(track, it) }
                ?: throw FinalLookupException("No full audio match available. Try searching JioSaavn.")
        }
        synchronized(streams) { streams[t.id] }?.let { return it }
        require(t.id.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        if (ask("song.getDetails", "songs", "pids" to t.id) == null) {
            val item = get("songs/${t.id}").optJSONArray("data")?.optJSONObject(0)
            if (item != null && item.optString("id") == t.id) decode(item)
        }
        return synchronized(streams) { streams[t.id] } ?: throw IOException("No playable audio found.")
    }

    companion object {
        /** The default: ask JioSaavn directly, with this shared service as the backup. */
        const val SHARED = "https://saavn.sumit.co/api"
        private const val SITE = "https://www.jiosaavn.com/api.php"
        private const val DAY = 86_400_000L

        /** Read the audio address in a JioSaavn song, the same way jiosaavn-api does. */
        @SuppressLint("GetInstance")
        fun audioUrl(encoded: String): String? {
            val bytes = ByteString.decodeBase64(encoded)?.toByteArray() ?: return null
            val link = try {
                val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec("38346591".toByteArray(), "DES"))
                String(cipher.doFinal(bytes))
            } catch (_: GeneralSecurityException) { return null }
            return link.replace(Regex("^http:"), "https:").replace(Regex("_96(\\.[a-z0-9]+)$"), "_160$1")
                .takeIf { CloudStreamSecurity.isSafeRemoteStreamUrl(it, setOf("saavncdn.com")) }
        }

        /** Normalize a typed service address. Blank means the default. */
        fun address(input: String): String {
            val text = input.trim()
            if (text.isEmpty()) return SHARED
            val url = HttpUrl.parse(if ("://" in text) text else "https://$text")
            require(url != null && url.query() == null && url.fragment() == null &&
                url.username().isEmpty() && url.password().isEmpty()) { "Check the service address." }
            require(url.isHttps || CloudStreamSecurity.isLocalServerHost(url.host())) {
                "HTTPS is required unless the service is on your own network."
            }
            val base = url.toString().trimEnd('/')
            return if (url.encodedPath().trimEnd('/').endsWith("/api")) base else "$base/api"
        }

        /** Run one search to confirm a typed address works. Returns the address to use. */
        fun check(http: OkHttpClient, input: String): String {
            val api = address(input)
            if (api == SHARED) return api
            val songs = try { Saavn(http, api).search("Arijit Singh") } catch (e: JSONException) {
                throw IOException("That address is not a JioSaavn lookup service.", e)
            }
            if (songs.isEmpty()) throw IOException("That service returned no playable songs.")
            return api
        }

        private fun clean(s: String) = s.replace("&amp;", "&").replace("&#039;", "'")
            .replace("&#39;", "'").replace("&quot;", "\"").replace("&nbsp;", " ").trim()

        private fun norm(s: String) = clean(s).lowercase(Locale.ROOT)
            .replace(Regex("""\s*[\[(]from\b.*"""), "").replace(Regex("""[^\p{L}\p{N}]"""), "")

        fun matches(t: Track, candidate: Track): Boolean {
            if (t.length <= 0 || abs(t.length - candidate.length) > 5000) return false
            if (norm(t.title).isEmpty() || norm(t.title) != norm(candidate.title)) return false
            val artists = t.artist.split(",", " & ", " feat. ").map(::norm).filter { it.isNotEmpty() }
            return candidate.artist.split(",", " & ").any { norm(it) in artists } ||
                (t.album.isNotBlank() && norm(t.album) == norm(candidate.album))
        }
    }
}
