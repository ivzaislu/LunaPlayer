package com.lunaplayer.player

/** Измерение пропусков и фактического вывода кадров по монотонным счетчикам декодера. */
internal class VideoFrameMonitor {
    companion object {
        const val INTERVAL_MS = 5000L
    }

    private data class Snapshot(val time: Long, val rendered: Int, val dropped: Int)
    private var baseline: Snapshot? = null

    data class Report(val elapsedMs: Long, val rendered: Int, val dropped: Int,
                      val renderedFps: Double, val expectedFps: Double?)

    fun reset() { baseline = null }

    fun sample(nowMs: Long, rendered: Int, dropped: Int, sourceFps: Float, speed: Float): Report? {
        val current = Snapshot(nowMs, rendered, dropped)
        val old = baseline
        if (old == null || nowMs <= old.time || rendered < old.rendered || dropped < old.dropped) {
            baseline = current
            return null
        }
        val elapsed = nowMs - old.time
        if (elapsed < INTERVAL_MS) return null
        baseline = current
        val frames = rendered - old.rendered
        val expected = if (sourceFps.isFinite() && sourceFps > 0 && speed.isFinite() && speed > 0)
            sourceFps.toDouble() * speed else null
        return Report(elapsed, frames, dropped - old.dropped, frames * 1000.0 / elapsed, expected)
    }
}
