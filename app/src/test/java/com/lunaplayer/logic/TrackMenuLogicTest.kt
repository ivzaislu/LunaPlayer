package com.lunaplayer.logic

import android.net.Uri
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.lunaplayer.R
import com.lunaplayer.model.JustPlusVoice
import com.lunaplayer.viewmodel.SUBTITLE_MENU_LOAD_FILE
import com.lunaplayer.viewmodel.TrackOption
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TrackMenuLogicTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun track(label: String) = TrackOption(
        Format.Builder().setLabel(label).setLanguage("en")
            .setSampleMimeType(MimeTypes.AUDIO_AAC).setChannelCount(2).build(),
        null, 1, null, 0
    )
    private val off = TrackOption(null, null, 0, null, 0, true)
    private fun voice(label: String) = JustPlusVoice(
        label, Uri.parse("https://example.org/video"), emptyList(), emptyList()
    )

    @Test
    fun `external voices hide single internal track`() {
        val options = listOf(off, track("Original"))
        val voices = listOf(voice("Studio A"), voice("Studio B"))
        val items = TrackMenuLogic.audioItems(context, options, 1, voices, "Studio B")
        assertEquals(2, TrackMenuLogic.audioCount(options, voices))
        assertEquals(listOf("voice:0", "voice:1"), items.map { it.id })
        assertEquals(voices[1], items.single { it.isSelected }.data)
    }

    @Test
    fun `multiple internal tracks follow external voices`() {
        val options = listOf(off, track("Original"), track("Commentary"))
        val voices = listOf(voice("Studio"))
        val items = TrackMenuLogic.audioItems(context, options, 2, voices, "Studio")
        assertEquals(3, TrackMenuLogic.audioCount(options, voices))
        assertEquals(listOf("voice:0", "0", "1", "2"), items.map { it.id })
        assertEquals(options[2], items.last().data)
        assertTrue(items.last().isSelected)
    }

    @Test
    fun `local file counts tracks without off item`() {
        val options = listOf(off, track("Original"))
        assertEquals(1, TrackMenuLogic.audioCount(options, emptyList()))
        assertEquals(listOf("0", "1"), TrackMenuLogic.audioItems(context, options, 0, emptyList(), null).map { it.id })
    }

    @Test
    fun `subtitle file action is always last`() {
        val items = TrackMenuLogic.subtitleItems(context, listOf(off), 0)
        assertEquals(listOf("0", SUBTITLE_MENU_LOAD_FILE), items.map { it.id })
        assertTrue(items.first().isSelected)
        assertEquals(context.getString(R.string.subtitle_load_file), items.last().title)
    }

    @Test
    fun `selection accepts changed checkmark but rejects replaced track`() {
        val original = TrackMenuLogic.audioItems(context, listOf(track("Original")), 0, emptyList(), null).single()
        assertTrue(TrackMenuLogic.containsSelection(listOf(original.copy(isSelected = false)), original))
        val replaced = TrackMenuLogic.audioItems(context, listOf(track("Commentary")), 0, emptyList(), null)
        assertFalse(TrackMenuLogic.containsSelection(replaced, original))
        assertFalse(TrackMenuLogic.containsSelection(emptyList(), original))
    }

    @Test
    fun `remembered audio respects signature priority`() {
        val a = track("Original")
        val b = track("Commentary")
        val options = listOf(off, a, b)
        val candidates = listOf("missing", TrackLogic.audioTrackSignature(b)!!, TrackLogic.audioTrackSignature(a)!!)
        assertEquals(2, TrackMenuLogic.rememberedAudioIndex(options, candidates))
        assertNull(TrackMenuLogic.rememberedAudioIndex(options, listOf("missing")))
        assertNull(TrackMenuLogic.rememberedAudioIndex(options, emptyList()))
    }
}
