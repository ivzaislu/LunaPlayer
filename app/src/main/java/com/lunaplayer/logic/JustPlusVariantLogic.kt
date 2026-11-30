package com.lunaplayer.logic

import com.lunaplayer.data.TitleDubMemory
import com.lunaplayer.model.MediaItem
import com.lunaplayer.model.JustPlusQuality
import com.lunaplayer.model.JustPlusVoice

/** Выбор внешнего потока не изменяет идентификатор и индекс эпизода. */
internal object JustPlusVariantLogic {
    fun resolution(label: String): Int? {
        val normalized = label.lowercase(java.util.Locale.ROOT)
        if ("4k" in normalized || "uhd" in normalized) return 2160
        if ("8k" in normalized) return 4320
        return Regex("\\d+").find(normalized)?.value?.toIntOrNull()?.takeIf { it > 0 }
    }

    fun sortedQualities(item: MediaItem): List<JustPlusQuality> =
        item.justPlus?.qualities.orEmpty().sortedByDescending { resolution(it.label) ?: 0 }

    fun currentQuality(item: MediaItem): JustPlusQuality? =
        item.justPlus?.qualities?.firstOrNull { it.uri == item.uri }

    fun quality(item: MediaItem, label: String, matchResolution: Boolean = false): MediaItem {
        val meta = item.justPlus ?: return item
        val number = resolution(label)
        val choice = meta.qualities.firstOrNull { it.label.equals(label, true) }
            ?: if (matchResolution && number != null) meta.qualities.firstOrNull { resolution(it.label) == number } else null
        return choice?.let { item.copy(uri = it.uri) } ?: item
    }

    // Явно выбранная вызывающим приложением озвучка важнее межсессионной памяти.
    fun initialVoice(item: MediaItem, remembered: TitleDubMemory.Voice?,
                     preferredLanguages: List<String>, habits: (String) -> List<String>): Pair<MediaItem, Boolean> {
        val voices = item.justPlus?.voices.orEmpty()
        if (voices.size < 2 || voices.any { it.selected }) return item to false
        remembered?.let {
            val compatible = voices.filter { voice ->
                val language = JustPlusTrackLogic.voiceLanguage(voice.label)
                it.language == null || language == null || it.language == language
            }
            matchingVoice(compatible, it.label)?.let { candidate -> return voice(item, candidate.label) to false }
        }
        for (language in preferredLanguages) {
            val options = voices.filter { JustPlusTrackLogic.voiceLanguage(it.label) == language }
            for (label in habits(language)) {
                matchingVoice(options, label)?.let { candidate -> return voice(item, candidate.label) to true }
            }
        }
        return item to false
    }

    private fun matchingVoice(voices: List<JustPlusVoice>, label: String): JustPlusVoice? =
        voices.firstOrNull { it.label.equals(label, true) }
            ?: voices.filter { JustPlusTrackLogic.labelMatches(label, it.label) }.singleOrNull()

    fun voice(item: MediaItem, label: String, preferredQuality: String? = null,
              matchLabel: Boolean = false): MediaItem {
        val meta = item.justPlus ?: return item
        val choice = meta.voices.firstOrNull { it.label.equals(label, true) }
            ?: if (matchLabel) matchingVoice(meta.voices, label) else null
        if (choice == null) return item
        val selected = item.copy(uri = choice.uri, subtitles = choice.subtitles,
            justPlus = meta.copy(qualities = choice.qualities, voiceLabel = choice.label))
        return preferredQuality?.let { quality(selected, it, true) } ?: selected
    }
}
