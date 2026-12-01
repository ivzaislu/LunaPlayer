package com.lunaplayer.player

import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory

/** Controlled JustPlus HLS experiment. Other HLS and progressive TS sources retain their flags. */
internal object HlsKeyframePolicy {
    private val experimentalMask = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
        DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS

    fun flags(originalFlags: Int, isJustPlus: Boolean): Int =
        if (isJustPlus) originalFlags and experimentalMask.inv()
        else originalFlags
}
