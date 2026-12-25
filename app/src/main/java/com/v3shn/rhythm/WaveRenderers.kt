package com.v3shn.rhythm

import android.content.Context
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.DefaultRenderersFactory
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.audio.AudioSink
import com.google.android.exoplayer2.audio.ForwardingAudioSink
import com.google.android.exoplayer2.util.MimeTypes
import java.nio.ByteBuffer

/** Observe PCM immediately before the existing sink writes it. No microphone, extra
 * decoder or additional network request. All access to target is on ExoPlayer's thread. */
internal class WaveRenderers(context: Context) : DefaultRenderersFactory(context) {
    var target: TrackWave? = null

    override fun buildAudioSink(
        context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean,
        enableOffload: Boolean
    ): AudioSink {
        val output = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams, enableOffload)!!
        return object : ForwardingAudioSink(output) {
            private var channels = 0
            private var lastTime = C.TIME_UNSET

            override fun configure(format: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
                super.configure(format, specifiedBufferSize, outputChannels)
                channels = if (format.sampleMimeType == MimeTypes.AUDIO_RAW &&
                    format.pcmEncoding == C.ENCODING_PCM_16BIT) format.channelCount else 0
                lastTime = C.TIME_UNSET
            }

            override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
                // ExoPlayer may submit a partially consumed buffer again.
                if (channels > 0 && lastTime != presentationTimeUs && buffer.hasRemaining()) {
                    target?.sampleRenderer(buffer, presentationTimeUs, channels)
                    lastTime = presentationTimeUs
                }
                return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            }

            override fun flush() {
                lastTime = C.TIME_UNSET
                super.flush()
            }
        }
    }
}
