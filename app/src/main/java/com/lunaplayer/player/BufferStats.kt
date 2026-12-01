package com.lunaplayer.player

data class BufferStats(
    val aheadMs: Long = 0,
    val percent: Int = 0,
    val bandwidthBps: Long? = null,
    val videoBitrateBps: Long? = null,
    val mediaId: String? = null,
    val downloadBytesPerSecond: Long? = null
) {
    /** Не используем замер другого видео или устаревший замер позиции. */
    fun percentForItem(itemId: String?, currentAheadMs: Long): Int? =
        percent.takeIf {
            itemId != null && itemId == mediaId && currentAheadMs > 0 && aheadMs > 0 &&
                kotlin.math.abs(aheadMs - currentAheadMs) <= 1000L
        }

    companion object {
        // Единая шкала: 100% означает достижение целевой длительности.
        fun fillPercent(aheadMs: Long, targetMs: Long): Int {
            if (targetMs <= 0L) return 0
            return (aheadMs.coerceIn(0L, targetMs) * 100.0 / targetMs).toInt()
        }
    }
}
