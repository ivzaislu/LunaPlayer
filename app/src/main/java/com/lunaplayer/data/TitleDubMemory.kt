package com.lunaplayer.data

import android.content.SharedPreferences
import androidx.core.content.edit
import com.lunaplayer.logic.JustPlusTrackLogic
import com.lunaplayer.model.JustPlusItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * Память озвучек Just+: только идентификатор произведения и предпочтения,
 * без URL, прогресса и данных вызывающего приложения.
 * Порядок записей — от последнего выбора к старейшему.
 */
internal class TitleDubMemory(private val prefs: SharedPreferences) {
    data class Audio(val label: String?, val language: String?, val commentary: Boolean,
                     val voiceLabel: String?, val manual: Boolean = true)
    data class Voice(val label: String, val language: String?, val manual: Boolean = true)
    data class Entry(val key: String, val voice: Voice? = null, val audio: Audio? = null)

    fun get(item: JustPlusItem?): Entry? = key(item)?.let { id -> entries().firstOrNull { it.key == id } }

    /** One consistent read of preferences for resolving an entire incoming playlist. */
    internal inner class VoiceSnapshot(entries: List<Entry>) {
        private val byKey = entries.associateBy { it.key }
        private val orderedEntries = entries
        private val habitsByLanguage = mutableMapOf<String, List<String>>()

        fun get(item: JustPlusItem?): Voice? = key(item)?.let { byKey[it]?.voice }

        fun habits(language: String): List<String> = habitsByLanguage.getOrPut(language) {
            rank(orderedEntries.mapNotNull { entry ->
                entry.voice?.takeIf { it.manual && it.language == language }?.label
            })
        }
    }

    fun voiceSnapshot(): VoiceSnapshot = VoiceSnapshot(entries())

    fun rememberAudio(item: JustPlusItem?, track: JustPlusTrackLogic.Track, manual: Boolean = true) {
        val id = key(item) ?: return
        val language = JustPlusTrackLogic.inferredLanguage(track)
        val label = track.label?.trim()?.takeIf { it.isNotBlank() }?.take(256)
        if (language == null && label == null) return
        update(id) { old ->
            if (!manual && old.audio != null) old else old.copy(audio = Audio(label, language,
                track.commentary, item?.voiceLabel?.take(256), manual))
        }
    }

    fun rememberVoice(item: JustPlusItem?, label: String, manual: Boolean = true) {
        val id = key(item) ?: return
        val name = label.trim().takeIf { it.isNotEmpty() }?.take(256) ?: return
        update(id) { old ->
            if (!manual && old.voice != null) old else old.copy(voice = Voice(name,
                JustPlusTrackLogic.voiceLanguage(name), manual))
        }
    }

    // Частота ручного выбора по разным произведениям, без самоусиления автовыбора.
    fun audioHabits(language: String): List<String> = rank(entries().mapNotNull { entry ->
        entry.audio?.takeIf { it.manual && !it.commentary && it.language == language }?.label
    })

    fun voiceHabits(language: String): List<String> = rank(entries().mapNotNull { entry ->
        entry.voice?.takeIf { it.manual && it.language == language }?.label
    })

    private fun rank(labels: List<String>): List<String> {
        val groups = mutableListOf<Pair<String, Int>>()
        for (label in labels) {
            val index = groups.indexOfFirst { JustPlusTrackLogic.labelMatches(it.first, label) }
            if (index < 0) groups.add(label to 1)
            else groups[index] = groups[index].let { it.first to it.second + 1 }
        }
        return groups.sortedByDescending { it.second }.map { it.first }
    }

    private fun update(id: String, transform: (Entry) -> Entry) {
        synchronized(prefs) {
            if (!prefs.getBoolean(ENABLED_KEY, true)) return
            val all = entries()
            val old = all.firstOrNull { it.key == id } ?: Entry(id)
            val updated = transform(old)
            if (old == updated && all.firstOrNull() == updated) return
            val result = (listOf(updated) + all.filter { it.key != id }).take(MAX_TITLES)
            val array = JSONArray()
            result.forEach { entry ->
                array.put(JSONObject().apply {
                    put("key", entry.key)
                    entry.voice?.let { voice -> put("voice", JSONObject().apply {
                        put("label", voice.label)
                        put("language", voice.language)
                        put("manual", voice.manual)
                    }) }
                    entry.audio?.let { audio -> put("audio", JSONObject().apply {
                        put("label", audio.label)
                        put("language", audio.language)
                        put("commentary", audio.commentary)
                        put("voice", audio.voiceLabel)
                        put("manual", audio.manual)
                    }) }
                })
            }
            prefs.edit { putString(PREF_KEY, array.toString()) }
        }
    }

    private fun JSONObject.text(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    internal fun entries(): List<Entry> {
        if (!prefs.getBoolean(ENABLED_KEY, true)) return emptyList()
        return try {
            val array = JSONArray(prefs.getString(PREF_KEY, "[]") ?: "[]")
            (0 until minOf(array.length(), MAX_TITLES)).mapNotNull { index ->
                val row = array.optJSONObject(index) ?: return@mapNotNull null
                val id = row.text("key") ?: return@mapNotNull null
                val voice = row.optJSONObject("voice")?.let { obj ->
                    obj.text("label")?.let { Voice(it, obj.text("language"), obj.optBoolean("manual", true)) }
                }
                val audio = row.optJSONObject("audio")?.let { obj ->
                    Audio(obj.text("label"), obj.text("language"), obj.optBoolean("commentary"),
                        obj.text("voice"), obj.optBoolean("manual", true))
                }
                Entry(id, voice, audio)
            }
        } catch (_: Exception) { emptyList() }
    }

    companion object {
        internal const val PREF_KEY = "just_plus_title_dubs"
        internal const val ENABLED_KEY = "just_plus_dub_memory_enabled"
        private const val MAX_TITLES = 300

        fun key(item: JustPlusItem?): String? {
            val imdb = item?.imdbId?.trim()?.lowercase(java.util.Locale.ROOT)
            if (imdb != null && imdb.matches(Regex("tt[0-9]{5,15}"))) return "imdb:$imdb"
            val tmdb = item?.tmdbId?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            return "tmdb:$tmdb"
        }
    }
}
