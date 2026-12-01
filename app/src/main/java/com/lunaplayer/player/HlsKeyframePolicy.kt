package com.lunaplayer.player

import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory

/** Narrow experiment: leave every other TS compatibility flag and non-JustPlus source unchanged. */
internal object HlsKeyframePolicy {
    fun flags(originalFlags: Int, isJustPlus: Boolean): Int =
        if (isJustPlus) originalFlags and DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES.inv()
        else originalFlags
}
