package com.lunaplayer.player

/** Общий лимит восстановления после сетевых ошибок одного видео.
 * READY сам по себе не подтверждает стабильное воспроизведение.
 */
internal class PlaybackRetryBudget {
    companion object {
        const val MAX_ATTEMPTS = 3
        const val STABLE_PLAYBACK_MS = 30_000L
    }

    private var mediaId: String? = null
    private var playingSinceMs: Long? = null
    var attempts: Int = 0
        private set

    fun reset() {
        mediaId = null
        attempts = 0
        playingSinceMs = null
    }

    fun enter(id: String?) {
        if (mediaId == id) return
        reset()
        mediaId = id
    }

    fun onPlaying(isPlaying: Boolean, nowMs: Long) {
        val since = playingSinceMs
        if (since != null && nowMs - since >= STABLE_PLAYBACK_MS) attempts = 0
        playingSinceMs = if (isPlaying) since ?: nowMs else null
    }

    fun tryAcquire(): Boolean {
        playingSinceMs = null
        if (attempts >= MAX_ATTEMPTS) return false
        attempts++
        return true
    }
}
