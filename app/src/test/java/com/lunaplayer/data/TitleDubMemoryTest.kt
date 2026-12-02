package com.lunaplayer.data

import android.content.Context
import android.net.Uri
import com.lunaplayer.logic.JustPlusTrackLogic
import com.lunaplayer.logic.JustPlusVariantLogic
import com.lunaplayer.model.JustPlusItem
import com.lunaplayer.model.JustPlusVoice
import com.lunaplayer.model.JustPlusTrackRequest
import com.lunaplayer.model.MediaItem
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TitleDubMemoryTest {
    private val context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("global_prefs", Context.MODE_PRIVATE)
    private fun meta(imdb: String? = "tt1234567", tmdb: String? = "42",
                     uri: String = "https://example.com/episode1", voice: String? = null) =
        JustPlusItem(Uri.parse(uri), "Series", null, null, null, imdb, tmdb, 1, 1, null,
            null, emptyList(), emptyList(), voice)

    private val lost = JustPlusTrackLogic.Track(2, 1, "rus", "LostFilm")
    private val original = JustPlusTrackLogic.Track(1, 0, "rus", "Original", selected = true)

    @Test
    fun `memory survives new store and episode URL but does not store progress or URL`() {
        val store = TitleDubMemory(prefs)
        store.rememberVoice(meta(), "MVO | LostFilm")
        store.rememberAudio(meta(voice = "MVO | LostFilm"), lost)
        val restored = TitleDubMemory(prefs).get(meta(uri = "https://new.example/episode2").copy(episode = 2))
        assertEquals("MVO | LostFilm", restored?.voice?.label)
        assertEquals("LostFilm", restored?.audio?.label)
        assertEquals("rus", restored?.audio?.language)
        assertEquals("MVO | LostFilm", restored?.audio?.voiceLabel)
        val json = prefs.getString(TitleDubMemory.PREF_KEY, "")!!
        assertFalse(json.contains("https://"))
        assertNull(store.get(meta("tt7654321")))
        assertEquals("tmdb:42", TitleDubMemory.key(meta(imdb = null)))
        assertNull(TitleDubMemory.key(meta("invalid", null)))
    }

    @Test
    fun `explicit caller choice beats title memory but remembered dub beats default`() {
        val store = TitleDubMemory(prefs)
        store.rememberAudio(meta(), lost)
        val memory = store.get(meta())?.audio
        val tracks = listOf(original, lost)
        val empty = JustPlusTrackRequest()
        assertEquals(JustPlusTrackLogic.Choice(2, "remembered"),
            JustPlusTrackLogic.choose(tracks, empty, empty, false, null, remembered = memory))
        assertEquals(JustPlusTrackLogic.Choice(1, "index"),
            JustPlusTrackLogic.choose(tracks, empty, JustPlusTrackRequest(index = 0), false, null, remembered = memory))
        assertEquals(JustPlusTrackLogic.Choice(1, "viewer"),
            JustPlusTrackLogic.choose(tracks, empty, empty, false, JustPlusTrackLogic.pick(original, tracks), remembered = memory))
    }

    @Test
    fun `habit is restricted to language and automatic choice does not overwrite manual`() {
        val store = TitleDubMemory(prefs)
        store.rememberAudio(meta(), lost)
        store.rememberAudio(meta("tt1234568"), lost)
        store.rememberAudio(meta("tt1234569"), original)
        store.rememberAudio(meta(), original, manual = false)
        assertEquals(listOf("LostFilm", "Original"), store.audioHabits("rus"))
        assertTrue(store.audioHabits("eng").isEmpty())
        assertEquals("LostFilm", store.get(meta())?.audio?.label)
        val tracks = listOf(original, lost, JustPlusTrackLogic.Track(3, 2, "eng", "LostFilm"))
        val choice = JustPlusTrackLogic.choose(tracks, JustPlusTrackRequest(languages = listOf("rus")),
            JustPlusTrackRequest(), false, null, habits = store::audioHabits)
        assertEquals(JustPlusTrackLogic.Choice(2, "languages"), choice)
        val english = JustPlusTrackLogic.choose(tracks, JustPlusTrackRequest(languages = listOf("eng")),
            JustPlusTrackRequest(), false, null, habits = store::audioHabits)
        assertEquals(JustPlusTrackLogic.Choice(3, "languages"), english)
    }

    @Test
    fun `voice memory uses new stream and cannot override selected voice`() {
        val a = JustPlusVoice("Original", Uri.parse("https://example.com/a"), emptyList(), emptyList())
        val b = JustPlusVoice("MVO | LostFilm", Uri.parse("https://example.com/b"), emptyList(), emptyList())
        val item = MediaItem(a.uri, uuid = "same", justPlus = meta().copy(voices = listOf(a,b), voiceLabel = a.label))
        val memory = TitleDubMemory.Voice("LostFilm", "rus")
        val chosen = JustPlusVariantLogic.initialVoice(item, memory, emptyList()) { emptyList() }.first
        assertEquals(b.uri, chosen.uri)
        assertEquals(item.uuid, chosen.uuid)
        val explicit = item.copy(justPlus = item.justPlus?.copy(voices = listOf(a.copy(selected = true), b)))
        assertEquals(explicit, JustPlusVariantLogic.initialVoice(explicit, memory, emptyList()) { emptyList() }.first)
    }

    @Test
    fun `playlist voice snapshot keeps choices consistent and new snapshot sees updates`() {
        val store = TitleDubMemory(prefs)
        store.rememberVoice(meta(), "MVO | LostFilm")
        val snapshot = store.voiceSnapshot()
        val secondEpisode = meta(uri = "https://new.example/episode2").copy(episode = 2)
        assertEquals(store.get(secondEpisode)?.voice, snapshot.get(secondEpisode))
        val language = snapshot.get(secondEpisode)?.language ?: error("Expected language")
        assertEquals(store.voiceHabits(language), snapshot.habits(language))
        store.rememberVoice(meta(), "Original")
        assertEquals("MVO | LostFilm", snapshot.get(secondEpisode)?.label)
        assertEquals("Original", store.voiceSnapshot().get(secondEpisode)?.label)
    }

    @Test
    fun `store retains only 300 titles and refreshes repeated manual choice`() {
        val store = TitleDubMemory(prefs)
        for (i in 0 until 300) store.rememberVoice(meta(imdb = null, tmdb = (i + 1).toString()), "Original")
        store.rememberVoice(meta(imdb = null, tmdb = "1"), "Original")
        store.rememberVoice(meta(imdb = null, tmdb = "301"), "New")
        assertEquals(300, store.entries().size)
        assertNotNull(store.get(meta(imdb = null, tmdb = "1")))
        assertNull(store.get(meta(imdb = null, tmdb = "2")))
    }

    @Test
    fun `disabled dubbing memory neither reads nor writes persisted choices`() {
        val store = TitleDubMemory(prefs)
        store.rememberVoice(meta(), "MVO | LostFilm")
        store.rememberAudio(meta(), lost)
        val saved = prefs.getString(TitleDubMemory.PREF_KEY, null)
        assertNotNull(saved)
        prefs.edit().putBoolean(TitleDubMemory.ENABLED_KEY, false).apply()
        assertNull(store.get(meta()))
        assertNull(store.voiceSnapshot().get(meta()))
        assertTrue(store.audioHabits("rus").isEmpty())
        store.rememberVoice(meta(), "Original")
        store.rememberAudio(meta(), original)
        assertEquals(saved, prefs.getString(TitleDubMemory.PREF_KEY, null))
        prefs.edit().putBoolean(TitleDubMemory.ENABLED_KEY, true).apply()
        assertEquals("MVO | LostFilm", store.get(meta())?.voice?.label)
        assertEquals("LostFilm", store.get(meta())?.audio?.label)
    }
}
