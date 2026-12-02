package com.lunaplayer.logic

/** Preserve the original adaptive step and acceleration curve. */
internal object RemoteSeekLogic {
    fun stepMs(durationMs: Long, adaptive: Boolean, fixedSeconds: Int,
               accelerate: Boolean, repeatCount: Int): Long {
        val base = if (adaptive) (durationMs / 200 / 8).coerceIn(250L, 10_000L)
            else fixedSeconds * 1000L
        val multiplier = when {
            !accelerate || repeatCount < 5 -> 1
            repeatCount < 15 -> 2
            repeatCount < 30 -> 4
            repeatCount < 50 -> 8
            else -> 16
        }
        return (base * multiplier).coerceIn(500L, 60_000L)
    }
}
