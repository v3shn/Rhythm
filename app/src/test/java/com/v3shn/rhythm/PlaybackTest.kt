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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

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

    @Test fun pausesLookupsWhenQuotaIsSpent() = fixture { server ->
        var now = 1_000_000L
        val saavn = Saavn(http, server.url("/api").toString()) { now }
        server.enqueue(MockResponse().setResponseCode(429).setBody("error code: 1027"))
        val first = assertThrows(LookupLimitException::class.java) { saavn.search("Blue") }
        assertTrue(first.message!!.contains("daily limit"))
        assertTrue(first.message!!.length <= 140)
        val second = assertThrows(LookupLimitException::class.java) { saavn.search("Blue") }
        assertEquals(first.message, second.message)
        assertEquals(1, server.requestCount)
        now += 300_000L
        server.enqueue(MockResponse().setBody("""{"data":{"results":[]}}"""))
        assertTrue(saavn.search("Blue").isEmpty())
        assertEquals(2, server.requestCount)
    }

    @Test fun honorsRetryAfter() = fixture { server ->
        var now = 1_000_000L
        val saavn = Saavn(http, server.url("/api").toString()) { now }
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "20"))
        val busy = assertThrows(LookupLimitException::class.java) { saavn.search("Blue") }
        assertFalse(busy.message!!.contains("daily limit"))
        now += 19_000L
        assertThrows(LookupLimitException::class.java) { saavn.search("Blue") }
        assertEquals(1, server.requestCount)
        now += 1_000L
        server.enqueue(MockResponse().setBody("""{"data":{"results":[]}}"""))
        assertTrue(saavn.search("Blue").isEmpty())
    }

    private val lookupSong = """{"data":{"results":[{"id":"s1","name":"Blue","duration":38,
        "artists":{"primary":[{"name":"Sea"}]},"album":{"name":"Deep"},
        "downloadUrl":[{"quality":"160kbps","url":"https://aac.saavncdn.com/1/blue_160.mp4"}]}]}}"""

    @Test fun lookupAddressRules() {
        assertEquals(Saavn.SHARED, Saavn.address("  "))
        assertEquals("https://my.example.com/api", Saavn.address("my.example.com"))
        assertEquals("https://my.example.com/api", Saavn.address(" https://my.example.com/api/ "))
        assertEquals("https://my.example.com/music/api", Saavn.address("https://my.example.com/music/"))
        assertEquals("http://192.168.1.5:3000/api", Saavn.address("http://192.168.1.5:3000"))
        assertEquals("http://api/api", Saavn.address("http://api"))
        for (bad in listOf("http://my.example.com", "https://u:p@my.example.com", "https://my.example.com/?a=1",
            "ftp://my.example.com", "not an address")) {
            assertThrows(bad, IllegalArgumentException::class.java) { Saavn.address(bad) }
        }
    }

    @Test fun checksLookupServiceBeforeUse() = fixture { server ->
        val catalog = Catalog(http)
        val typed = server.url("/").toString()
        server.enqueue(MockResponse().setBody(lookupSong))
        val address = catalog.checkLookup(typed)
        assertEquals(server.url("/api").toString(), address)
        assertEquals("/api/search/songs", server.takeRequest().requestUrl!!.encodedPath())
        assertEquals(Saavn.SHARED, catalog.lookup)
        server.enqueue(MockResponse().setBody("<html>Welcome</html>"))
        assertThrows(IOException::class.java) { catalog.checkLookup(typed) }
        server.enqueue(MockResponse().setBody("""{"data":{"results":[]}}"""))
        assertThrows(IOException::class.java) { catalog.checkLookup(typed) }
        server.enqueue(MockResponse().setResponseCode(404))
        assertThrows(IOException::class.java) { catalog.checkLookup(typed) }
        assertEquals(Saavn.SHARED, catalog.checkLookup(""))
        assertEquals(4, server.requestCount)
    }

    @Test fun newLookupServiceIgnoresOldLimit() = fixture { old -> fixture { own ->
        val catalog = Catalog(http, old.url("/api").toString())
        old.enqueue(MockResponse().setResponseCode(429).setBody("error code: 1027"))
        assertThrows(LookupLimitException::class.java) { catalog.search(Source.SAAVN, "Blue") }
        catalog.lookup = own.url("/api").toString()
        own.enqueue(MockResponse().setBody(lookupSong))
        val song = catalog.search(Source.SAAVN, "Blue").single()
        assertEquals("Sea", song.artist)
        assertEquals("aac.saavncdn.com", catalog.request(song).url().host())
        assertEquals(1, old.requestCount)
        assertEquals(1, own.requestCount)
    } }

    // Only the local test servers answer. Public services look offline.
    private val offline = http.newBuilder().addInterceptor { chain ->
        if (!CloudStreamSecurity.isLocalServerHost(chain.request().url().host())) throw IOException("Offline")
        chain.proceed(chain.request())
    }.build()
    private val blue = Track(Source.YOUTUBE, "abcdefghijk", "Blue", "Sea", "Deep", 38000, "")

    @Test fun helperAddressRules() {
        assertEquals("", Helper.address(" "))
        assertEquals("http://192.168.1.5:8787", Helper.address("192.168.1.5"))
        assertEquals("http://192.168.1.5:9000", Helper.address("http://192.168.1.5:9000/"))
        for (bad in listOf("http://example.com:8787", "http://u:p@192.168.1.5", "http://192.168.1.5/audio", "not an address")) {
            assertThrows(bad, IllegalArgumentException::class.java) { Helper.address(bad) }
        }
    }

    @Test fun checksHelperBeforeUse() = fixture { server ->
        val catalog = Catalog(offline)
        val typed = server.url("/").toString()
        server.enqueue(MockResponse().setBody("""{"service":"rhythm-helper"}"""))
        assertEquals(typed.trimEnd('/'), catalog.checkHelper(typed))
        server.enqueue(MockResponse().setBody("<html>Router</html>"))
        assertThrows(IOException::class.java) { catalog.checkHelper(typed) }
        assertEquals("", catalog.helper)
    }

    @Test fun playsYouTubeThroughHelper() = fixture { server ->
        val catalog = Catalog(offline, helper = server.url("/").toString().trimEnd('/'))
        server.enqueue(audio("0-0/9", "a"))
        val (source, request) = catalog.resolve(blue)
        assertEquals(Source.YOUTUBE, source)
        assertEquals("/audio/abcdefghijk", request.url().encodedPath())
        assertEquals("bytes=0-0", server.takeRequest().getHeader("Range"))
        server.enqueue(audio("0-3/9", "abcd"))
        server.enqueue(audio("4-7/9", "efgh"))
        server.enqueue(audio("8-8/9", "i"))
        RangeStream(offline, request, 0, -1, 4).use {
            assertEquals(9L, it.start())
            assertEquals("abcdefghi", String(it.readBytes()))
        }
    }

    @Test fun fallsBackWhenHelperFails() = fixture { helper -> fixture { lookup ->
        val catalog = Catalog(offline, lookup.url("/api").toString(), helper.url("/").toString().trimEnd('/'))
        helper.enqueue(MockResponse().setResponseCode(502))
        lookup.enqueue(MockResponse().setBody(lookupSong))
        assertEquals(Source.SAAVN, catalog.resolve(blue).first)
        helper.enqueue(MockResponse().setResponseCode(502))
        lookup.enqueue(MockResponse().setResponseCode(429).setBody("error code: 1027"))
        val failure = assertThrows(FinalLookupException::class.java) { catalog.resolve(blue) }
        assertEquals("YouTube helper could not load this song.", failure.message)
        assertTrue(failure.cause is LookupLimitException)
    } }

    private fun MockWebServer.base() = url("/").toString().trimEnd('/')
    private val hello = """{"service":"rhythm-helper"}"""

    @Test fun findsHelperWhenPlaying() = fixture { router -> fixture { helper ->
        val catalog = Catalog(offline, searches = listOf({ error("No network") }, { listOf(router.base(), helper.base()) }))
        router.enqueue(MockResponse().setBody("<html>Router</html>"))
        helper.enqueue(MockResponse().setBody(hello))
        helper.enqueue(audio("0-0/9", "a"))
        val (source, request) = catalog.resolve(blue)
        assertEquals(Source.YOUTUBE, source)
        assertEquals(helper.port, request.url().port())
        assertEquals(helper.base(), catalog.foundHelper)
        // The next song goes straight to it.
        helper.enqueue(audio("0-0/9", "a"))
        catalog.resolve(blue)
        assertEquals(1, router.requestCount)
        assertEquals(3, helper.requestCount)
    } }

    @Test fun findsHelperAfterItMoves() = fixture { helper ->
        val gone = MockWebServer().apply { start() }
        val old = gone.base()
        gone.shutdown()
        val catalog = Catalog(offline, helper = old, searches = listOf({ listOf(helper.base()) }))
        helper.enqueue(MockResponse().setBody(hello))
        helper.enqueue(audio("0-0/9", "a"))
        assertEquals(helper.port, catalog.resolve(blue).second.url().port())
    }

    @Test fun neverSearchesWhenHelperIsOff() = fixture { lookup ->
        var searched = 0
        val searches = listOf({ searched++; emptyList<String>() })
        val lookupUrl = lookup.url("/api").toString()
        lookup.enqueue(MockResponse().setBody(lookupSong))
        assertEquals(Source.SAAVN, Catalog(offline, lookupUrl, Helper.OFF, searches).resolve(blue).first)
        // Without a helper, a song that JioSaavn has must not wait for a network search.
        lookup.enqueue(MockResponse().setBody(lookupSong))
        assertEquals(Source.SAAVN, Catalog(offline, lookupUrl, "", searches).resolve(blue).first)
        assertEquals(0, searched)
        lookup.enqueue(MockResponse().setResponseCode(429).setBody("error code: 1027"))
        val failure = assertThrows(LookupLimitException::class.java) { Catalog(offline, lookupUrl, "", searches).resolve(blue) }
        assertEquals(1, searched)
        assertTrue(failure.message!!.contains("daily limit"))
    }

    private val media = "ID2ieOjCrwfgWvL5sXl4B1ImC5QfbsDylURu8+5LiRwyiCb/173VUQAY1XpTDNOZAyD4YD75j/47eKtE/T/Xnxw7tS9a8Gtq"
    private fun siteSong(id: String, code: String = "0", audio: String = media) = """{"id":"$id","title":"Blue &quot;Sea&quot;",
        "image":"http://c.saavncdn.com/1/blue-150x150.jpg","more_info":{"album":"Deep","duration":"38","encrypted_media_url":"$audio",
        "rights":{"code":"$code"},"artistMap":{"primary_artists":[{"name":"Sea"},{"name":"Sky"}]}}}"""

    @Test fun readsJioSaavnAudioAddress() {
        assertEquals("https://aac.saavncdn.com/195/5a1cd32f0518a82d56c51b2d48709764_160.mp4", Saavn.audioUrl(media))
        for (bad in listOf("", "null", "%%%", "AAAA", media.reversed())) assertNull(bad, Saavn.audioUrl(bad))
    }

    @Test fun asksJioSaavnDirectly() = fixture { site ->
        val saavn = Saavn(offline, site = site.url("/api.php").toString())
        site.enqueue(MockResponse().setBody("""{"results":[${siteSong("s1")},${siteSong("s2", code = "3")}]}"""))
        val song = saavn.search("Blue").single()
        assertEquals("Blue \"Sea\"", song.title)
        assertEquals("Sea, Sky", song.artist)
        assertEquals(38000, song.length)
        assertEquals("https://c.saavncdn.com/1/blue-500x500.jpg", song.art)
        assertEquals("Blue", site.takeRequest().requestUrl!!.queryParameter("q"))
        assertEquals("aac.saavncdn.com", saavn.stream(song).url().host())
        assertEquals(1, site.requestCount)
        // A saved song is looked up again after a restart.
        site.enqueue(MockResponse().setBody("""{"songs":[${siteSong("s1")}]}"""))
        assertEquals("aac.saavncdn.com", Saavn(offline, site = site.url("/api.php").toString()).stream(song).url().host())
        assertEquals("s1", site.takeRequest().requestUrl!!.queryParameter("pids"))
        site.enqueue(MockResponse().setBody("""{"results":[]}"""))
        assertTrue(saavn.search("Nothing").isEmpty())
    }

    @Test fun triesSharedServiceWhenJioSaavnChanges() = fixture { site ->
        val shared = ArrayList<String>()
        val client = http.newBuilder().addInterceptor { chain ->
            val url = chain.request().url()
            if (url.host() != "saavn.sumit.co") chain.proceed(chain.request()) else {
                shared += url.encodedPath()
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                    .body(okhttp3.ResponseBody.create(null, lookupSong)).build()
            }
        }.build()
        val saavn = Saavn(client, site = site.url("/api.php").toString())
        site.enqueue(MockResponse().setResponseCode(403))
        site.enqueue(MockResponse().setBody("<html>Moved</html>"))
        site.enqueue(MockResponse().setBody("""{"results":[${siteSong("s1", audio = "changed")}]}"""))
        repeat(3) { assertEquals("Blue", saavn.search("Blue").single().title) }
        assertEquals(List(3) { "/api/search/songs" }, shared)
    }

    @Test fun networkSearchFindsReplies() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val socket = DatagramSocket(0, loopback)
        val responder = Thread {
            val packet = DatagramPacket(ByteArray(64), 64)
            socket.receive(packet)
            if (String(packet.data, 0, packet.length) == "rhythm-helper?") {
                for (text in listOf("something else", "rhythm-helper 8799")) {
                    socket.send(DatagramPacket(text.toByteArray(), text.length, packet.address, packet.port))
                }
            }
        }.apply { start() }
        try {
            assertEquals(listOf("http://127.0.0.1:8799"), Nearby.shout(listOf(loopback), socket.localPort).toList())
        } finally { socket.close(); responder.join(2000) }
        assertTrue(Nearby.shout(emptyList()).isEmpty())
    }

    @Test fun firstHostOfSubnet() {
        fun first(ip: String, prefix: Int) = Nearby.first(InetAddress.getByName(ip), prefix)?.hostAddress
        assertEquals("172.27.112.1", first("172.27.125.67", 20))
        assertEquals("192.168.1.1", first("192.168.1.3", 24))
        assertNull(first("192.168.1.1", 24))
        assertNull(first("192.168.1.3", 32))
        assertNull(first("fe80::1", 64))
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
