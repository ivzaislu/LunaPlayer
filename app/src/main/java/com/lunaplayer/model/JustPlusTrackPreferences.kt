package com.lunaplayer.model

data class JustPlusTrackRequest(
    val index: Int? = null,
    val label: String? = null,
    val languages: List<String>? = null,
    val ordinal: Int? = null,
    val count: Int? = null
)

data class JustPlusTrackPreferences(
    val audio: JustPlusTrackRequest = JustPlusTrackRequest(),
    val subtitle: JustPlusTrackRequest = JustPlusTrackRequest()
)

// Данные реально выбранной дорожки, пригодные для следующего запуска Just+.
data class JustPlusTrackReport(
    val index: Int,
    val language: String?,
    val label: String?,
    val ordinal: Int?,
    val count: Int?,
    val chosenBy: String
)
