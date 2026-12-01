package com.lunaplayer.ui.controller

import android.app.Activity
import android.os.Looper
import android.widget.SeekBar
import android.widget.TextView
import com.lunaplayer.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PlaybackLevelDialogTest {
    @Test
    fun `initial progress is clamped without applying settings`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val controller = PlaybackLevelDialog()
        val changes = mutableListOf<Int>()
        try {
            val window = controller.show(activity.get(), 10, 99, { "Value: $it" }, { changes.add(it) }, {})
            assertTrue(controller.isShowing)
            assertEquals(10, window.findViewById<SeekBar>(R.id.seek_zoom).progress)
            assertEquals("Value: 10", window.findViewById<TextView>(R.id.dialog_title).text.toString())
            assertTrue(changes.isEmpty())
        } finally {
            controller.dismissSilently()
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun `replacement and teardown do not invoke old dismissal callbacks`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val controller = PlaybackLevelDialog()
        var firstDismissals = 0
        var secondDismissals = 0
        try {
            val first = controller.show(activity.get(), 10, 2, { "$it" }, {}, { firstDismissals++ })
            val second = controller.show(activity.get(), 10, 4, { "$it" }, {}, { secondDismissals++ })
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(first.isShowing)
            assertTrue(second.isShowing)
            assertEquals(0, firstDismissals)
            controller.dismissSilently()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(controller.isShowing)
            assertEquals(0, secondDismissals)
        } finally {
            controller.dismissSilently()
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun `normal dismissal invokes callback once and releases current window`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val controller = PlaybackLevelDialog()
        var dismissals = 0
        try {
            val window = controller.show(activity.get(), 10, 4, { "$it" }, {}, { dismissals++ })
            window.dismiss()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(controller.isShowing)
            assertEquals(1, dismissals)
            controller.dismissSilently()
            assertEquals(1, dismissals)
        } finally {
            controller.dismissSilently()
            activity.pause().stop().destroy()
        }
    }
}
