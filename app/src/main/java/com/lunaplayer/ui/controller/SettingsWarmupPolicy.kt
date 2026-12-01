package com.lunaplayer.ui.controller

/** Conservative, optional background preparation. Do not warm views during startup or stalls. */
internal object SettingsWarmupPolicy {
    const val START_DELAY_MS = 8_000L
    const val SAMPLE_MS = 2_000L
    const val INPUT_QUIET_MS = 3_000L
    const val MIN_BUFFER_MS = 20_000L

    fun stable(elapsedMs: Long, rendered: Int, dropped: Int, positionDeltaMs: Long, speed: Float): Boolean {
        if (elapsedMs < SAMPLE_MS || dropped != 0 || !speed.isFinite() || speed <= 0f) return false
        // At least 10 rendered frames/sec at normal speed (reject initial frozen frames).
        if (rendered * 1000.0 / elapsedMs < 10.0 * speed) return false
        val expected = elapsedMs * speed
        // Exclude stalls and seeks rather than interpreting READY alone as stable playback.
        return positionDeltaMs >= expected * 0.8 && positionDeltaMs <= expected * 1.2
    }
}
