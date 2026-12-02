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
    fun `early page uses same destination priority as navigation`() {
        assertEquals(R.layout.luna_settings_page_playback,
            SettingsNavigationController.initialPageLayout(null, 0))
        assertEquals(R.layout.luna_settings_page_app,
            SettingsNavigationController.initialPageLayout(null, R.id.item_update))
        val saved = Bundle().apply {
            putInt("settings_section", R.id.section_network)
            putInt("settings_category", 0)
        }
        assertEquals(R.layout.luna_settings_page_playback,
            SettingsNavigationController.initialPageLayout(saved, R.id.item_update))
        val legacy = Bundle().apply { putInt("settings_category", 999) }
        assertEquals(R.layout.luna_settings_page_app,
            SettingsNavigationController.initialPageLayout(legacy, 0))
    }

    @Test
    fun `embedded navigation only uses its own container`() {
        val lifecycle = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = lifecycle.get()
        val host = android.widget.FrameLayout(activity)
        // Simulate a player containing unrelated views outside the dashboard.
        val outside = LinearLayout(activity).apply { id = R.id.settings_categories }
        host.addView(outside)
        val dashboard = activity.layoutInflater.inflate(R.layout.activity_global_settings, host, false)
        host.addView(dashboard)
        activity.setContentView(host)
        val navigation = SettingsNavigationController(activity, root = dashboard, openedAt = 0L)
        try {
            navigation.setup(null)
            val rail = dashboard.findViewById<LinearLayout>(R.id.settings_categories)
            assertEquals(0, outside.childCount)
            assertEquals(7, rail.childCount)
            rail.getChildAt(3).performClick()
            assertEquals(View.VISIBLE, dashboard.findViewById<View>(R.id.section_audio).visibility)
            assertEquals(View.GONE, dashboard.findViewById<View>(R.id.section_playback).visibility)
        } finally {
            navigation.release()
            lifecycle.pause().stop().destroy()
        }
    }

    @Test
    fun `hidden dashboard ignores navigation and reopens without rebinding pages`() {
        val lifecycle = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = lifecycle.get()
        activity.setContentView(R.layout.activity_global_settings)
        val created = mutableListOf<Int>()
        val navigation = SettingsNavigationController(activity) { created.add(it) }
        try {
            navigation.setup(null)
            val rail = activity.findViewById<LinearLayout>(R.id.settings_categories)
            val playback = activity.findViewById<View>(R.id.section_playback)
            rail.getChildAt(3).performClick()
            val audio = activity.findViewById<View>(R.id.section_audio)
            navigation.suspendPresentation()
            rail.getChildAt(6).performClick()
            assertNull(activity.findViewById<View>(R.id.section_app))
            navigation.resumePresentation(100L, 0) {}
            assertSame(playback, activity.findViewById<View>(R.id.section_playback))
            assertEquals(View.VISIBLE, playback.visibility)
            rail.getChildAt(3).performClick()
            assertSame(audio, activity.findViewById<View>(R.id.section_audio))
            assertEquals(listOf(R.id.section_playback, R.id.section_audio), created)
        } finally {
            navigation.release()
            lifecycle.pause().stop().destroy()
        }
    }

    @Test
    fun `all categories are present and click switches only the visible page`() {
        withScreen(null) { activity, navigation ->
            val rail = activity.findViewById<LinearLayout>(R.id.settings_categories)
            assertEquals(7, rail.childCount)
            val content = activity.findViewById<LinearLayout>(R.id.settings_content)
            assertEquals(1, content.childCount)
            assertNull(activity.findViewById<View>(R.id.section_audio))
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
            assertEquals(2, content.childCount)
            val audio = activity.findViewById<View>(R.id.section_audio)
            rail.getChildAt(0).performClick()
            rail.getChildAt(3).performClick()
            assertSame(audio, activity.findViewById<View>(R.id.section_audio))
            assertEquals(2, content.childCount)
        }
    }

    @Test
    fun `removed network section restores playback instead of another category`() {
        val saved = Bundle().apply {
            putInt("settings_section", R.id.section_network)
            putInt("settings_category", 0)
        }
        withScreen(saved) { activity, _ ->
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.section_playback).visibility)
            assertNull(activity.findViewById<View>(R.id.section_network))
            assertEquals(1, activity.findViewById<LinearLayout>(R.id.settings_content).childCount)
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

    @Test
    fun `direct focus creates only destination page and binds once`() {
        val lifecycle = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = lifecycle.get()
        activity.setContentView(R.layout.activity_global_settings)
        val created = mutableListOf<Int>()
        val navigation = SettingsNavigationController(activity) { created.add(it) }
        try {
            navigation.setup(null, R.id.item_reset_settings)
            assertEquals(listOf(R.id.section_app), created)
            assertNotNull(activity.findViewById<View>(R.id.item_reset_settings))
            assertNull(activity.findViewById<View>(R.id.section_playback))
            val rail = activity.findViewById<LinearLayout>(R.id.settings_categories)
            rail.getChildAt(0).performClick()
            rail.getChildAt(6).performClick()
            assertEquals(listOf(R.id.section_app, R.id.section_playback), created)
        } finally {
            navigation.release()
            lifecycle.pause().stop().destroy()
        }
    }
    @Test
    fun `late async page does not bind or replace newer selection`() {
        val lifecycle = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = lifecycle.get()
        activity.setContentView(R.layout.activity_global_settings)
        val requests = ArrayDeque<Pair<Int, () -> Unit>>()
        val created = mutableListOf<Int>()
        val navigation = SettingsNavigationController(
            activity,
            inflatePage = { layout, parent, done ->
                requests.addLast(layout to {
                    done(activity.layoutInflater.inflate(layout, parent, false) as android.view.ViewGroup)
                })
            },
            onPageCreated = { created.add(it) }
        )
        try {
            navigation.setup(null)
            val rail = activity.findViewById<LinearLayout>(R.id.settings_categories)
            assertEquals(1, requests.size)
            assertTrue(created.isEmpty())
            rail.getChildAt(3).performClick()
            assertEquals(1, requests.size)
            requests.removeFirst().second()
            assertTrue(created.isEmpty())
            assertEquals(R.layout.luna_settings_page_audio, requests.first().first)
            requests.removeFirst().second()
            assertEquals(listOf(R.id.section_audio), created)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.section_audio).visibility)
            assertNull(activity.findViewById<View>(R.id.section_playback))
            assertTrue(rail.getChildAt(3).isSelected)
            navigation.release()
            while (requests.isNotEmpty()) requests.removeFirst().second()
            assertEquals(listOf(R.id.section_audio), created)
        } finally {
            navigation.release()
            lifecycle.pause().stop().destroy()
        }
    }


    @Test
    fun `moved and new preferences route to their actual category`() {
        for (id in listOf(R.id.item_skip_intro_mode, R.id.item_online_segment_search,
            R.id.item_auto_advance, R.id.item_episode_preload)) {
            assertEquals(R.layout.luna_settings_page_playback,
                SettingsNavigationController.initialPageLayout(null, id))
        }
        assertEquals(R.layout.luna_settings_page_control,
            SettingsNavigationController.initialPageLayout(null, R.id.item_live_mode))
        assertEquals(R.layout.luna_settings_page_playback,
            SettingsNavigationController.initialPageLayout(null, R.id.item_buffer_size))
        assertEquals(R.layout.luna_settings_page_playback,
            SettingsNavigationController.initialPageLayout(null, R.id.item_buffer_mode))
    }

    @Test
    fun `playback layout has one skip row and both playback toggles`() {
        val lifecycle = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val inflater = lifecycle.get().layoutInflater
            val playback = inflater.inflate(R.layout.luna_settings_page_playback, null, false)
            assertNotNull(playback.findViewById<View>(R.id.item_skip_intro_mode))
            assertNotNull(playback.findViewById<View>(R.id.item_online_segment_search))
            assertNotNull(playback.findViewById<View>(R.id.item_auto_advance))
            assertNotNull(playback.findViewById<View>(R.id.item_episode_preload))
            assertNull(playback.findViewById<View>(R.id.item_live_mode))
            val network = inflater.inflate(R.layout.luna_settings_page_network, null, false)
            assertNull(network.findViewById<View>(R.id.item_online_segment_search))
            assertNull(network.findViewById<View>(R.id.item_buffer_size))
            assertNotNull(playback.findViewById<View>(R.id.item_buffer_mode))
            assertEquals(View.GONE, playback.findViewById<View>(R.id.item_buffer_size).visibility)
            val controls = inflater.inflate(R.layout.luna_settings_page_control, null, false)
            assertNotNull(controls.findViewById<View>(R.id.item_live_mode))
        } finally {
            lifecycle.pause().stop().destroy()
        }
    }

    @Test
    fun `interface timers and zoom route to correct pages`() {
        for (id in listOf(R.id.item_osd_timeout, R.id.item_pause_dim_delay)) {
            assertEquals(R.layout.luna_settings_page_ui,
                SettingsNavigationController.initialPageLayout(null, id))
        }
        assertEquals(R.layout.luna_settings_page_video,
            SettingsNavigationController.initialPageLayout(null, R.id.item_remember_zoom))
    }

    @Test
    fun `new video preferences route to video page`() {
        for (id in listOf(R.id.item_default_resize_mode, R.id.item_default_zoom_scale,
            R.id.item_default_aspect_ratio, R.id.item_video_statistics)) {
            assertEquals(R.layout.luna_settings_page_video,
                SettingsNavigationController.initialPageLayout(null, id))
        }
    }

    @Test
    fun `new sound preferences route to audio page`() {
        for (id in listOf(R.id.item_just_plus_dub_memory, R.id.item_clear_audio_memory,
            R.id.item_sound_leveling)) {
            assertEquals(R.layout.luna_settings_page_audio,
                SettingsNavigationController.initialPageLayout(null, id))
        }
    }

    @Test
    fun `subtitle memory and language restriction route to subtitles page`() {
        for (id in listOf(R.id.item_subtitle_memory, R.id.item_subtitle_strict_language)) {
            assertEquals(R.layout.luna_settings_page_subtitles,
                SettingsNavigationController.initialPageLayout(null, id))
        }
    }

    @Test
    fun `remote and seeking preferences route to controls page`() {
        for (id in listOf(R.id.item_down_action, R.id.item_seek_back, R.id.item_seek_forward,
            R.id.item_arrow_seek_mode, R.id.item_seek_acceleration, R.id.item_seek_first_arrow)) {
            assertEquals(R.layout.luna_settings_page_control,
                SettingsNavigationController.initialPageLayout(null, id))
        }
    }

    @Test
    fun `application maintenance and version card route to application page`() {
        for (id in listOf(R.id.item_clear_cache, R.id.item_clear_history, R.id.item_about)) {
            assertEquals(R.layout.luna_settings_page_app,
                SettingsNavigationController.initialPageLayout(null, id))
        }
    }
}
