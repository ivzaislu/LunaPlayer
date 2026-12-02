package com.lunaplayer.ui.controller

import android.view.LayoutInflater
import android.view.ContextThemeWrapper
import android.widget.TextView
import android.widget.ProgressBar
import androidx.core.view.isVisible
import com.lunaplayer.ui.PlayerArtwork
import androidx.media3.common.PlaybackException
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
    fun `prepared OSD panels keep original parents positions and layout parameters`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val inflater = LayoutInflater.from(context)
        val root = inflater.inflate(R.layout.player_fragment, null, false) as android.view.ViewGroup
        val prepared = inflater.inflate(R.layout.player_osd_panels, null, false) as android.view.ViewGroup
        val top = prepared.findViewById<android.view.View>(R.id.top_info_panel)
        val controls = prepared.findViewById<android.view.View>(R.id.playback_controls)
        val marker = root.findViewById<android.view.View>(R.id.player_osd_placeholder)
        val index = root.indexOfChild(marker)
        val topParams = top.layoutParams
        val controlsParams = controls.layoutParams
        StartupOsdInflater.install(root, inflater, prepared)
        assertSame(top, root.getChildAt(index))
        assertSame(controls, root.getChildAt(index + 1))
        assertSame(root, top.parent)
        assertSame(topParams, top.layoutParams)
        assertSame(controlsParams, controls.layoutParams)
        assertFalse(top.isVisible)
        assertFalse(controls.isVisible)
        val ui = PlayerUiController(root)
        try {
            assertSame(top, ui.topInfoPanel)
            assertSame(controls, ui.controlsView)
            assertEquals(0, prepared.childCount)
        } finally {
            ui.releaseArtwork()
        }
    }

    @Test
    fun `normal playback does not inflate error or touch overlays`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        ui.setErrorDetailsLongClickListener { true }
        ui.hideError()
        ui.hideControls()
        ui.showControls()
        ui.releaseArtwork()
        for (id in listOf(R.id.error_screen, R.id.gesture_indicator_container, R.id.rewind_overlay, R.id.ffwd_overlay,
            R.id.seek_overlay, R.id.buffering_container)) {
            assertNull(root.findViewById<android.view.View>(id))
        }
    }

    @Test
    fun `error copy action is registered without inflation and receives displayed details`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        try {
            var copied: String? = null
            ui.setErrorDetailsLongClickListener { details ->
                copied = details.toString()
                true
            }
            assertNull(root.findViewById<TextView>(R.id.error_details))
            ui.showFatalError(PlaybackException("Source error", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
            assertTrue(ui.isErrorVisible)
            val details = root.findViewById<TextView>(R.id.error_details)
            assertTrue(details.performLongClick())
            assertFalse(details.text.isNullOrEmpty())
            assertEquals(details.text.toString(), copied)
        } finally {
            ui.releaseArtwork()
        }
    }

    @Test
    fun `initial loading blocks OSD but rebuffering leaves controls available`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        try {
            ui.showControls()
            val artwork = PlayerArtwork("Movie", null, null, null, null)
            ui.updateBufferingState(true, 30, artwork)
            assertTrue(ui.isInitialLoading)
            assertFalse(ui.controlsView.isVisible)
            ui.showControls()
            ui.showControls(requestControlFocus = false)
            assertFalse(ui.controlsView.isVisible)
            assertFalse(ui.topInfoPanel.isVisible)
            assertNull(root.findViewById<android.view.View>(R.id.buffering_container))
            ui.updateBufferingState(false, null, null)
            ui.showControls()
            assertTrue(ui.controlsView.isVisible)
            ui.updateBufferingState(true, 30, null, 2_400_000)
            assertTrue(ui.bufferingContainer.isVisible)
            assertTrue(ui.controlsView.isVisible)
            assertTrue(root.findViewById<ProgressBar>(R.id.buffering_indicator).isIndeterminate)
            val speed = root.findViewById<TextView>(R.id.buffering_speed)
            assertTrue(speed.isVisible)
            assertTrue(speed.text.toString().endsWith("MB/s"))
            ui.updateBufferingState(true, 30, null)
            assertFalse(speed.isVisible)
        } finally {
            ui.releaseArtwork()
        }
    }

    @Test
    fun `seek overlay is created only on first actual seek and then reused`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        try {
            ui.hideSeekOverlay()
            assertNull(root.findViewById<android.view.View>(R.id.seek_overlay))
            ui.showSeekOverlay(5000L, 15000L)
            val overlay = root.findViewById<android.view.View>(R.id.seek_overlay)
            assertTrue(overlay.isVisible)
            ui.hideSeekOverlay()
            assertFalse(overlay.isVisible)
            ui.showSeekOverlay(10000L, 20000L)
            assertSame(overlay, root.findViewById<android.view.View>(R.id.seek_overlay))
            assertTrue(overlay.isVisible)
        } finally {
            ui.releaseArtwork()
        }
    }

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

    @Test
    fun `view teardown dismisses playlist and clears detached adapter without user callback`() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val context = ContextThemeWrapper(activity.get(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        var dismissed = 0
        try {
            val item = com.lunaplayer.model.MediaItem(android.net.Uri.parse("https://example.com/video"))
            ui.showPlaylistDialog(listOf(item), item.uuid, true, false, false, true,
                onItemSelected = {}, onDismiss = { dismissed++ })
            val dialog = requireNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog())
            val recycler = requireNotNull(dialog.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.playlist_recycler))
            val adapter = recycler.adapter as com.lunaplayer.ui.adapter.PlaylistAdapter
            assertEquals(listOf(item), adapter.currentList)
            assertTrue(ui.isPlaylistDialogShowing)

            ui.releaseArtwork()
            assertFalse(ui.isPlaylistDialogShowing)
            assertFalse(dialog.isShowing)
            assertNull(recycler.adapter)
            assertTrue(adapter.currentList.isEmpty())
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(0, dismissed)
        } finally {
            ui.releaseArtwork()
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun `automatic and manual OSD always show and hide both panels`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        try {
            ui.showControls(requestControlFocus = false)
            assertTrue(ui.controlsView.isVisible)
            assertTrue(ui.topInfoPanel.isVisible)
            assertTrue(ui.isPassiveOsd)
            ui.showControls()
            assertFalse(ui.isPassiveOsd)
            assertTrue(ui.topInfoPanel.isVisible)
            ui.hideControls()
            assertFalse(ui.controlsView.isVisible)
            assertFalse(ui.topInfoPanel.isVisible)
            assertFalse(ui.isPassiveOsd)
        } finally {
            ui.releaseArtwork()
        }
    }

    @Test
    fun `video statistics inflate only when enabled and OSD is visible`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        try {
            ui.hideControls()
            assertTrue(root.findViewById<android.view.View>(R.id.video_statistics_stub) is android.view.ViewStub)
            ui.showControls()
            assertTrue(root.findViewById<android.view.View>(R.id.video_statistics_stub) is android.view.ViewStub)
            ui.hideControls()
            ui.updateVideoStatistics("Decoder · 24 FPS")
            assertTrue(root.findViewById<android.view.View>(R.id.video_statistics_stub) is android.view.ViewStub)
            ui.showControls()
            val stats = root.findViewById<TextView>(R.id.video_statistics_stub)
            assertTrue(stats.isVisible)
            assertEquals("Decoder · 24 FPS", stats.text.toString())
            ui.updateVideoStatistics(null)
            assertFalse(stats.isVisible)
        } finally {
            ui.releaseArtwork()
        }
    }

    @Test
    fun `top OSD keeps series and episode visible and puts diagnostics below clock`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        try {
            val uri = android.net.Uri.parse("https://example.com/video")
            val item = com.lunaplayer.model.MediaItem(uri, title = "Pilot",
                justPlus = com.lunaplayer.model.JustPlusItem(uri, "Series", "Pilot", null, null,
                    null, null, 1, 1, null, null, emptyList(), emptyList(), null))
            ui.bindInfoArtwork(item)
            ui.showControls()
            assertEquals("Series", ui.videoTitleTextView.text.toString())
            val episode = root.findViewById<TextView>(R.id.video_episode_title)
            assertTrue(episode.isVisible)
            assertTrue(episode.text.toString().contains("Pilot"))
            assertFalse(ui.videoTitleTextView.includeFontPadding)
            assertFalse(episode.includeFontPadding)
            val playlistRow = LayoutInflater.from(context).inflate(R.layout.item_playlist, null, false)
            val playlistCard = playlistRow.findViewById<android.view.View>(R.id.item_poster_card)
            val osdCard = root.findViewById<android.view.View>(R.id.poster_card)
            assertEquals(playlistCard.layoutParams.width, osdCard.layoutParams.width)
            assertEquals(playlistCard.layoutParams.height, osdCard.layoutParams.height)
            assertEquals(android.widget.ImageView.ScaleType.CENTER_CROP, ui.videoPoster.scaleType)
            ui.loadPoster(null, 0, 2, true, fitPosters = true)
            assertEquals(android.widget.ImageView.ScaleType.FIT_CENTER, ui.videoPoster.scaleType)
            ui.loadPoster(null, 0, 2, true, fitPosters = false)
            assertEquals(android.widget.ImageView.ScaleType.CENTER_CROP, ui.videoPoster.scaleType)
            ui.updateVideoStatistics("Video FPS: 23.976")
            val stats = root.findViewById<TextView>(R.id.video_statistics_stub)
            assertEquals(R.id.time_container, (stats.parent as android.view.View).id)
            assertEquals(android.view.Gravity.START,
                stats.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
            // Android возвращает разрешённое выравнивание после измерения View.
            // Проверяем фактическое свойство, не подменяя заданное в XML значение.
            root.layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR
            root.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            assertEquals(android.view.View.TEXT_ALIGNMENT_VIEW_START, stats.textAlignment)
            val background = stats.background as android.graphics.drawable.GradientDrawable
            assertEquals(0x80000000.toInt(), requireNotNull(background.color).defaultColor)
            assertTrue(stats.paddingLeft > 0)
            assertTrue(stats.paddingTop > 0)
            assertTrue(stats.isVisible)
        } finally {
            ui.releaseArtwork()
        }
    }

    @Test
    fun `diagnostic labels are bold but values stay regular`() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(context).inflate(R.layout.player_fragment, null, false)
        val ui = PlayerUiController(root)
        try {
            ui.showControls()
            val value = "Resolution: 1920 × 1080\nDecoder： OMX.example"
            ui.updateVideoStatistics(value)
            val text = root.findViewById<TextView>(R.id.video_statistics_stub).text as android.text.Spanned
            val spans = text.getSpans(0, text.length, android.text.style.StyleSpan::class.java)
            assertEquals(value, text.toString())
            assertEquals(listOf("Resolution:", "Decoder："), spans.map {
                assertEquals(android.graphics.Typeface.BOLD, it.style)
                text.subSequence(text.getSpanStart(it), text.getSpanEnd(it)).toString()
            })
        } finally {
            ui.releaseArtwork()
        }
    }

    @Test
    fun `expanded diagnostics format contains all eleven fields`() {
        val context = RuntimeEnvironment.getApplication()
        val text = context.getString(R.string.video_statistics_format,
            "decoder", "23.976", "23.98", 0, "5.00", "10.00", "59.94", "PCM 2.0",
            "1920 × 1080", "AVC", "SDR", "3840 × 2160", "Off")
        assertEquals(11, text.lines().size)
        for (value in listOf("decoder", "1920 × 1080", "AVC", "SDR", "3840 × 2160", "59.94", "PCM 2.0", "Off")) {
            assertTrue(text.contains(value))
        }
    }
}
