package com.v3shn.rhythm

import android.net.Uri
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.upstream.BaseDataSource
import com.google.android.exoplayer2.upstream.DataSpec
import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.*
import java.io.IOException
import java.io.InputStream

/** Replaces the Ktor loopback proxy. ExoPlayer reads authenticated bytes on its loader thread. */
class AudioSource(private val app: Rhythm, private val resolve: () -> Pair<Source, Request>) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var response: Response? = null
    private var stream: InputStream? = null
    private var remaining = C.LENGTH_UNSET.toLong()

    override fun getUri() = uri

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        try {
            val (provider, base) = resolve()
            if (provider == Source.YOUTUBE) {
                val ranges = RangeStream(app.http, base, spec.position, spec.length)
                stream = ranges
                remaining = ranges.start()
                uri = spec.uri
                transferStarted(spec)
                return remaining
            }
            val end = if (spec.length == C.LENGTH_UNSET.toLong()) "" else (spec.position + spec.length - 1).toString()
            val range = CloudStreamSecurity.validateRangeHeader("bytes=${spec.position}-$end")
            if (!range.isValid) throw IOException("Invalid audio range")
            val req = base.newBuilder().header("Accept-Encoding", "identity")
            if (provider == Source.SAAVN || spec.position != 0L || end.isNotEmpty()) {
                req.header("Range", range.normalizedHeader!!)
            }
            val res = app.http.newCall(req.build()).execute()
            response = res
            if (!res.isSuccessful) throw IOException("Audio server returned HTTP ${res.code()}.")
            if (!CloudStreamSecurity.isSupportedAudioContentType(res.header("Content-Type")) ||
                !CloudStreamSecurity.isAcceptableContentLength(res.header("Content-Length"))) {
                throw IOException("Unsupported audio response.")
            }
            val body = res.body() ?: throw IOException("No audio returned.")
            val input = body.byteStream()
            val skip = if (res.code() == 200) spec.position else 0L
            var left = skip
            while (left > 0) {
                val count = input.skip(left)
                if (count <= 0) throw IOException("Unable to seek in this stream.")
                left -= count
            }
            remaining = when {
                spec.length >= 0 -> spec.length
                body.contentLength() >= 0 -> body.contentLength() - skip
                else -> C.LENGTH_UNSET.toLong()
            }
            stream = input
            uri = spec.uri
            transferStarted(spec)
            return remaining
        } catch (e: Exception) {
            close()
            throw if (e is IOException) e else IOException("Could not load this track.", e)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val limit = if (remaining < 0) length else minOf(remaining, length.toLong()).toInt()
        val n = stream!!.read(buffer, offset, limit)
        if (n < 0) {
            if (remaining > 0) throw IOException("Audio connection ended early.")
            return C.RESULT_END_OF_INPUT
        }
        if (remaining > 0) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun close() {
        (stream as? RangeStream)?.close()
        response?.close()
        response = null
        stream = null
        if (uri != null) {
            uri = null
            transferEnded()
        }
    }
}
