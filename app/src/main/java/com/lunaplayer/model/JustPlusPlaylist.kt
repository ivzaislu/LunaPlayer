package com.lunaplayer.model

import android.app.PendingIntent
import android.net.Uri

// Сессионный контракт внешнего приложения; не сохраняется в Room.
data class JustPlusPlaylist(
    val items: List<MediaItem>,
    val startIndex: Int,
    val askResume: Boolean?,
    val resultCallback: PendingIntent?,
    val reportIntervalMs: Long,
    val trackPreferences: JustPlusTrackPreferences = JustPlusTrackPreferences(),
    val warnings: List<String> = emptyList()
)

data class JustPlusQuality(val label: String, val uri: Uri, val selected: Boolean = false)

data class JustPlusVoice(
    val label: String,
    val uri: Uri,
    val qualities: List<JustPlusQuality>,
    val subtitles: List<SubtitleItem>,
    val selected: Boolean = false
)

data class JustPlusItem(
    val sourceUri: Uri,
    val seriesTitle: String?,
    val episodeTitle: String?,
    val logo: Uri?,
    val background: Uri?,
    val imdbId: String?,
    val tmdbId: String?,
    val season: Int?,
    val episode: Int?,
    val positionMs: Long?,
    val segments: String?,
    val qualities: List<JustPlusQuality>,
    val voices: List<JustPlusVoice>,
    val voiceLabel: String?,
    val trackPreferences: JustPlusTrackPreferences = JustPlusTrackPreferences()
)
