package com.lunaplayer.player

/** Recent measured transfer throughput, separate from the ABR bandwidth estimate. */
internal class DownloadRateSampler {
    private var rate: Double? = null
    private var sampledAt = 0L

    fun sample(nowMs: Long, elapsedMs: Int, bytes: Long) {
        if (elapsedMs <= 0 || bytes <= 0) return
        val current = bytes * 1000.0 / elapsedMs
        val previous = rate?.takeIf { nowMs - sampledAt in 0L..MAX_AGE_MS }
        rate = if (previous == null) current else (previous + current) / 2.0
        sampledAt = nowMs
    }

    fun recent(nowMs: Long): Long? =
        rate?.takeIf { nowMs - sampledAt in 0L..MAX_AGE_MS }?.toLong()

    fun reset() {
        rate = null
        sampledAt = 0L
    }

    private companion object {
        const val MAX_AGE_MS = 5_000L
    }
}
