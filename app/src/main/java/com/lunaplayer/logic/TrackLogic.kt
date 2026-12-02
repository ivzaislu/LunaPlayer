package com.lunaplayer.logic

import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.Util
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.model.MenuItem
import com.lunaplayer.utils.LocaleUtils
import com.lunaplayer.viewmodel.TrackOption
import com.lunaplayer.viewmodel.VideoQualityOption

object TrackLogic {

    fun extractVideoTracks(tracks: Tracks): List<VideoQualityOption> {
        val options = mutableListOf<VideoQualityOption>()
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_VIDEO) {
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    if (format.width > 0 && format.height > 0) {
                        options.add(
                            VideoQualityOption(
                                "${format.height}p",
                                format.width,
                                format.height,
                                format.bitrate,
                                group,
                                i
                            )
                        )
                    }
                }
            }
        }
        val sortedOptions = options.sortedByDescending { it.height }.toMutableList()
        sortedOptions.add(0, VideoQualityOption("Auto", 0, 0, 0, null, -1, true))
        return sortedOptions
    }

    fun extractAudioTracks(
        tracks: Tracks,
        metadata: Map<Int, UnifiedMetadataReader.TrackInfo>
    ): Pair<List<TrackOption>, Int> {
        val audioList = mutableListOf<TrackOption>()
        // Добавляем пункт "Выкл."
        audioList.add(TrackOption(null, null, -1, null, -1, isOff = true))
        var selectedAudioIdx = 0

        // Фильтруем метаданные: оставляем только аудио и сортируем по ID
        // Это нужно для fallback-стратегии (сопоставление по порядку)
        val audioMetadata = metadata.values
            .filter { it.type == UnifiedMetadataReader.TrackType.AUDIO }
            .sortedBy { it.trackId }

        Log.d("TrackLogic", "Found ${audioMetadata.size} audio tracks in metadata:")
        audioMetadata.forEach { Log.d("TrackLogic", "  Meta: ID=${it.trackId}, Name=${it.name}") }

        var audioTrackCounter = 0 // Глобальный счетчик аудио треков в ExoPlayer

        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)

                    // Пытаемся найти имя
                    // 1. По ID (TrackNumber)
                    val trackId = format.id?.toIntOrNull()
                    var nameFromMeta = trackId?.let { metadata[it]?.name }

                    // 2. Если по ID не вышло, берем по порядку из списка аудио-метаданных
                    // Это работает, если ExoPlayer и парсер видят треки в одном порядке (обычно так и есть)
                    if (nameFromMeta == null && audioTrackCounter < audioMetadata.size) {
                        nameFromMeta = audioMetadata[audioTrackCounter].name
                    }

                    // 3. Добавляем
                    if (group.isTrackSelected(i)) selectedAudioIdx = audioList.size
                    audioList.add(TrackOption(
                        format = format,
                        nameFromMeta = nameFromMeta,
                        index = ++audioTrackCounter,
                        group = group,
                        trackIndex = i
                    ))
                }
            }
        }
        return Pair(audioList, selectedAudioIdx)
    }

    fun extractSubtitleTracks(
        tracks: Tracks,
        metadata: Map<Int, UnifiedMetadataReader.TrackInfo>
    ): Pair<List<TrackOption>, Int> {
        val subList = mutableListOf<TrackOption>()
        // Добавляем пункт "Off"
        subList.add(TrackOption(null, null, -1, null, -1, true))
        var selectedSubIdx = 0

        val subMetadata = metadata.values
            .filter { it.type == UnifiedMetadataReader.TrackType.SUBTITLE }
            .sortedBy { it.trackId }

        var subTrackCounter = 0

        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_TEXT) {
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)

                    val trackId = format.id?.toIntOrNull()
                    var nameFromMeta = trackId?.let { metadata[it]?.name }

                    if (nameFromMeta == null && subTrackCounter < subMetadata.size) {
                        nameFromMeta = subMetadata[subTrackCounter].name
                    }

                    if (group.isTrackSelected(i)) selectedSubIdx = subList.size
                    subList.add(TrackOption(
                        format = format,
                        nameFromMeta = nameFromMeta,
                        index = ++subTrackCounter,
                        group = group,
                        trackIndex = i
                    ))
                }
            }
        }
        return Pair(subList, selectedSubIdx)
    }

    /**
     * Подпись аудиодорожки для выбора такой же дорожки в других видео:
     * название, язык, кодек и число каналов. null для пункта "Выкл".
     */
    fun audioTrackSignature(option: TrackOption): String? {
        if (option.isOff) return null
        val format = option.format ?: return null
        val name = option.nameFromMeta?.trim()?.ifEmpty { null } ?: format.label?.trim().orEmpty()
        return listOf(name, format.language ?: "und", format.sampleMimeType.orEmpty(), format.channelCount.toString())
            .joinToString("|")
            .replace('\n', ' ')
    }

    /**
     * Индекс субтитров для автовключения при загрузке видео (настройка subtitle_auto_mode).
     * null - ничего не менять (режим "По умолчанию" или подходящей дорожки нет).
     * @param preferredLangs предпочитаемые языки субтитров по порядку
     * @param audioLang язык текущей аудиодорожки (для форсированных субтитров)
     */
    private val subtitleSdhLabel = Regex("(?i)\\b(sdh|cc|hearing impaired)\\b")

    internal fun isSubtitleSdh(option: TrackOption): Boolean {
        val format = option.format ?: return false
        return format.roleFlags and (C.ROLE_FLAG_CAPTION or C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0 ||
            subtitleSdhLabel.containsMatchIn(option.nameFromMeta.orEmpty()) ||
            subtitleSdhLabel.containsMatchIn(format.label.orEmpty())
    }

    fun autoSubtitleIndex(
        options: List<TrackOption>,
        mode: Int,
        preferredLangs: List<String>,
        audioLang: String?,
        strictLanguage: Boolean = false,
        selectedIndex: Int? = null
    ): Int? {
        val offIdx = options.indexOfFirst { it.isOff }.takeIf { it != -1 }
        if (mode == SettingsRepository.SUB_AUTO_OFF) return offIdx

        val restrict = strictLanguage && preferredLangs.any { primaryLanguage(it) != null }
        val playable = options.withIndex().filter { entry ->
            val option = entry.value
            !option.isOff && option.format != null &&
                option.group?.isTrackSupported(option.trackIndex) != false
        }
        val tracks = playable.filter { !restrict || preferredLangs.any { lang -> sameLanguage(it.value.format?.language, lang) } }
        fun isForced(option: TrackOption) = option.format!!.selectionFlags and C.SELECTION_FLAG_FORCED != 0
        fun best(list: List<IndexedValue<TrackOption>>): Int? =
            (list.firstOrNull { !isSubtitleSdh(it.value) && it.value.format!!.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 }
                ?: list.firstOrNull { !isSubtitleSdh(it.value) }
                ?: list.firstOrNull { it.value.format!!.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 }
                ?: list.firstOrNull())?.index
        fun byLanguage(list: List<IndexedValue<TrackOption>>, langs: List<String>): Int? {
            for (lang in langs) {
                best(list.filter { sameLanguage(it.value.format?.language, lang) })?.let { return it }
            }
            return null
        }
        // Auto does not turn subtitles on. Replace an automatically chosen SDH
        // track only with an ordinary track of the same language and forced status.
        if (mode == SettingsRepository.SUB_AUTO_DEFAULT) {
            val current = selectedIndex?.let { options.getOrNull(it) } ?: return null
            if (current.isOff || current.format == null) return null
            if (restrict && tracks.none { it.index == selectedIndex }) {
                return byLanguage(tracks.filter { isForced(it.value) == isForced(current) }, preferredLangs) ?: offIdx
            }
            if (!isSubtitleSdh(current)) return null
            return tracks.firstOrNull { !isSubtitleSdh(it.value) &&
                isForced(it.value) == isForced(current) &&
                sameLanguage(it.value.format?.language, current.format.language) }?.index
        }

        val (forced, full) = tracks.partition { isForced(it.value) }
        return when (mode) {
            SettingsRepository.SUB_AUTO_FORCED ->
                byLanguage(forced, if (restrict) preferredLangs else listOfNotNull(audioLang) + preferredLangs)
                    ?: best(forced) ?: offIdx
            SettingsRepository.SUB_AUTO_FULL ->
                byLanguage(full, preferredLangs) ?: best(full)
                    ?: byLanguage(forced, preferredLangs) ?: best(forced)
                    ?: if (restrict) offIdx else null
            else -> null
        }
    }

    /** Сравнение кодов языков без учета региона и формата (ru, rus, ru-RU) */
    fun sameLanguage(a: String?, b: String?): Boolean {
        val x = primaryLanguage(a) ?: return false
        val y = primaryLanguage(b) ?: return false
        return x == y
    }

    private fun primaryLanguage(code: String?): String? {
        if (code.isNullOrBlank()) return null
        val normalized = Util.normalizeLanguageCode(code.trim())?.substringBefore('-')?.lowercase()
        return normalized?.takeIf { it.isNotEmpty() && it != "und" && it != "ext" }
    }

    fun buildTrackLabel(option: TrackOption, context: Context): String {
        if (option.isOff) return context.getString(R.string.track_off)

        val format = option.format ?: return context.getString(R.string.track_unknown)

        // Приоритет: Имя из метаданных -> Label из ExoPlayer -> Язык
        var title = option.nameFromMeta?.trim()

        if (title.isNullOrEmpty()) {
            title = format.label
        }

        val langCode = format.language ?: "und"
        val techInfo = getTechInfo(format)
        val techInfoStr = if (techInfo.isNotEmpty()) " [$techInfo]" else ""

        // Если названия всё ещё нет, используем язык
        if (title.isNullOrEmpty()) {
            title =
                if (langCode == "und" || langCode == "ext")
                    "Track ${option.index}"
                else
                    LocaleUtils.getFormattedLanguageName(langCode, context)
        }

        return "$title$techInfoStr ($langCode)"
    }

    /** Представление дорожки в меню, отдельно от её идентификатора и выбора в Player. */
    fun trackMenuItem(option: TrackOption, context: Context, id: String, selected: Boolean): MenuItem {
        if (option.isOff) return MenuItem(id, context.getString(R.string.track_off),
            isSelected = selected, data = option)
        val format = option.format ?: return MenuItem(id, context.getString(R.string.track_unknown),
            isSelected = selected, data = option)
        val language = format.language ?: "und"
        val title = option.nameFromMeta?.trim()?.takeIf { it.isNotEmpty() }
            ?: format.label?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (language == "und" || language == "ext") context.getString(R.string.track_number, option.index)
                else LocaleUtils.getFormattedLanguageName(language, context)
        val details = listOfNotNull(
            getTechInfo(format).takeIf { it.isNotBlank() },
            language.takeUnless { it == "und" || it == "ext" },
            context.getString(R.string.track_forced).takeIf {
                format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 &&
                    option.group?.type == C.TRACK_TYPE_TEXT
            }
        ).joinToString(" · ").ifBlank { null }
        return MenuItem(id, title, description = details, isSelected = selected, data = option)
    }

    /** Source track only; audio output is displayed separately in expanded statistics. */
    fun sourceAudioBadge(option: TrackOption?): String {
        if (option == null || option.isOff) return ""
        val format = option.format ?: return ""
        val language = primaryLanguage(format.language)?.uppercase(java.util.Locale.ROOT).orEmpty()
        val input = getTechInfo(format, includeBitrate = false)
        return listOf(language, input).filter { it.isNotBlank() }.joinToString("  ")
    }

    /** Короткая подпись только для OSD; полные названия в других местах не меняются. */
    fun audioBadge(option: TrackOption?, output: String?): String {
        if (option == null || option.isOff) return ""
        val format = option.format ?: return ""
        val language = primaryLanguage(format.language)?.uppercase(java.util.Locale.ROOT).orEmpty()
        val input = getTechInfo(format, includeBitrate = false)
        val out = output.orEmpty().trim()
            .replace(" (IEC 61937)", " IEC")
            .replace(" (5 fronts)", "")
            .replace(" stereo", " 2.0")
            .replace(" mono", " 1.0")
            .replace(" quad", " 4.0")
        // Не дублируем число каналов, но сохраняем его при даунмиксе.
        val compactOut = if ((out == "PCM 2.0" && format.channelCount == 2) ||
            (out == "PCM 1.0" && format.channelCount == 1)) "PCM" else out
        val technical = when {
            input.isEmpty() -> compactOut
            out.isEmpty() || out == input || compactOut == input -> input
            else -> "$input → $compactOut"
        }
        return listOf(language, technical).filter { it.isNotBlank() }.joinToString(" · ")
    }

    fun subtitleBadge(option: TrackOption?): String {
        if (option == null || option.isOff) return ""
        val format = option.format ?: return ""
        return primaryLanguage(format.language)?.uppercase(java.util.Locale.ROOT)
            ?: getTechInfo(format).ifBlank { "#${option.index}" }
    }

    private fun getTechInfo(format: Format, includeBitrate: Boolean = true): String {
        val mime = format.sampleMimeType ?: return ""

        // --- АУДИО ---
        if (MimeTypes.isAudio(mime)) {
            val codec = when (mime) {
                MimeTypes.AUDIO_AC3 -> "AC3"
                MimeTypes.AUDIO_E_AC3 -> "E-AC3"
                MimeTypes.AUDIO_E_AC3_JOC -> "DDP"
                MimeTypes.AUDIO_DTS -> "DTS"
                MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
                MimeTypes.AUDIO_DTS_EXPRESS -> "DTS-X"
                MimeTypes.AUDIO_TRUEHD -> "TrueHD"
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_MPEG -> "MP3"
                MimeTypes.AUDIO_FLAC -> "FLAC"
                MimeTypes.AUDIO_OPUS -> "Opus"
                MimeTypes.AUDIO_VORBIS -> "Vorbis"
                MimeTypes.AUDIO_RAW -> "PCM"
                else -> ""
            }

            val channels = when (format.channelCount) {
                1 -> "1.0"
                2 -> "2.0"
                3 -> "2.1"
                4 -> "4.0"
                5 -> "5.0"
                6 -> "5.1"
                7 -> "6.1"
                8 -> "7.1"
                else -> if (format.channelCount != Format.NO_VALUE && format.channelCount > 0) "${format.channelCount}ch" else ""
            }

            val bitrate = if (includeBitrate && format.bitrate > 0) {
                "${format.bitrate / 1000}k"
            } else {
                ""
            }

            return listOf(codec, channels, bitrate)
                .filter { it.isNotEmpty() }
                .joinToString(" ")
        }

        // --- СУБТИТРЫ ---
        if (MimeTypes.isText(mime) || mime.startsWith("application/")) {
            return when (mime) {
                MimeTypes.APPLICATION_SUBRIP -> "SRT"
                MimeTypes.TEXT_VTT -> "VTT"
                MimeTypes.TEXT_SSA -> "SSA"
                MimeTypes.APPLICATION_TTML -> "TTML"
                MimeTypes.APPLICATION_MP4VTT -> "VTT"
                MimeTypes.APPLICATION_PGS -> "PGS"
                MimeTypes.APPLICATION_VOBSUB -> "VobSub"
                MimeTypes.APPLICATION_DVBSUBS -> "DVB"
                MimeTypes.APPLICATION_CEA608 -> "CEA-608"
                MimeTypes.APPLICATION_CEA708 -> "CEA-708"
                MimeTypes.APPLICATION_MEDIA3_CUES -> ""
                else -> if (mime.contains("/")) mime.substringAfterLast("/") else ""
            }
        }

        return ""
    }
}