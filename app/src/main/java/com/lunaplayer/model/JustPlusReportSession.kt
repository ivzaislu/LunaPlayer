package com.lunaplayer.model

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log

/**
 * Журнал одной сессии Just+; все вызовы из главного потока.
 * Индексы определяются по mediaId, а не по URL: две серии могут иметь один URL.
 */
internal class JustPlusReportSession(val playlist: JustPlusPlaylist) {
    private val indices = playlist.items.mapIndexed { index, item -> item.uuid to index }.toMap()
    private val positions = LongArray(playlist.items.size) { -1L }
    private val durations = LongArray(playlist.items.size) { -1L }
    private val visits = mutableListOf<Visit>()
    private var active: Visit? = null
    private var currentIndex = playlist.startIndex
    private var currentUri = playlist.items[currentIndex].uri.toString()
    private val voiceLabels = playlist.items.map { it.justPlus?.voiceLabel }.toMutableList()
    private val audioReports = mutableMapOf<Int, JustPlusTrackReport>()
    private val subtitleReports = mutableMapOf<Int, JustPlusTrackReport>()
    private var error: String? = null
    private var lastSent: Snapshot? = null
    private var final: Snapshot? = null

    // A final snapshot is immutable. Cleanup must not recapture live player tracks or
    // rebuild a delivered result, but must still retry a failed PendingIntent callback.
    val isFinalized: Boolean get() = final != null
    val needsFinalReport: Boolean
        get() = final == null || (playlist.resultCallback != null && lastSent != final)

    private data class Visit(
        val index: Int, val startedAt: Long, val endedAt: Long,
        val positionMs: Long, val durationMs: Long
    ) {
        fun toBundle() = Bundle().apply {
            putInt("index", index)
            putLong("started_at", startedAt)
            putLong("ended_at", endedAt)
            putLong("position_ms", positionMs)
            putLong("duration_ms", durationMs)
            putInt("position_sec", seconds(positionMs))
            putInt("duration_sec", seconds(durationMs))
        }
    }

    private data class Snapshot(
        val index: Int, val uri: String?, val position: Long, val duration: Long,
        val positions: List<Long>, val visits: List<Visit>, val endBy: String,
        val error: String?, val voice: String?,
        val audio: JustPlusTrackReport? = null, val subtitle: JustPlusTrackReport? = null,
        val warnings: List<String> = emptyList()
    ) {
        fun intent(): Intent = Intent(ACTION).apply {
            data = uri?.let(Uri::parse)
            putExtra("uri", uri)
            putExtra("index", index)
            putExtra("position_ms", position)
            putExtra("position_sec", seconds(position))
            putExtra("duration_ms", duration)
            putExtra("duration_sec", seconds(duration))
            putExtra("positions_ms", positions.toLongArray())
            putExtra("positions_sec", positions.map { seconds(it) }.toIntArray())
            putExtra("history", visits.map { it.toBundle() }.toTypedArray())
            putExtra("end_by", endBy)
            error?.let { putExtra("error_message", it) }
            voice?.let { putExtra("voice_label", it) }
            fun addTrack(prefix: String, track: JustPlusTrackReport?) {
                if (track == null) return
                putExtra("${prefix}_index", track.index)
                track.language?.let { putExtra("${prefix}_language", it) }
                track.label?.let { putExtra("${prefix}_label", it) }
                track.ordinal?.let { putExtra("${prefix}_language_ordinal", it) }
                track.count?.let { putExtra("${prefix}_language_count", it) }
                putExtra("${prefix}_chosen_by", track.chosenBy)
            }
            addTrack("audio", audio)
            addTrack("subtitle", subtitle)
            if (warnings.isNotEmpty()) putExtra("warnings", warnings.toTypedArray())
        }
    }

    fun record(mediaId: String?, uri: String?, positionMs: Long, durationMs: Long,
               playing: Boolean, now: Long = System.currentTimeMillis() / 1000) {
        if (final != null) return
        val index = mediaId?.let(indices::get) ?: return
        if (playing && active?.index != index) active = null
        currentIndex = index
        currentUri = uri ?: playlist.items[index].uri.toString()
        if (durationMs > 0) durations[index] = durationMs
        if (playing) {
            error = null
            if (active == null) {
                val visit = Visit(index, now, now, 0, durations[index])
                visits.add(visit)
                if (visits.size > MAX_VISITS) visits.removeAt(0)
                active = visit
            }
        }
        updateActive(index, positionMs, now)
    }

