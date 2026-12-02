package com.lunaplayer.logic

import com.lunaplayer.model.JustPlusTrackRequest
import org.junit.Assert.*
import org.junit.Test

class JustPlusTrackLogicTest {
    private val tracks = listOf(
        JustPlusTrackLogic.Track(1, 0, "rus", "Original", selected = true),
        JustPlusTrackLogic.Track(2, 1, "ru", "MVO | LostFilm [AC3]"),
        JustPlusTrackLogic.Track(3, 2, "ukr", "LostFilm", supported = false),
        JustPlusTrackLogic.Track(4, 3, "uk", "Dub")
    )
    private val empty = JustPlusTrackRequest()

    @Test
    fun `index with contradictory label falls through to label`() {
        val choice = JustPlusTrackLogic.choose(tracks, JustPlusTrackRequest(index = 0, label = "LostFilm"),
            empty, false, null)
        assertEquals(JustPlusTrackLogic.Choice(2, "label"), choice)
        assertFalse(JustPlusTrackLogic.labelMatches("Studio", "NewStudio"))
    }

    @Test
    fun `unsupported track retains index but cannot be chosen`() {
        val choice = JustPlusTrackLogic.choose(tracks,
            JustPlusTrackRequest(index = 2, languages = listOf("ukr")), empty, false, null)
        assertEquals(JustPlusTrackLogic.Choice(4, "languages"), choice)
    }

    @Test
    fun `ordinal is guarded by language count`() {
        val request = JustPlusTrackRequest(languages = listOf("rus"), ordinal = 1, count = 2)
        assertEquals("language_ordinal", JustPlusTrackLogic.choose(tracks, request, empty, false, null)?.reason)
        assertEquals("languages", JustPlusTrackLogic.choose(tracks, request.copy(count = 3), empty, false, null)?.reason)
    }

    @Test
    fun `viewer wins over caller and selected subtitle wins over root off`() {
        val viewer = JustPlusTrackLogic.pick(tracks[1], tracks)
        assertEquals(JustPlusTrackLogic.Choice(2, "viewer"),
            JustPlusTrackLogic.choose(tracks, JustPlusTrackRequest(index = 0), empty, false, viewer))
        assertEquals(JustPlusTrackLogic.Choice(2, "selected"),
            JustPlusTrackLogic.choose(tracks, empty, JustPlusTrackRequest(index = -1), true, null, setOf(2)))
        assertEquals(JustPlusTrackLogic.Choice(0, "languages"),
            JustPlusTrackLogic.choose(tracks, JustPlusTrackRequest(languages = emptyList()), empty, true, null, setOf(2)))
    }

    @Test
    fun `language normalization and reporting preserve media index and ordinal`() {
        assertEquals("rus", JustPlusTrackLogic.normalizeLanguage("RU-ru"))
        assertEquals("deu", JustPlusTrackLogic.normalizeLanguage("ger"))
        assertNull(JustPlusTrackLogic.normalizeLanguage("zz"))
        val report = requireNotNull(JustPlusTrackLogic.report(tracks[1], tracks, "label", false))
        assertEquals(1, report.index)
        assertEquals(1, report.ordinal)
        assertEquals(2, report.count)
        assertEquals(-1, JustPlusTrackLogic.report(null, tracks, "index", true)?.index)
    }

    @Test
    fun `explicit subtitle request beats inherited choice for next episode`() {
        val subtitles = listOf(
            JustPlusTrackLogic.Track(1, 0, "rus", "Russian", subtitle = true),
            JustPlusTrackLogic.Track(2, 1, "eng", "English", subtitle = true)
        )
        val off = JustPlusTrackLogic.pick(null, subtitles)
        assertEquals(JustPlusTrackLogic.Choice(2, "index"),
            JustPlusTrackLogic.choose(subtitles, JustPlusTrackRequest(index = 1),
                JustPlusTrackRequest(), true, off, preferExplicitSubtitle = true))
        assertEquals(JustPlusTrackLogic.Choice(0, "viewer"),
            JustPlusTrackLogic.choose(subtitles, JustPlusTrackRequest(),
                JustPlusTrackRequest(), true, off, preferExplicitSubtitle = true))
    }
}
