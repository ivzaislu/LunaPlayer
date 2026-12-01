package com.lunaplayer.ui.controller

import android.os.Looper
import android.view.View
import android.view.ViewStub
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.lunaplayer.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PlaybackGestureOverlayTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun root(): FrameLayout = FrameLayout(context).apply {
        fun add(view: View, id: Int) {
            view.id = id
            view.visibility = View.GONE
            addView(view)
        }
        // Match player_seek_overlay.xml: the seek labels are children of the overlay.
        add(FrameLayout(context).apply {
            addView(TextView(context).apply { id = R.id.seek_delta })
            addView(TextView(context).apply { id = R.id.seek_target_time })
        }, R.id.seek_overlay)
        for (id in listOf(R.id.gesture_indicator_container,
            R.id.rewind_overlay, R.id.ffwd_overlay, R.id.overlay_swipe_prev, R.id.overlay_swipe_next)) {
            add(View(context), id)
        }
        for (id in listOf(R.id.gesture_text,
            R.id.rewind_text, R.id.ffwd_text, R.id.text_swipe_prev_title, R.id.text_swipe_prev_hint,
            R.id.text_swipe_next_title, R.id.text_swipe_next_hint)) {
            add(TextView(context), id)
        }
        for (id in listOf(R.id.gesture_icon, R.id.icon_swipe_prev, R.id.icon_swipe_next)) {
            add(ImageView(context), id)
        }
        add(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal), R.id.gesture_progress)
        for (id in listOf(R.id.card_swipe_prev, R.id.card_swipe_next)) {
            add(FrameLayout(context).apply {
                addView(ImageView(context).apply { this.id = R.id.swipe_poster_image })
            }, id)
        }
    }

    @Test
    fun `volume indicator is hidden after one second`() {
        val root = root()
        val overlay = PlaybackGestureOverlay(root) { it.toString() }
        try {
            overlay.showVolumeIndicator(42)
            val container = root.findViewById<View>(R.id.gesture_indicator_container)
            assertEquals(View.VISIBLE, container.visibility)
            assertEquals(42, root.findViewById<ProgressBar>(R.id.gesture_progress).progress)
            assertEquals(context.getString(R.string.percentage_int_format, 42),
                root.findViewById<TextView>(R.id.gesture_text).text.toString())
            overlay.hideGestureIndicatorDelayed()
            shadowOf(Looper.getMainLooper()).idleFor(999, TimeUnit.MILLISECONDS)
            assertEquals(View.VISIBLE, container.visibility)
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MILLISECONDS)
            assertEquals(View.GONE, container.visibility)
        } finally {
            overlay.release()
        }
    }

    @Test
    fun `double tap replaces direction and resets hide timer`() {
        val root = root()
        val overlay = PlaybackGestureOverlay(root) { it.toString() }
        try {
            overlay.showDoubleTapOverlay(true, 15)
            shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
            overlay.showDoubleTapOverlay(false, 30)
            assertEquals(View.GONE, root.findViewById<View>(R.id.ffwd_overlay).visibility)
            val rewind = root.findViewById<View>(R.id.rewind_overlay)
            assertEquals(View.VISIBLE, rewind.visibility)
            assertEquals("-30", root.findViewById<TextView>(R.id.rewind_text).text.toString())
            shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
            assertEquals(View.VISIBLE, rewind.visibility)
            shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
            assertEquals(View.GONE, rewind.visibility)
        } finally {
            overlay.release()
        }
    }

    @Test
    fun `immediate hide cancels previous timer and hides seek preview`() {
        val root = root()
        val overlay = PlaybackGestureOverlay(root) { "time:" + it }
        try {
            overlay.showDoubleTapOverlay(true, 15)
            overlay.showSeekOverlay(5000, 12000)
            assertEquals("time:12000", overlay.seekTargetText.text.toString())
            overlay.hideImmediately()
            assertEquals(View.GONE, overlay.seekOverlay.visibility)
            assertEquals(View.GONE, root.findViewById<View>(R.id.ffwd_overlay).visibility)
            overlay.showBrightnessIndicator(80)
            shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.gesture_indicator_container).visibility)
        } finally {
            overlay.release()
        }
    }
    @Test
    fun `swipe overlays are not inflated by regular controls or cleanup`() {
        val root = root()
        for (id in listOf(R.id.overlay_swipe_prev, R.id.overlay_swipe_next,
            R.id.icon_swipe_prev, R.id.icon_swipe_next, R.id.text_swipe_prev_title,
            R.id.text_swipe_prev_hint, R.id.text_swipe_next_title, R.id.text_swipe_next_hint,
            R.id.card_swipe_prev, R.id.card_swipe_next)) {
            root.removeView(root.findViewById<View>(id))
        }
        root.addView(ViewStub(context).apply {
            id = R.id.swipe_overlays_stub
            layoutResource = R.layout.player_swipe_overlays
        })
        val overlay = PlaybackGestureOverlay(root) { it.toString() }
        try {
            overlay.showVolumeIndicator(42)
            overlay.hideImmediately()
            overlay.animatePlaylistSwipeCancel(1000)
            assertNotNull(root.findViewById<View>(R.id.swipe_overlays_stub))
            assertNull(root.findViewById<View>(R.id.overlay_swipe_prev))
            overlay.updatePlaylistSwipe(400f, 1000, "Previous", false)
            assertNull(root.findViewById<View>(R.id.swipe_overlays_stub))
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.overlay_swipe_prev).visibility)
            assertEquals(View.GONE, root.findViewById<View>(R.id.overlay_swipe_next).visibility)
        } finally {
            overlay.release()
        }
    }

}
