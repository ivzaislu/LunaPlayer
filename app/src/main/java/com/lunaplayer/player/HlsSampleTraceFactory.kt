package com.lunaplayer.player

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput
import java.util.concurrent.atomic.AtomicInteger

/**
 * Observe sample timestamps at the extractor/queue boundary, before decoder processing.
 * Forward all data and flags unchanged, including subtitle factory configuration.
 * Scope to the selected JustPlus source and limit both duration and number of logs.
 */
@UnstableApi
internal class HlsSampleTraceFactory(
    private val delegate: HlsExtractorFactory,
    private val requestedPositionMs: Long
) : HlsExtractorFactory by delegate {
    private val budget = AtomicInteger(40)
    private val sequence = AtomicInteger()
    private val startedAt = SystemClock.elapsedRealtime()

    private fun active(): Boolean =
        budget.get() > 0 && SystemClock.elapsedRealtime() - startedAt <= 15_000L

    private fun trace(message: String) {
        if (active() && budget.getAndDecrement() > 0) Log.i("LunaSamples", message)
    }

    override fun createExtractor(
        uri: Uri,
        format: Format,
        muxedCaptionFormats: List<Format>?,
        timestampAdjuster: TimestampAdjuster,
        responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: ExtractorInput,
        playerId: PlayerId
    ): HlsMediaChunkExtractor {
        val extractor = delegate.createExtractor(uri, format, muxedCaptionFormats,
            timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId)
        if (!active()) return extractor
        return wrap(extractor, format)
    }

    private fun wrap(extractor: HlsMediaChunkExtractor, variant: Format): HlsMediaChunkExtractor {
        val id = sequence.incrementAndGet()
        return object : HlsMediaChunkExtractor by extractor {
            override fun init(extractorOutput: ExtractorOutput) {
                val tracks = HashMap<Pair<Int, Int>, TrackOutput>()
                extractor.init(object : ForwardingExtractorOutput(extractorOutput) {
                    override fun track(trackId: Int, type: Int): TrackOutput {
                        val output = super.track(trackId, type)
                        if (type != C.TRACK_TYPE_VIDEO && type != C.TRACK_TYPE_AUDIO) return output
                        return tracks.getOrPut(trackId to type) {
                            object : ForwardingTrackOutput(output) {
                                private var mime: String? = null
                                private val probe = HlsSampleTraceState(requestedPositionMs * 1000L)

                                override fun format(format: Format) {
                                    mime = format.sampleMimeType
                                    super.format(format)
                                }

                                override fun sampleMetadata(
                                    timeUs: Long, flags: Int, size: Int, offset: Int,
                                    cryptoData: TrackOutput.CryptoData?
                                ) {
                                    // Forward before logging, never drop or modify a sample.
                                    super.sampleMetadata(timeUs, flags, size, offset, cryptoData)
                                    if (!active()) return
                                    val key = flags and C.BUFFER_FLAG_KEY_FRAME != 0
                                    val event = probe.observe(timeUs, key) ?: return
                                    trace("extractor=$id variant=${variant.bitrate} size=${variant.width}x${variant.height} " +
                                        "track=$trackId type=$type mime=$mime event=$event " +
                                        "sample=${probe.count} ptsUs=$timeUs key=$key flags=$flags sampleBytes=$size " +
                                        "requestedMs=$requestedPositionMs deltaUs=${timeUs - requestedPositionMs * 1000L}")
                                }
                            }
                        }
                    }
                })
            }

            override fun recreate(): HlsMediaChunkExtractor {
                val next = extractor.recreate()
                return if (active()) wrap(next, variant) else next
            }
        }
    }
}

/** First samples plus first keyframe and first samples crossing the requested position. */
internal class HlsSampleTraceState(private val requestedUs: Long) {
    var count = 0
        private set
    private var sawKey = false
    private var sawAtPosition = false
    private var sawKeyAtPosition = false

    fun observe(timeUs: Long, key: Boolean): String? {
        count++
        val firstKey = key && !sawKey
        val atPosition = timeUs >= requestedUs && !sawAtPosition
        val keyAtPosition = key && timeUs >= requestedUs && !sawKeyAtPosition
        if (key) sawKey = true
        if (timeUs >= requestedUs) sawAtPosition = true
        if (key && timeUs >= requestedUs) sawKeyAtPosition = true
        return when {
            keyAtPosition -> "firstKeyAtOrAfter"
            atPosition -> "firstAtOrAfter"
            firstKey -> "firstKey"
            count <= 4 -> "initial"
            else -> null
        }
    }
}
