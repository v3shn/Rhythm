package com.v3shn.rhythm

import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PlaybackTest {
    private val http = OkHttpClient.Builder().followRedirects(false).build()
    private fun fixture(block: (MockWebServer) -> Unit) {
        val server = MockWebServer()
        server.start()
        try { block(server) } finally { server.shutdown() }
    }

    private fun audio(bytes: String, text: String) = MockResponse().setResponseCode(206)
        .setHeader("Content-Range", "bytes $bytes").setHeader("Content-Type", "audio/mp4").setBody(text)

    @Test fun boundedRangesAndSeek() = fixture { server ->
        server.enqueue(audio("2-5/9", "cdef"))
        server.enqueue(audio("6-8/9", "ghi"))
        val request = Request.Builder().url(server.url("/audio")).build()
        RangeStream(http, request, 2, -1, 4).use {
            assertEquals(7L, it.start())
            assertEquals("cdefghi", String(it.readBytes()))
        }
        assertEquals("bytes=2-5", server.takeRequest().getHeader("Range"))
        assertEquals("bytes=6-8", server.takeRequest().getHeader("Range"))
    }

    @Test fun stopAtRequestedLength() = fixture { server ->
        server.enqueue(audio("6-7/9", "gh"))
        val request = Request.Builder().url(server.url("/audio")).build()
        RangeStream(http, request, 6, 2, 4).use {
            assertEquals(2L, it.start())
            assertEquals("gh", String(it.readBytes()))
        }
        assertEquals("bytes=6-7", server.takeRequest().getHeader("Range"))
    }

    @Test fun refusesIncorrectFragment() = fixture { server ->
        server.enqueue(audio("0-3/9", "abcd"))
        val request = Request.Builder().url(server.url("/audio")).build()
        RangeStream(http, request, 2, -1, 4).use {
            assertThrows(IOException::class.java) { it.start() }
        }
    }

    @Test fun remoteUrlRules() {
        val domains = setOf("googlevideo.com")
        assertTrue(CloudStreamSecurity.isSafeRemoteStreamUrl("https://a.googlevideo.com/audio", domains))
        assertFalse(CloudStreamSecurity.isSafeRemoteStreamUrl("http://a.googlevideo.com/audio", domains))
        assertFalse(CloudStreamSecurity.isSafeRemoteStreamUrl("https://notgooglevideo.com/audio", domains))
        assertFalse(CloudStreamSecurity.isSafeRemoteStreamUrl("https://u:p@googlevideo.com/audio", domains))
        assertFalse(CloudStreamSecurity.validateRangeHeader("bytes=0-1,4-6").isValid)
    }

    @Test fun selectsPlayableAudioOnly() {
        val response = JSONObject("""{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[
          {"itag":251,"mimeType":"audio/webm","url":"https://a.googlevideo.com/webm"},
          {"itag":140,"mimeType":"audio/mp4; codecs=mp4a","url":"https://a.googlevideo.com/aac"}]}}""")
        assertEquals("https://a.googlevideo.com/aac", YouTube.audioUrl(response))
        assertThrows(IOException::class.java) {
            YouTube.audioUrl(JSONObject("""{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}"""))
        }
    }

    @Test fun songParsingAndRoundTrip() {
        val renderer = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"abcdefghijk"},"flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Title"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artist • Album • 3:05"}]}}}]}}"""
        val data = JSONObject("""{"contents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[$renderer,$renderer]}}]}}}""")
        val parsed = YouTube.parse(data).single()
        assertEquals("Artist", parsed.artist)
        assertEquals(185000, parsed.length)
        assertEquals(parsed, Track.from(parsed.json()))
    }

    @Test fun avoidsMismatchedRecordings() {
        val t = Track(Source.YOUTUBE, "abc", "Title (From \"Album\")", "Singer, Artist", "Album", 245000, "")
        val alternate = t.copy(source = Source.SAAVN, id = "xyz", title = "Title", artist = "Other, Singer")
        assertTrue(Saavn.matches(t, alternate))
        assertFalse(Saavn.matches(t, alternate.copy(length = 155000)))
        assertFalse(Saavn.matches(t, alternate.copy(title = "Title (Live)")))
        assertFalse(Saavn.matches(t, alternate.copy(artist = "Cover", album = "Unrelated")))
    }

    @Test fun subsonicSearchAndCredentials() = fixture { server ->
        val catalog = Catalog(http)
        server.enqueue(MockResponse().setBody("""{"subsonic-response":{"status":"ok"}}"""))
        server.enqueue(MockResponse().setBody("""{"subsonic-response":{"status":"ok","searchResult3":{"song":[
          {"id":"t_1","title":"Blue","artist":"Sea","duration":38},{"id":"../bad"}]}}}"""))
        catalog.connect(Source.SUBSONIC, server.url("/").toString(), "listener", "sample")
        val ping = server.takeRequest()
        assertEquals("/rest/ping.view", ping.requestUrl!!.encodedPath())
        assertNotNull(ping.requestUrl!!.queryParameter("t"))
        assertNull(ping.requestUrl!!.queryParameter("p"))
        val song = catalog.search(Source.SUBSONIC, "Blue").single()
        assertEquals(38000, song.length)
        assertEquals("Blue", server.takeRequest().requestUrl!!.queryParameter("query"))
        assertEquals("/rest/stream.view", catalog.request(song).url().encodedPath())
        assertFalse(song.json().toString().contains("sample"))
        catalog.disconnect(Source.SUBSONIC)
        assertThrows(IOException::class.java) { catalog.request(song) }
    }

    @Test fun jellyfinAuthSearchAndAudio() = fixture { server ->
        val catalog = Catalog(http)
        server.enqueue(MockResponse().setBody("""{"AccessToken":"sample-token","User":{"Id":"u1"}}"""))
        server.enqueue(MockResponse().setBody("""{"Items":[{"Name":"Dream","Id":"a1","Artists":["One","Two"],"RunTimeTicks":560000000}]}"""))
        catalog.connect(Source.JELLYFIN, server.url("/").toString(), "listener", "sample")
        assertEquals("/Users/AuthenticateByName", server.takeRequest().path)
        val song = catalog.search(Source.JELLYFIN, "Dream").single()
        assertEquals(56000, song.length)
        assertEquals("One, Two", song.artist)
        assertEquals("/Audio/a1/universal", catalog.request(song).url().encodedPath())
        assertTrue(catalog.request(song).header("Authorization")!!.contains("sample-token"))
        assertFalse(song.json().toString().contains("sample-token"))
    }
}
