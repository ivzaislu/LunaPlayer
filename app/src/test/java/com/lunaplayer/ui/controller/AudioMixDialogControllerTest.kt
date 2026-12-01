package com.lunaplayer.ui.controller

import android.os.Looper
import android.widget.Button
import android.widget.SeekBar
import androidx.activity.ComponentActivity
import com.lunaplayer.R
import com.lunaplayer.logic.AudioMixerLogic
import com.lunaplayer.viewmodel.GlobalSettingsViewModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class AudioMixDialogControllerTest {
    @Test
    fun `replacement and teardown release window observers immediately`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val model = GlobalSettingsViewModel(activity.get().application)
        val controller = AudioMixDialogController()
        try {
            val first = controller.show(activity.get(), model)
            assertTrue(first.isShowing)
            assertTrue(model.mixParams.hasObservers())
            assertTrue(model.mixPresetId.hasObservers())
            val second = controller.show(activity.get(), model)
            assertFalse(first.isShowing)
            assertTrue(second.isShowing)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(model.mixParams.hasObservers())
            controller.dismiss()
            assertFalse(second.isShowing)
            assertFalse(model.mixParams.hasObservers())
            assertFalse(model.mixPresetId.hasObservers())
        } finally {
            controller.dismiss()
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun `preset changes update slider editability and normal close releases observers`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val model = GlobalSettingsViewModel(activity.get().application)
        val controller = AudioMixDialogController()
        val original = model.repository.getMixPreset()
        try {
            model.setMixPreset(AudioMixerLogic.MixPreset.STANDARD.id)
            val window = controller.show(activity.get(), model)
            val front = window.findViewById<SeekBar>(R.id.seek_front)
            val reset = window.findViewById<Button>(R.id.btn_reset)
            assertFalse(front.isEnabled)
            assertFalse(reset.isEnabled)
            assertEquals(100, front.progress)
            model.setMixPreset(AudioMixerLogic.MixPreset.CUSTOM.id)
            assertTrue(front.isEnabled)
            assertTrue(reset.isEnabled)
            window.findViewById<Button>(R.id.btn_close).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(window.isShowing)
            assertFalse(model.mixParams.hasObservers())
            assertFalse(model.mixPresetId.hasObservers())
        } finally {
            controller.dismiss()
            model.setMixPreset(original)
            activity.pause().stop().destroy()
        }
    }
}
