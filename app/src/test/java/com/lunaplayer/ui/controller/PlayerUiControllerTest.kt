package com.lunaplayer.ui.controller

import android.view.LayoutInflater
import android.view.ContextThemeWrapper
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlayerUiControllerTest {
    @Test
    fun `hidden playback panel renders latest progress on first show`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        try {
            ui.hideControls()
            ui.seekBar.max = 10000
            val before = ui.seekBar.progress
            ui.updateSeekProgress(1500)
            ui.updateSeekProgress(4500)
            ui.updateBufferedProgress(7000)
            ui.updateBufferDisplay(70, SettingsRepository.BUFFER_DISPLAY_OFF, null)
            assertEquals(before, ui.seekBar.progress)
            ui.showControls()
            assertEquals(4500, ui.seekBar.progress)
            assertEquals(7000, ui.seekBar.secondaryProgress)
            ui.updateSeekProgress(5000)
            assertEquals(5000, ui.seekBar.progress)
        } finally {
            ui.releaseArtwork()
        }
    }
}
