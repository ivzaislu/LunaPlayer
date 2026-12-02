package com.lunaplayer.logic

import com.lunaplayer.data.TitleDubMemory
import com.lunaplayer.model.JustPlusTrackRequest
import com.lunaplayer.model.JustPlusTrackReport
import java.util.Locale

internal object JustPlusTrackLogic {
    data class Track(val menuIndex: Int, val index: Int, val language: String?, val label: String?,
                     val supported: Boolean = true, val selected: Boolean = false,
                     val forced: Boolean = false, val sdh: Boolean = false, val commentary: Boolean = false,
                     val subtitle: Boolean = false)
    data class Choice(val menuIndex: Int, val reason: String)
    data class Pick(val label: String?, val language: String?, val ordinal: Int?, val off: Boolean = false,
                    val forced: Boolean = false, val sdh: Boolean = false, val commentary: Boolean = false)

    private val languages by lazy {
        Locale.getISOLanguages().flatMap { code ->
            val iso3 = runCatching { Locale(code).isO3Language }.getOrNull()
            listOfNotNull(iso3?.let { code to it }, iso3?.let { it to it })
        }.toMap() + mapOf("ger" to "deu", "fre" to "fra", "chi" to "zho", "cze" to "ces",
            "dut" to "nld", "gre" to "ell", "rum" to "ron", "slo" to "slk", "alb" to "sqi",
            "arm" to "hye", "baq" to "eus", "bur" to "mya", "geo" to "kat", "ice" to "isl",
            "mac" to "mkd", "mao" to "mri", "may" to "msa", "per" to "fas", "tib" to "bod",
            "wel" to "cym", "fil" to "fil", "yue" to "yue", "cmn" to "cmn", "gsw" to "gsw")
    }

    fun normalizeLanguage(value: String?): String? {
        val code = value?.trim()?.lowercase(Locale.ROOT)?.replace('_', '-')?.substringBefore('-')
        return languages[code ?: return null]
    }

    private fun namedLanguage(label: String): String? =
        normalizeLanguage(label) ?: when (label.trim().lowercase(Locale.ROOT)) {
            "русский", "russian" -> "rus"
            "українська", "український", "украинский", "ukrainian" -> "ukr"
            "english", "английский" -> "eng"
            "deutsch", "german", "немецкий" -> "deu"
            else -> null
        }

    private fun explicitLabelLanguages(label: String): List<String> =
        label.split('|', '/', '[', ']', '(', ')', ',').mapNotNull { namedLanguage(it.trim()) }.distinct()

    fun inferredLanguage(track: Track): String? {
        normalizeLanguage(track.language)?.let { return it }
        val name = track.label ?: return null
        val languages = explicitLabelLanguages(name)
        if (languages.isNotEmpty()) return languages.singleOrNull()
        return if (!track.subtitle) DubStudioDictionary.identify(name)?.language else null
    }

    fun voiceLanguage(label: String): String? =
        inferredLanguage(Track(0, 0, null, label))

    private val technicalWords = setOf("ac3", "eac3", "aac", "dts", "truehd", "flac", "opus",
        "stereo", "mvo", "dvo", "svo", "dub", "дубляж", "озвучка", "многоголосый", "двухголосый", "одноголосый", "дублированный", "audio",
        "russian", "русский", "ukrainian", "українська", "украинский", "english", "английский")

    private fun words(label: String): List<String> =
        DubStudioDictionary.tokens(label).filter { it !in technicalWords &&
            !it.matches(Regex("[0-9]+(?:k|kbps|ch)?")) && normalizeLanguage(it) == null }

    private fun flag(value: String, pattern: String) =
        Regex("(?<![\\p{L}\\p{N}])(?:$pattern)(?![\\p{L}\\p{N}])").containsMatchIn(value)

    private val kinds = listOf("dub|дубляж|дублированный", "mvo|многоголосый", "dvo|двухголосый", "svo|одноголосый")
    private val specialFlags = listOf("forced|signs|форсированные", "sdh|cc|hearing impaired",
        "commentary|комментарии", "18\\s*\\+|18\\s+plus")

    fun labelMatches(expected: String, actual: String?): Boolean {
        if (actual.isNullOrBlank()) return false
        if (expected.trim().equals(actual.trim(), true)) return true
        val e = expected.lowercase(Locale.ROOT)
        val a = actual.lowercase(Locale.ROOT)
        if (specialFlags.any { flag(e, it) != flag(a, it) }) return false
        val eLang = explicitLabelLanguages(expected)
        val aLang = explicitLabelLanguages(actual)
        if (eLang.isNotEmpty() && aLang.isNotEmpty() && eLang.intersect(aLang.toSet()).isEmpty()) return false
        if (DubStudioDictionary.hasMultipleStudios(expected) || DubStudioDictionary.hasMultipleStudios(actual)) return false
        val xStudio = DubStudioDictionary.identify(expected)
        val yStudio = DubStudioDictionary.identify(actual)
        if (xStudio != null && yStudio != null) return xStudio.id == yStudio.id
        val x = words(expected)
        val y = words(actual)
        // Ярлык, состоящий только из типа озвучки, ищет именно этот тип.
        if (x.isEmpty()) return kinds.any { flag(e, it) && flag(a, it) }
        if (xStudio != null || yStudio != null) return false
        return y.isNotEmpty() && (x.containsAll(y) || y.containsAll(x) ||
            x.joinToString("") == y.joinToString(""))
    }

    private fun languageTracks(tracks: List<Track>, language: String?): List<Track> =
        tracks.filter { inferredLanguage(it) == language }

