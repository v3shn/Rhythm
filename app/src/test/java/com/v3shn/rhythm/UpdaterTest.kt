package com.v3shn.rhythm

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class UpdaterTest {
    private val http = OkHttpClient.Builder().followRedirects(false).build()
    private val apk = ByteArray(50000) { (it * 31).toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    private fun fixture(block: (MockWebServer, Updater) -> Unit) {
        val server = MockWebServer()
        server.start()
        val base = server.url("/latest/download/").toString()
        try { block(server, Updater(http, base, 1) { it.startsWith(server.url("/").toString()) }) } finally { server.shutdown() }
    }

    private fun info(file: String = "Rhythm.apk", hash: String = sum, size: Int = apk.size) =
        MockResponse().setBody("""{"code":9,"name":"1.7.0","file":"$file","size":$size,"sha256":"$hash","notes":"Fixes"}""")
    private fun file(bytes: ByteArray) = MockResponse().setBody(okio.Buffer().write(bytes))
    private fun move(to: String) = MockResponse().setResponseCode(302).setHeader("Location", to)

    @Test fun findsLatestThroughRedirects() = fixture { server, updater ->
        server.enqueue(move("/v1.7.0/update.json"))
        server.enqueue(move(server.url("/assets/1?signature=x").toString()))
        server.enqueue(info())
        val update = updater.latest()!!
        assertEquals(9, update.code)
        assertEquals("1.7.0", update.name)
        assertEquals("Fixes", update.notes)
        assertEquals("/latest/download/update.json", server.takeRequest().path)
        assertEquals("/v1.7.0/update.json", server.takeRequest().path)
        assertEquals("/assets/1?signature=x", server.takeRequest().path)
    }

    @Test fun releaseWithoutUpdateInformationIsNotAnError() = fixture { server, updater ->
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(updater.latest())
    }

    @Test fun refusesRedirectToAnotherHost() = fixture { server, updater ->
        server.enqueue(move("https://example.com/update.json"))
        assertThrows(IOException::class.java) { updater.latest() }
        assertEquals(1, server.requestCount)
    }

    @Test fun onlyGitHubIsTrustedByDefault() = fixture { server, _ ->
        val real = Updater(http, server.url("/").toString(), 1)
        for (bad in listOf("http://github.com/a", "https://github.com.example.com/a", "https://notgithub.com/a", server.url("/a").toString())) {
            server.enqueue(move(bad))
            assertThrows(bad, IOException::class.java) { real.latest() }
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun refusesUnsafeOrDamagedInformation() = fixture { server, updater ->
        for (bad in listOf(info(file = "../other.apk"), info(file = "a.exe"), info(hash = "12"), info(size = 0),
            MockResponse().setBody("<html>"), MockResponse().setBody("{}"), MockResponse().setResponseCode(500))) {
            server.enqueue(bad)
            assertThrows(IOException::class.java) { updater.latest() }
        }
    }

    @Test fun savesOnlyACompleteCorrectFile() = fixture { server, updater ->
        val folder = File.createTempFile("rhythm", "").apply { delete(); mkdir() }
        val target = File(folder, "update.apk")
        try {
            val update = Update(9, "1.7.0", "Rhythm.apk", apk.size.toLong(), sum, "")
            val changed = apk.copyOf().also { it[400] = 0 }
            for (bad in listOf(file(changed), file(apk.copyOf(4000)), file(apk + 1), MockResponse().setResponseCode(404))) {
                server.enqueue(bad)
                assertThrows(IOException::class.java) { updater.download(update, target) {} }
                assertEquals(0, folder.list()!!.size)
            }
            server.enqueue(move("/files/Rhythm.apk"))
            server.enqueue(file(apk))
            val steps = ArrayList<Int>()
            updater.download(update, target) { steps += it }
            assertArrayEquals(apk, target.readBytes())
            assertEquals(listOf("update.apk"), folder.list()!!.toList())
            assertEquals(100, steps.last())
            assertEquals(steps.sorted().distinct(), steps)
        } finally { folder.deleteRecursively() }
    }

    /** Cut the connection in the middle of the first [cuts] answers. */
    private fun MockWebServer.cutting(cuts: Int, ranges: Boolean, asked: MutableList<Int>) {
        setDispatcher(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val start = request.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                asked += start
                val answer = if (ranges && start > 0) file(apk.copyOfRange(start, apk.size)).setResponseCode(206) else file(apk)
                return if (asked.size <= cuts) answer.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) else answer
            }
        })
    }

    @Test fun continuesAfterLostConnection() {
        for (ranges in listOf(true, false)) fixture { server, updater ->
            val target = File.createTempFile("rhythm", ".apk")
            val asked = ArrayList<Int>()
            server.cutting(2, ranges, asked)
            val update = Update(9, "1.7.0", "Rhythm.apk", apk.size.toLong(), sum, "")
            try {
                updater.download(update, target) {}
                assertArrayEquals(apk, target.readBytes())
                assertEquals(3, asked.size)
                assertTrue("$asked", asked[1] > 0 && asked[2] >= asked[1])
                updater.download(update, target) {}
                assertEquals("A finished file is used again", 3, asked.size)
            } finally { target.delete() }
        }
    }

    @Test fun givesUpWithoutNetwork() = fixture { server, updater ->
        val target = File.createTempFile("rhythm", ".apk").apply { delete() }
        server.shutdown()
        val e = assertThrows(IOException::class.java) {
            updater.download(Update(9, "1.7.0", "Rhythm.apk", apk.size.toLong(), sum, ""), target) {}
        }
        assertTrue(e.message!!.startsWith("The download stopped."))
        assertFalse(target.exists() || File(target.path + ".part").exists())
    }
    @Test fun reportsHideLinks() {
        assertEquals("Failed at [link] twice [link]", hideLinks("Failed at https://a.example/b?key=1 twice http://192.168.1.3:8787/x"))
    }
}
