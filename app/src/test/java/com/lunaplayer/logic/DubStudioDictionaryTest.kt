package com.lunaplayer.logic

import com.lunaplayer.model.JustPlusTrackRequest
import org.junit.Assert.*
import org.junit.Test

class DubStudioDictionaryTest {
    @Test
    fun `studio aliases match with technical tags and punctuation`() {
        assertTrue(JustPlusTrackLogic.labelMatches("Rezka", "HDrezka Studio [AC3]"))
        assertTrue(JustPlusTrackLogic.labelMatches("RezkaStudio", "MVO | HD Rezka"))
        assertTrue(JustPlusTrackLogic.labelMatches("Кураж-Бамбей", "КУРАЖ БАМБЕЙ"))
        assertTrue(JustPlusTrackLogic.labelMatches("AniLibria.TV", "Ani Libria"))
        assertTrue(JustPlusTrackLogic.labelMatches("VoiceProject", "Voice Project Studio"))
    }

    @Test
    fun `different studios and ambiguous names never match`() {
        assertFalse(JustPlusTrackLogic.labelMatches("NovaFilm", "Novamedia"))
        assertFalse(JustPlusTrackLogic.labelMatches("Studio", "NewStudio"))
        assertFalse(JustPlusTrackLogic.labelMatches("Rezka", "NewRezka"))
        assertFalse(JustPlusTrackLogic.labelMatches("LostFilm", "LostFilm + AlexFilm"))
        assertNull(DubStudioDictionary.identify("LostFilm + AlexFilm"))
    }

    @Test
    fun `special cuts and language labels stay distinct`() {
        assertFalse(JustPlusTrackLogic.labelMatches("Rezka", "HDrezka Studio 18+"))
        assertTrue(JustPlusTrackLogic.labelMatches("Rezka 18+", "HDrezka Studio 18 plus"))
        assertFalse(JustPlusTrackLogic.labelMatches("HDrezka | ru", "Rezka | uk"))
        assertFalse(JustPlusTrackLogic.labelMatches("Full", "Full Forced"))
        assertFalse(JustPlusTrackLogic.labelMatches("LostFilm", "LostFilm Commentary"))
        assertTrue(JustPlusTrackLogic.labelMatches("Дубляж", "Dub | LostFilm"))
        assertTrue(JustPlusTrackLogic.labelMatches("MVO", "MVO | LostFilm"))
    }

    @Test
    fun `explicit language beats studio inference and subtitles do not infer studio language`() {
        assertEquals("rus", JustPlusTrackLogic.voiceLanguage("MVO | LostFilm"))
        assertEquals("ukr", JustPlusTrackLogic.voiceLanguage("LostFilm | Українська"))
        assertNull(JustPlusTrackLogic.voiceLanguage("HDrezka Studio"))
        val track = JustPlusTrackLogic.Track(1, 0, "uk", "LostFilm")
        assertEquals("ukr", JustPlusTrackLogic.inferredLanguage(track))
        assertNull(JustPlusTrackLogic.inferredLanguage(track.copy(language = "und", subtitle = true)))
    }

    @Test
    fun `missing named viewer track does not select a different dub by ordinal`() {
        val viewer = JustPlusTrackLogic.Pick("LostFilm", "rus", 0)
        val tracks = listOf(JustPlusTrackLogic.Track(1, 0, "ru", "AlexFilm", selected = true),
            JustPlusTrackLogic.Track(2, 1, "ru", "HDrezka Studio"))
        assertNull(JustPlusTrackLogic.resolvePick(viewer, tracks, false))
        val choice = JustPlusTrackLogic.choose(tracks, JustPlusTrackRequest(label = "Rezka"),
            JustPlusTrackRequest(), false, viewer)
        assertEquals(JustPlusTrackLogic.Choice(2, "label"), choice)
    }
}