    fun pick(track: Track?, tracks: List<Track>): Pick {
        if (track == null) return Pick(null, null, null, off = true)
        val language = inferredLanguage(track)
        return Pick(track.label, language, languageTracks(tracks, language).indexOf(track).takeIf { it >= 0 },
            forced = track.forced, sdh = track.sdh, commentary = track.commentary)
    }

    fun resolvePick(pick: Pick, tracks: List<Track>, subtitle: Boolean): Int? {
        if (pick.off) return if (subtitle) 0 else null
        val matching = tracks.filter { it.supported && it.forced == pick.forced &&
            it.sdh == pick.sdh && it.commentary == pick.commentary }
        pick.label?.let { label ->
            matching.firstOrNull { inferredLanguage(it) == pick.language && labelMatches(label, it.label) }?.let { return it.menuIndex }
            if (pick.language == null) matching.firstOrNull { labelMatches(label, it.label) }?.let { return it.menuIndex }
        }
        // Именованная озвучка при отсутствии совпадения не подменяется чужой по номеру.
        if (!pick.label.isNullOrBlank()) return null
        return pick.ordinal?.let { languageTracks(tracks, pick.language).getOrNull(it) }
            ?.takeIf { it in matching }?.menuIndex
    }

    fun choose(tracks: List<Track>, item: JustPlusTrackRequest, root: JustPlusTrackRequest,
               subtitle: Boolean, viewer: Pick?, selectedSubtitle: Set<Int> = emptySet(),
               fallbackMenuIndex: Int? = null, remembered: TitleDubMemory.Audio? = null,
               preferExplicitSubtitle: Boolean = false,
               habits: (String) -> List<String> = { emptyList() }): Choice? {
        val playable = tracks.filter { it.supported }
        if (playable.isEmpty()) return null
        val inheritedSubtitle = subtitle && preferExplicitSubtitle
        if (!inheritedSubtitle) viewer?.let { resolvePick(it, tracks, subtitle) }?.let { return Choice(it, "viewer") }
        fun explicit(request: JustPlusTrackRequest, selected: Boolean): Choice? {
            if (subtitle && request.index == -1) return Choice(0, "index")
            if (subtitle && request.languages?.isEmpty() == true) return Choice(0, "languages")
            request.index?.let { index ->
                playable.firstOrNull { it.index == index && (request.label == null || labelMatches(request.label, it.label)) }
                    ?.let { return Choice(it.menuIndex, "index") }
            }
            if (selected) playable.firstOrNull { it.menuIndex in selectedSubtitle }?.let { return Choice(it.menuIndex, "selected") }
            request.label?.let { label ->
                val pool = request.languages?.takeIf { it.isNotEmpty() }?.flatMap { language ->
                    playable.filter { inferredLanguage(it) == language }
                } ?: playable
                pool.firstOrNull { labelMatches(label, it.label) }?.let { return Choice(it.menuIndex, "label") }
            }
            val language = request.languages?.firstOrNull()
            if (language != null && request.ordinal != null) {
                val list = languageTracks(tracks, language)
                if (request.count == null || request.count == list.size)
                    list.getOrNull(request.ordinal)?.takeIf { it.supported }?.let { return Choice(it.menuIndex, "language_ordinal") }
            }
            return null
        }
        explicit(item, subtitle)?.let { return it }
        explicit(root, false)?.let { return it }
        if (inheritedSubtitle) viewer?.let { resolvePick(it, tracks, subtitle) }?.let { return Choice(it, "viewer") }
        if (!subtitle && remembered?.label != null) {
            val candidates = playable.filter {
                (remembered.language == null || inferredLanguage(it) == remembered.language) &&
                    it.commentary == remembered.commentary && labelMatches(remembered.label, it.label)
            }
            candidates.firstOrNull { it.label.equals(remembered.label, true) }
                ?.let { return Choice(it.menuIndex, "remembered") }
            candidates.singleOrNull()?.let { return Choice(it.menuIndex, "remembered") }
        }
        fun habitual(matches: List<Track>, language: String): Track? {
            for (label in habits(language)) {
                val candidates = matches.filter { !it.commentary && labelMatches(label, it.label) }
                (candidates.firstOrNull { it.label.equals(label, true) } ?: candidates.singleOrNull())?.let { return it }
            }
            return null
        }
        val prefs = item.languages ?: root.languages ?: if (subtitle) null else listOfNotNull(remembered?.language)
        for (language in prefs.orEmpty()) {
            val matches = playable.filter { inferredLanguage(it) == language }
            if (matches.isNotEmpty()) {
                val best = if (subtitle) matches.firstOrNull { !it.forced && !it.sdh } ?: matches.first()
                    else habitual(matches, language) ?: matches.firstOrNull { it.selected && !it.commentary } ?: matches.firstOrNull { !it.commentary } ?: matches.first()
                return Choice(best.menuIndex, "languages")
            }
        }
        if (subtitle && fallbackMenuIndex == 0) return Choice(0, "player")
        val fallback = playable.firstOrNull { it.menuIndex == fallbackMenuIndex } ?: playable.firstOrNull { it.selected }
        return if (subtitle) Choice(fallback?.menuIndex ?: 0, "player")
            else fallback?.let { track ->
                val language = inferredLanguage(track)
                val refined = language?.let { habitual(playable.filter { t -> inferredLanguage(t) == language }, it) }
                Choice((refined ?: track).menuIndex, "player")
            }
    }

    fun report(track: Track?, tracks: List<Track>, reason: String, subtitle: Boolean): JustPlusTrackReport? {
        if (track == null) return if (subtitle) JustPlusTrackReport(-1, null, null, null, null, reason) else null
        val same = languageTracks(tracks, inferredLanguage(track))
        return JustPlusTrackReport(track.index, track.language?.takeIf { normalizeLanguage(it) != null },
            track.label, same.indexOf(track).takeIf { it >= 0 }, same.size, reason)
    }
}