    /** Старый PositionInfo относится к покинутому элементу, даже если Player уже на следующем. */
    fun leave(mediaId: String?, positionMs: Long, completed: Boolean,
              now: Long = System.currentTimeMillis() / 1000) {
        if (final != null) return
        val index = mediaId?.let(indices::get) ?: return
        if (active?.index != index) return
        val end = if (completed && durations[index] > 0) durations[index] else positionMs
        updateActive(index, end, now)
        active = null
    }

    /** Только известный прогресс сессии для интерфейса, без отправки отчёта. */
    fun knownProgressPercent(): Map<String, Int> = buildMap {
        for ((id, index) in indices) {
            progressPercent(positions[index], durations[index])?.let { put(id, it) }
        }
    }

    fun updateVoice(mediaId: String, voiceLabel: String?) {
        if (final != null) return
        val index = indices[mediaId] ?: return
        voiceLabels[index] = voiceLabel
    }

    fun updateTracks(mediaId: String, audio: JustPlusTrackReport?, subtitle: JustPlusTrackReport?) {
        if (final != null) return
        val index = indices[mediaId] ?: return
        if (audio == null) audioReports.remove(index) else audioReports[index] = audio
        if (subtitle == null) subtitleReports.remove(index) else subtitleReports[index] = subtitle
    }

    fun markError(message: String) {
        if (final == null) error = message
    }

    private fun updateActive(index: Int, positionMs: Long, now: Long) {
        val old = active?.takeIf { it.index == index } ?: return
        val duration = durations[index]
        val pos = positionMs.coerceAtLeast(0L).let { if (duration > 0) it.coerceAtMost(duration) else it }
        positions[index] = pos
        val updated = old.copy(
            endedAt = if (old.positionMs != pos) now else old.endedAt,
            positionMs = pos, durationMs = duration
        )
        visits[visits.lastIndex] = updated
        active = updated
    }

    private fun snapshot(reason: String): Snapshot {
        val endBy = when {
            reason == "interval" -> reason
            reason == "completion" -> reason
            error != null -> "error"
            visits.isEmpty() -> "cancelled"
            else -> "user"
        }
        return Snapshot(currentIndex, currentUri, positions[currentIndex].coerceAtLeast(0),
            durations[currentIndex].coerceAtLeast(0), positions.toList(), visits.toList(), endBy,
            error.takeIf { endBy == "error" }, voiceLabels[currentIndex],
            audioReports[currentIndex], subtitleReports[currentIndex], playlist.warnings)
    }

    /** Интервальный/фоновый отчёт не закрывает сессию. */
    fun report(context: Context, reason: String, finish: Boolean = false): Intent {
        val state = final ?: snapshot(reason).also { if (finish) final = it }
        val intent = state.intent()
        if (state != lastSent && playlist.resultCallback != null) {
            if (send(context, playlist.resultCallback, intent)) lastSent = state
        }
        return intent
    }

    companion object {
        fun progressPercent(positionMs: Long, durationMs: Long): Int? =
            if (positionMs < 0 || durationMs <= 0) null
            else (positionMs.coerceAtMost(durationMs).toDouble() / durationMs * 100).toInt().coerceIn(0, 100)

        const val ACTION = "com.justplus.player.result"
        private const val MAX_VISITS = 500
        private fun seconds(ms: Long): Int =
            if (ms < 0) -1 else (ms / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        fun refused(message: String): Intent = Snapshot(-1, null, 0, 0, emptyList(),
            emptyList(), "error", message, null).intent()

        fun send(context: Context, callback: PendingIntent?, result: Intent): Boolean {
            if (callback == null) return false
            return try {
                // Не меняем action, data, component и служебные extras вызывающего приложения.
                callback.send(context, Activity.RESULT_OK, Intent().putExtras(result.extras ?: Bundle()))
                true
            } catch (e: Exception) {
                Log.w("JustPlusReport", "Result callback failed", e)
                false
            }
        }
    }
}
