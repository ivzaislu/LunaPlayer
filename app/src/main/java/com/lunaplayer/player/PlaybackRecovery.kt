package com.lunaplayer.player

import androidx.media3.common.C

/** Параметры повторной подготовки, одинаковые для HLS и остальных сетевых источников. */
internal object PlaybackRecovery {
    data class Target(val index: Int, val positionMs: Long, val shouldPlay: Boolean)

    fun target(index: Int, positionMs: Long, live: Boolean, shouldPlay: Boolean): Target =
        Target(index, if (live) C.TIME_UNSET else positionMs.coerceAtLeast(0L), shouldPlay)

    fun isSameItemReload(expectedId: String?, actualId: String?, playlistChanged: Boolean): Boolean =
        playlistChanged && expectedId != null && expectedId == actualId
}
