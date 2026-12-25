package com.v3shn.rhythm

import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

/** JioSaavn lookup for direct search and matched playback when YouTube offers no full AAC file. */
class Saavn(private val http: OkHttpClient) {
    private val api = "https://saavn.sumit.co/api"
    private val streams = object : LinkedHashMap<String, Request>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Request>?) = size > 80
    }

    private fun get(url: HttpUrl): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        return http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("JioSaavn lookup returned HTTP ${r.code()}.")
            JSONObject(r.body()!!.string())
        }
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
        val url = HttpUrl.get("$api/search/songs").newBuilder()
            .addQueryParameter("query", query).addQueryParameter("limit", "25").build()
        val data = get(url).optJSONObject("data")?.optJSONArray("results") ?: return emptyList()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it)?.let(::decode) }
    }

    fun stream(track: Track): Request {
        val t = if (track.source == Source.SAAVN) track else {
            val title = track.title.substringBefore(" (From").substringBefore(" [From")
            val artist = track.artist.substringBefore(",").substringBefore(" & ")
            search("$title $artist").firstOrNull { matches(track, it) }
                ?: search(title).firstOrNull { matches(track, it) }
                ?: throw IOException("No full audio match available. Try searching JioSaavn.")
        }
        synchronized(streams) { streams[t.id] }?.let { return it }
        require(t.id.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        val item = get(HttpUrl.get("$api/songs/${t.id}")).optJSONArray("data")?.optJSONObject(0)
        if (item != null && item.optString("id") == t.id) decode(item)
        return synchronized(streams) { streams[t.id] } ?: throw IOException("No playable audio found.")
    }

    companion object {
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
