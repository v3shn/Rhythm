package com.v3shn.rhythm

import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class HelperOfflineException(cause: Throwable) :
    IOException("YouTube helper is not reachable. Check that it is running on your computer.", cause)

/** Full YouTube audio from the yt-dlp helper on the listener's own computer. See tools/ytdlp-helper. */
class Helper(http: OkHttpClient, private val searches: List<() -> Collection<String>> = emptyList()) {
    // The computer may be off. Do not hold up the other sources for long.
    private val http = http.newBuilder().connectTimeout(3, TimeUnit.SECONDS).build()
    private val finder = http.newBuilder().connectTimeout(1, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).build()

    /** Look for a running helper nearby. Takes up to a few seconds when there is none. */
    fun find(): String? {
        for (search in searches) probe(runCatching(search).getOrDefault(emptyList()).distinct())?.let { return it }
        return null
    }

    /** Return the first address where the helper answers. */
    private fun probe(bases: List<String>): String? {
        val answers = LinkedBlockingQueue<String>()
        val calls = bases.map { finder.newCall(Request.Builder().url(it).build()) }
        try {
            calls.forEachIndexed { i, call ->
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) { answers.add("") }
                    override fun onResponse(call: Call, response: Response) {
                        answers.add(if (runCatching { isHelper(response) }.getOrDefault(false)) bases[i] else "")
                    }
                })
            }
            repeat(calls.size) {
                val base = answers.poll(3, TimeUnit.SECONDS) ?: return null
                if (base.isNotEmpty()) return base
            }
            return null
        } finally { calls.forEach { it.cancel() } }
    }

    private fun isHelper(response: Response) = response.use {
        try { JSONObject(it.peekBody(1024).string()).optString("service") == "rhythm-helper" } catch (_: JSONException) { false }
    }

    /** Ask for the first byte, so the helper finds the song before the decoder commits to it. */
    fun stream(base: String, id: String): Request {
        val url = HttpUrl.get(base).newBuilder().addPathSegment("audio").addPathSegment(id).build()
        val request = Request.Builder().url(url).build()
        val code = try {
            http.newCall(request.newBuilder().header("Range", "bytes=0-0").build()).execute().use { it.code() }
        } catch (e: IOException) {
            throw HelperOfflineException(e)
        }
        if (code != 206) throw IOException("YouTube helper could not load this song.")
        return request
    }

    /** Confirm that a typed address is the helper. Returns the address to use, or blank to find it automatically. */
    fun check(input: String): String {
        val base = address(input)
        if (base.isEmpty()) return base
        val found = try { isHelper(http.newCall(Request.Builder().url(base).build()).execute()) } catch (e: IOException) {
            throw IOException("Could not reach the helper. Check the address and your firewall.", e)
        }
        if (!found) throw IOException("That address is not the Rhythm helper.")
        return base
    }

    companion object {
        /** Saved in place of an address when the listener does not want a helper. */
        const val OFF = "off"

        fun address(input: String): String {
            val text = input.trim()
            if (text.isEmpty()) return ""
            val url = HttpUrl.parse(if ("://" in text) text else "http://$text")
            require(url != null && url.query() == null && url.fragment() == null && url.encodedPath() == "/" &&
                url.username().isEmpty() && url.password().isEmpty()) { "Check the helper address." }
            require(url.isHttps || CloudStreamSecurity.isLocalServerHost(url.host())) {
                "Use the helper's address on your own network."
            }
            val port = if (!url.isHttps && url.port() == 80) 8787 else url.port()
            return url.newBuilder().port(port).build().toString().trimEnd('/')
        }
    }
}
