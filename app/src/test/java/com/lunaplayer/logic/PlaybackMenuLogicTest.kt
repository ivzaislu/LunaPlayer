package com.lunaplayer.logic

import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.viewmodel.SPEED_MENU_CUSTOM
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlaybackMenuLogicTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `quick menu preserves order labels and segment settings`() {
        val items = PlaybackMenuLogic.mainItems(
            context, "Studio", "en", 3, 2, 1.25f,
            SettingsRepository.SEGMENT_SKIP_MANUAL, SettingsRepository.SEGMENT_SKIP_AUTO, true
        )
        assertEquals(listOf("audio", "subtitles", "segments", "sound", "speed", "global_settings"), items.map { it.id })
        assertEquals(context.getString(R.string.menu_audio_title, 3), items[0].title)
        assertEquals("Studio", items[0].description)
        assertEquals("en", items[1].description)
        assertEquals(context.getString(R.string.skip_mode_manual) + " / " + context.getString(R.string.skip_mode_auto), items[2].description)
        assertEquals(context.getString(R.string.luna_sound_leveling_on), items[3].description)
        assertEquals("1.25x", items[4].description)
    }

    @Test
    fun `segment modes select exactly the requested value`() {
        for (mode in SettingsRepository.SEGMENT_SKIP_OFF..SettingsRepository.SEGMENT_SKIP_AUTO) {
            val items = PlaybackMenuLogic.segmentModeItems(context, mode)
            assertEquals(listOf("0", "1", "2"), items.map { it.id })
            assertEquals(mode.toString(), items.single { it.isSelected }.id)
        }
        val sections = PlaybackMenuLogic.segmentItems(context, SettingsRepository.SEGMENT_SKIP_OFF, SettingsRepository.SEGMENT_SKIP_AUTO)
        assertEquals(listOf("intro", "credits"), sections.map { it.id })
        assertEquals(context.getString(R.string.skip_mode_off), sections[0].description)
        assertEquals(context.getString(R.string.skip_mode_auto), sections[1].description)
    }

    @Test
    fun `sound choice reflects current setting`() {
        for (enabled in listOf(false, true)) {
            val items = PlaybackMenuLogic.soundItems(context, enabled)
            assertEquals(if (enabled) "on" else "off", items.single { it.isSelected }.id)
            assertEquals(context.getString(R.string.luna_sound_leveling_desc), items.last().description)
        }
    }

    @Test
    fun `speed menu preserves preset and default markers`() {
        val items = PlaybackMenuLogic.speedItems(context, 1.25f, 1.0f, 1.1f)
        assertEquals("1.25x", items.single { it.isSelected }.title)
        assertEquals(context.getString(R.string.playback_speed_default_mark), items.single { it.id == "1.0" }.description)
        assertEquals(1.1f, items.single { it.id == SPEED_MENU_CUSTOM }.data)
    }

    @Test
    fun `custom speed shows current value and custom default marker`() {
        val items = PlaybackMenuLogic.speedItems(context, 1.1f, 1.15f, 1.2f)
        val selected = items.single { it.isSelected }
        assertEquals(SPEED_MENU_CUSTOM, selected.id)
        assertEquals(1.1f, selected.data)
        assertEquals("1.10x · " + context.getString(R.string.playback_speed_default_mark), selected.description)
    }
}
