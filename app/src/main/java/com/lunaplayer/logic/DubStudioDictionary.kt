package com.lunaplayer.logic

import java.text.Normalizer
import java.util.Locale

/** Явные алиасы, без поиска по подстроке и без нечёткого сравнения. */
internal object DubStudioDictionary {
    data class Studio(val id: String, val aliases: List<String>, val language: String? = null)
    private fun studio(id: String, vararg aliases: String, language: String? = null) =
        Studio(id, aliases.toList(), language)

    private val studios = listOf(
        studio("hdrezka", "HDrezka", "HDrezka Studio", "HD Rezka", "Rezka", "Rezka Studio", "RezkaStudio"),
        studio("lostfilm", "LostFilm", "Lost Film", language = "rus"),
        studio("alexfilm", "AlexFilm", "Alex Film"),
        studio("ideafilm", "IdeaFilm", "Idea Film"),
        studio("coldfilm", "ColdFilm", "Cold Film"),
        studio("newstudio", "NewStudio", "New Studio"),
        studio("novamedia", "Novamedia", "Nova Media"),
        studio("novafilm", "NovaFilm", "Nova Film"),
        studio("jaskier", "Jaskier"),
        studio("tvshows", "TVShows", "TV Shows"),
        studio("showjet", "ShowJet", "Show Jet"),
        studio("kurazh", "Кураж-Бамбей", "Кураж Бамбей", language = "rus"),
        studio("kubik", "Кубик в Кубе", language = "rus"),
        studio("anilibria", "AniLibria", "AniLibria.TV", "Ani Libria"),
        studio("anidub", "AniDUB", "Ani Dub"),
        studio("anivost", "AnimeVost", "Anime Vost"),
        studio("anistar", "AniStar", "Ani Star"),
        studio("animaunt", "AniMaunt", "Ani Maunt"),
        studio("animedia", "AniMedia", "Ani Media"),
        studio("anime_reactor", "AnimeReactor", "Anime Reactor"),
        studio("shiza", "SHIZA", "SHIZA Project"),
        studio("softbox", "SoftBox", "Soft Box"),
        studio("voice_project", "Voice Project", "VoiceProject", "Voice Project Studio"),
        studio("studio_band", "Studio Band", "StudioBand"),
        studio("hamster", "Hamster Studio", "HamsterStudio", "Hamster"),
        studio("sunshine", "Sunshine Studio", "SunshineStudio"),
        studio("goodtime", "GoodTime Media", "GoodTimeMedia"),
        studio("dream_records", "Dream Records", "DreamRecords"),
        studio("train_studio", "Train Studio", "TrainStudio"),
        studio("cactus", "Cactus Team", "CactusTeam"),
        studio("ozz", "Ozz.tv", "Ozz TV"),
        studio("rain_death", "Rain Death", "RainDeath"),
        studio("red_head_sound", "Red Head Sound", "RedHeadSound"),
        studio("pazl_voice", "Pazl Voice", "PazlVoice"),
        studio("tak_treba", "Так Треба Продакшн"),
        studio("ne_zupyniai", "НеЗупиняйПродакшн", "Не Зупиняй Продакшн"),
        studio("le_doyen", "LeDoyen", "Le Doyen"),
        studio("aniua", "AniUA", "Ani UA"),
        studio("reanimedia", "Reanimedia"),
        studio("banyan", "Banyan Studio", "BanyanStudio")
    )

    fun tokens(value: String): List<String> =
        Regex("[\\p{L}\\p{N}]+").findAll(Normalizer.normalize(value, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).replace('ё', 'е')).map { it.value }.toList()

    private val patterns = studios.flatMap { studio -> studio.aliases.map { tokens(it) to studio } }
        .groupBy { it.first.first() }

    private fun matches(label: String): List<Studio> {
        val words = tokens(label)
        val found = linkedMapOf<String, Studio>()
        for (i in words.indices) {
            for ((pattern, studio) in patterns[words[i]].orEmpty()) {
                if (i + pattern.size <= words.size && pattern.indices.all { words[i + it] == pattern[it] })
                    found[studio.id] = studio
            }
        }
        return found.values.toList()
    }

    // Составная озвучка нескольких студий не равна одной из них.
    fun identify(label: String?): Studio? = label?.let { matches(it).singleOrNull() }
    fun hasMultipleStudios(label: String): Boolean = matches(label).size > 1
}
