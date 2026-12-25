package com.v3shn.rhythm

import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Public, signed-out InnerTube requests. Use only direct AAC URLs returned by the player. */
class YouTube(private val http: OkHttpClient) {
    private val musicAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
    private val playerAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"

    private fun call(search: Boolean, value: String): JSONObject {
        val client = JSONObject().put("hl", "en").put("gl", "IN")
        val query = JSONObject().put("context", JSONObject().put("client", client))
        val endpoint = if (search) {
            client.put("clientName", "WEB_REMIX").put("clientVersion", "1.20261213.16.00")
            query.put("query", value).put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
            "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
        } else {
            client.put("clientName", "ANDROID").put("clientVersion", "20.10.38").put("androidSdkVersion", 34)
            query.put("videoId", value)
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        }
        val req = Request.Builder().url(endpoint).header("User-Agent", if (search) musicAgent else playerAgent)
            .post(RequestBody.create(MediaType.parse("application/json"), query.toString())).build()
        return http.newCall(req).execute().use {
            if (!it.isSuccessful) throw IOException("YouTube Music returned HTTP ${it.code()}.")
            JSONObject(it.body()!!.string())
        }
    }

    fun search(value: String) = parse(call(true, value))
    fun stream(id: String): Request {
        val url = audioUrl(call(false, id))
        return Request.Builder().url(url).header("User-Agent", playerAgent).build()
    }

    companion object {
        private fun JSONObject.path(vararg keys: String): JSONObject? {
            var next = this
            for (k in keys) next = next.optJSONObject(k) ?: return null
            return next
        }

        fun parse(root: JSONObject): List<Track> {
            val content = root.path("contents", "tabbedSearchResultsRenderer")?.optJSONArray("tabs")
                ?.optJSONObject(0)?.path("tabRenderer", "content") ?: root.optJSONObject("contents")
            val sections = content?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
                ?: throw IOException("YouTube Music did not return a song list. Try again.")
            val results = ArrayList<Track>()
            for (i in 0 until sections.length()) {
                val songs = sections.optJSONObject(i)?.optJSONObject("musicShelfRenderer")?.optJSONArray("contents") ?: continue
                for (n in 0 until songs.length()) {
                    val item = songs.optJSONObject(n)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                    val id = item.optJSONObject("playlistItemData")?.optString("videoId") ?: continue
                    if (!id.matches(Regex("[a-zA-Z0-9_-]{11}"))) continue
                    fun column(index: Int): String {
                        val runs = item.optJSONArray("flexColumns")?.optJSONObject(index)
                            ?.path("musicResponsiveListItemFlexColumnRenderer", "text")?.optJSONArray("runs") ?: return ""
                        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text") ?: "" }
                    }
                    val title = column(0)
                    if (title.isBlank()) continue
                    val details = column(1).split(" • ")
                    val seconds = details.last().split(':').mapNotNull { it.toIntOrNull() }.fold(0) { a, b -> a * 60 + b }
                    val thumbs = item.path("thumbnail", "musicThumbnailRenderer", "thumbnail")?.optJSONArray("thumbnails")
                    val url = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                        .replace(Regex("=w\\d+-h\\d+"), "=w360-h360")
                    results.add(Track(Source.YOUTUBE, id, title, details.first(), if (details.size > 2) details[1] else "",
                        seconds * 1000, url))
                }
            }
            return results.distinctBy { it.id }
        }

        fun audioUrl(response: JSONObject): String {
            val status = response.optJSONObject("playabilityStatus")
            if (status?.optString("status") != "OK") throw IOException(
                status?.optString("reason")?.takeIf { it.isNotBlank() } ?: "This track is unavailable.")
            val formats = response.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: JSONArray()
            return (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }
                .filter { it.optString("mimeType").startsWith("audio/mp4") && it.optString("mimeType").contains("mp4a") }
                .filter { CloudStreamSecurity.isSafeRemoteStreamUrl(it.optString("url"), setOf("googlevideo.com")) }
                .maxByOrNull { if (it.optInt("itag") == 140) Int.MAX_VALUE else it.optInt("bitrate") }
                ?.getString("url") ?: throw IOException("No compatible AAC stream for this track.")
        }
    }
}
