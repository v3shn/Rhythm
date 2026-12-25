package com.v3shn.rhythm

import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/** A sequential view of finite byte ranges. Keep at most one response open.
 * Never join fragments with a gap, a repeated offset or a different representation length. */
internal class RangeStream(
    private val client: OkHttpClient,
    private var request: Request,
    private var offset: Long,
    private val requested: Long,
    private val chunkSize: Long = 512 * 1024
) : InputStream() {
    private var response: Response? = null
    private var input: InputStream? = null
    private var total = -1L
    private var end = if (requested < 0) Long.MAX_VALUE else offset + requested
    private var chunkEnd = offset
    private var closed = false
    private val contentRange = Regex("bytes (\\d+)-(\\d+)/(\\d+)")

    fun start(): Long {
        fetch()
        return end - offset
    }

    private fun fetch() {
        response?.close()
        val last = minOf(offset + chunkSize, end) - 1
        val range = CloudStreamSecurity.validateRangeHeader("bytes=$offset-$last")
        if (!range.isValid) throw IOException("Invalid audio range.")
        var redirects = 0
        while (true) {
            val req = request.newBuilder().header("Range", range.normalizedHeader!!)
                .header("Accept-Encoding", "identity").build()
            val res = client.newCall(req).execute()
            response = res
            try {
                if (res.isRedirect && redirects++ < 3) {
                    val location = res.header("Location").orEmpty()
                    if (!CloudStreamSecurity.isSafeRemoteStreamUrl(location, setOf("googlevideo.com"))) throw IOException("Invalid audio host.")
                    request = request.newBuilder().url(location).build()
                    res.close()
                    continue
                }
                if (res.code() != 206) throw IOException("Audio server returned HTTP ${res.code()}.")
                val parts = contentRange.matchEntire(res.header("Content-Range").orEmpty())?.groupValues
                    ?: throw IOException("Missing audio range.")
                val length = parts[3].toLongOrNull() ?: -1
                val received = parts[2].toLongOrNull() ?: -1
                if (parts[1].toLongOrNull() != offset || received !in offset..last || received >= length ||
                    length > CloudStreamSecurity.MAX_STREAM_CONTENT_LENGTH_BYTES || (total >= 0 && total != length) ||
                    !CloudStreamSecurity.isSupportedAudioContentType(res.header("Content-Type"))) {
                    throw IOException("Invalid audio fragment.")
                }
                total = length
                end = minOf(end, total)
                chunkEnd = received + 1
                input = res.body()?.byteStream() ?: throw IOException("Missing audio.")
                return
            } catch (e: Exception) {
                res.close()
                throw e
            }
        }
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (closed) throw IOException("Source closed")
        if (len == 0) return 0
        if (offset >= end) return -1
        if (offset >= chunkEnd) fetch()
        val n = input!!.read(b, off, minOf(len.toLong(), chunkEnd - offset).toInt())
        if (n < 0) throw IOException("Audio fragment ended early.")
        offset += n
        return n
    }

    override fun read(): Int {
        val byte = ByteArray(1)
        return if (read(byte) == -1) -1 else byte[0].toInt() and 255
    }

    override fun close() {
        closed = true
        response?.close()
        response = null
        input = null
    }
}
