package com.lunaplayer.ui.controller

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.lunaplayer.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsNavigationControllerTest {
    private fun withScreen(saved: Bundle?, block: (ComponentActivity, SettingsNavigationController) -> Unit) {
        val lifecycle = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = lifecycle.get()
        activity.setContentView(R.layout.activity_global_settings)
        val navigation = SettingsNavigationController(activity)
        try {
            navigation.setup(saved)
            navigation.startTrackingFocus()
            block(activity, navigation)
        } finally {
            navigation.release()
            lifecycle.pause().stop().destroy()
        }
    }

    @Test
    fun `all categories are present and click switches only the visible page`() {
        withScreen(null) { activity, navigation ->
            val rail = activity.findViewById<LinearLayout>(R.id.settings_categories)
            assertEquals(8, rail.childCount)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.section_playback).visibility)
            rail.getChildAt(3).performClick()
            assertEquals(View.GONE, activity.findViewById<View>(R.id.section_playback).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.section_audio).visibility)
            assertEquals(activity.getString(R.string.settings_cat_audio),
                activity.findViewById<TextView>(R.id.settings_category_heading).text.toString())
            assertTrue(rail.getChildAt(3).isSelected)
            assertFalse(rail.getChildAt(0).isSelected)
            val state = Bundle()
            navigation.saveState(state)
            assertEquals(R.id.section_audio, state.getInt("settings_section"))
            assertEquals(3, state.getInt("settings_category"))
        }
    }

    @Test
    fun `saved section takes priority over old category index`() {
        val saved = Bundle().apply {
            putInt("settings_section", R.id.section_network)
            putInt("settings_category", 0)
        }
        withScreen(saved) { activity, _ ->
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.section_network).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.section_playback).visibility)
        }
    }

    @Test
    fun `legacy category index is clamped and release detaches rail listeners`() {
        val saved = Bundle().apply { putInt("settings_category", 999) }
        withScreen(saved) { activity, navigation ->
            val rail = activity.findViewById<LinearLayout>(R.id.settings_categories)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.section_app).visibility)
            navigation.release()
            rail.getChildAt(0).performClick()
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.section_app).visibility)
        }
    }
}
