package com.lunaplayer.ui.controller

import android.app.Dialog
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import androidx.core.view.doOnPreDraw
import androidx.media3.common.PlaybackException
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView
import androidx.recyclerview.widget.RecyclerView
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.PlaybackErrorLogic
import com.lunaplayer.model.MediaItem
import com.lunaplayer.model.ResizeMode
import com.lunaplayer.model.SubtitleStyle
import com.lunaplayer.ui.PosterCard
import com.lunaplayer.ui.PlayerArtwork
import coil.dispose
import coil.load
import com.lunaplayer.ui.SubtitleStyleOptions
import com.lunaplayer.ui.adapter.PlaylistAdapter
import com.lunaplayer.ui.widget.CenterLayoutManager
import com.lunaplayer.ui.widget.OutlineTextView
import com.lunaplayer.ui.widget.SegmentSeekBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class PlayerUiController(private val rootView: View) {

    init {
        // Also supports directly inflated layouts in tests and non-Activity hosts.
        StartupOsdInflater.install(rootView, LayoutInflater.from(rootView.context), null)
    }

    // Surfaces & Containers
    val aspectRatioFrame: AspectRatioFrameLayout = rootView.findViewById(R.id.aspect_ratio_frame)
    val standardSurfaceView: SurfaceView = rootView.findViewById(R.id.surface_view_standard)

    // Views
    val dimOverlay: View = rootView.findViewById(R.id.dim_overlay)
    val touchZoneTop: View = rootView.findViewById(R.id.touch_zone_top)
    val subtitleView: SubtitleView = rootView.findViewById(R.id.subtitle_view)
    val skipSegmentButton: TextView = rootView.findViewById(R.id.button_skip_segment)
    val standaloneClock: OutlineTextView = rootView.findViewById(R.id.standalone_clock)

    // Buffering
    private val bufferingLayer = lazy {
        rootView.findViewById<View>(R.id.buffering_container)
            ?: requireNotNull(rootView.findViewById<ViewStub>(R.id.buffering_container_stub)).inflate()
    }
    val bufferingContainer: View get() = bufferingLayer.value
    private val bufferingSpeed: TextView by lazy { bufferingContainer.findViewById(R.id.buffering_speed) }
    private val initialLoadingContainer: View = rootView.findViewById(R.id.initial_loading_container)
    private val initialLoadingLogo: ImageView = rootView.findViewById(R.id.initial_loading_logo)
    private val initialLoadingTitle: TextView = rootView.findViewById(R.id.initial_loading_title)
    private val initialLoadingEpisode: TextView = rootView.findViewById(R.id.initial_loading_episode)
    private val initialLoadingStatus: TextView = rootView.findViewById(R.id.initial_loading_status)
    private val initialLoadingProgress: ProgressBar = rootView.findViewById(R.id.initial_loading_progress)
    private var initialArtwork: PlayerArtwork? = null

    // Panels
    val controlsView: View = rootView.findViewById(R.id.playback_controls)
    val topInfoPanel: View = rootView.findViewById(R.id.top_info_panel)
    val isInitialLoading: Boolean get() = initialLoadingContainer.isVisible && !isErrorVisible

    // Info Panel
    val videoTitleTextView: TextView = topInfoPanel.findViewById(R.id.video_title)
    private val videoEpisodeTextView: TextView = topInfoPanel.findViewById(R.id.video_episode_title)
    private val loadingArtwork: ImageView = rootView.findViewById(R.id.loading_artwork)
    private var currentArtwork: PlayerArtwork? = null
    private var pendingArtwork: PlayerArtwork? = null
    private var loadingArtworkUri: android.net.Uri? = null
    private data class PosterKey(val uri: android.net.Uri?, val index: Int, val size: Int, val showIndex: Boolean, val fitPosters: Boolean)
    private var posterKey: PosterKey? = null
    private var pendingPoster: PosterKey? = null

    fun bindInfoArtwork(item: MediaItem?, fallbackTitle: String? = null) {
        val artwork = item?.let { PlayerArtwork.from(it) }?.let {
            if (item.justPlus == null && fallbackTitle != null) it.copy(title = fallbackTitle) else it
        } ?: PlayerArtwork(fallbackTitle, null, null, null, null)
        pendingArtwork = artwork
        if (topInfoPanel.isVisible) renderInfoArtwork()
    }

    private fun renderInfoArtwork() {
        val artwork = pendingArtwork ?: return
        if (artwork == currentArtwork) return
        currentArtwork = artwork
        videoTitleTextView.text = artwork.title.orEmpty()
        videoTitleTextView.isVisible = !artwork.title.isNullOrBlank()
        val context = rootView.context
        val numbers = listOfNotNull(
            artwork.seasonNumber?.let { context.getString(R.string.osd_season_number, it) },
            artwork.episodeNumber?.let { context.getString(R.string.osd_episode_number, it) }
        ).joinToString("  ")
        val episode = listOfNotNull(numbers.takeIf { it.isNotBlank() }, artwork.episode)
            .joinToString(" — ")
        videoEpisodeTextView.text = episode
        videoEpisodeTextView.isVisible = episode.isNotBlank()
    }

    fun bindLoadingArtwork(uri: android.net.Uri?) {
        val next = PlayerArtwork.remote(uri).takeUnless { inPictureInPicture }
        if (loadingArtworkUri == next) return
        loadingArtworkUri = next
        loadingArtwork.dispose()
        loadingArtwork.setImageDrawable(null)
        loadingArtwork.isVisible = false
        if (next == null) return
        loadingArtwork.load(next) {
            size(1280, 720)
            crossfade(false)
            listener(onSuccess = { _, _ ->
                if (loadingArtworkUri == next && !inPictureInPicture) loadingArtwork.isVisible = true
            })
        }
    }

    private fun bindInitialLoadingInfo(artwork: PlayerArtwork?) {
        if (initialArtwork == artwork) return
        initialArtwork = artwork
        initialLoadingLogo.dispose()
        initialLoadingLogo.setImageDrawable(null)
        initialLoadingLogo.isVisible = false
        initialLoadingTitle.text = artwork?.title
        initialLoadingTitle.isVisible = !artwork?.title.isNullOrBlank()
        initialLoadingEpisode.text = artwork?.episode
        initialLoadingEpisode.isVisible = !artwork?.episode.isNullOrBlank()
        val logo = artwork?.logo ?: return
        initialLoadingLogo.load(logo) {
            size(480, 180)
            crossfade(false)
            listener(onSuccess = { _, result ->
                if (initialArtwork == artwork && PlayerArtwork.isWideLogo(
                    result.drawable.intrinsicWidth, result.drawable.intrinsicHeight)) {
                    initialLoadingLogo.isVisible = true
                    initialLoadingTitle.isVisible = false
                }
            })
        }
    }

    fun releaseArtwork() {
        controlsShowGeneration++
        playlistGeneration++
        playlistDialog?.let { dialog ->
            dialog.setOnDismissListener(null)
            dialog.setOnKeyListener(null)
            dialog.findViewById<View>(R.id.playlist_header)?.setOnClickListener(null)
            dialog.findViewById<RecyclerView>(R.id.playlist_recycler)?.apply {
                stopScroll()
                adapter = null
                recycledViewPool.clear()
            }
            dialog.dismiss()
        }
        // Invalidate pending AsyncListDiffer results and release the old playlist
        // synchronously; the detached adapter is not reused by another screen.
        playlistAdapter?.submitList(null)
        playlistDialog = null
        playlistAdapter = null
        playlistOnItemSelected = null
        playlistOnDismiss = null
        currentArtwork = null
        pendingArtwork = null
        loadingArtworkUri = null
        posterKey = null
        pendingPoster = null
        loadingArtwork.dispose()
        loadingArtwork.setImageDrawable(null)
        videoPoster.dispose()
        videoPoster.setImageDrawable(null)
        gestures.release()
        onErrorDetailsLongClick = null
        bindInitialLoadingInfo(null)
        dimOverlay.animate().withEndAction(null).cancel()
    }
    val videoPoster: ImageView = topInfoPanel.findViewById(R.id.video_poster)
    val posterPlaceholderText: TextView = topInfoPanel.findViewById(R.id.poster_placeholder_text)
    val posterNumberBadge: TextView = topInfoPanel.findViewById(R.id.poster_number_badge)
    val textClock: TextView = topInfoPanel.findViewById(R.id.text_clock)
    val textEndsAt: TextView = topInfoPanel.findViewById(R.id.text_ends_at)
    val badgeResolution: TextView = topInfoPanel.findViewById(R.id.badge_resolution)
    val badgeCodec: TextView = topInfoPanel.findViewById(R.id.badge_codec)
    val badgeHdr: TextView = topInfoPanel.findViewById(R.id.badge_hdr)
    private var videoStatisticsText: String? = null
    private var videoStatisticsView: TextView? = null

    fun updateVideoStatistics(text: String?) {
        if (videoStatisticsText == text) return
        videoStatisticsText = text
        if (topInfoPanel.isVisible) renderVideoStatistics()
    }

    private fun renderVideoStatistics() {
        val text = videoStatisticsText
        val stats = videoStatisticsView ?: if (text == null) return else
            (topInfoPanel.findViewById<ViewStub>(R.id.video_statistics_stub).inflate() as TextView)
                .also { videoStatisticsView = it }
        if (text != null) {
            // Reserve a stable, bounded right column so each sample does not reflow the title.
            val metrics = rootView.resources.displayMetrics
            val available = rootView.width.takeIf { it > 0 } ?: metrics.widthPixels
            val width = minOf((200 * metrics.density).toInt(), (available * 0.32f).toInt()).coerceAtLeast(1)
            if (stats.layoutParams.width != width) {
                stats.layoutParams = stats.layoutParams.apply { this.width = width }
            }
            if (!android.text.TextUtils.equals(stats.text, text)) {
                val styled = android.text.SpannableString(text)
                var start = 0
                for (line in text.lineSequence()) {
                    val separator = line.indexOfFirst { it == ':' || it == '：' }
                    if (separator > 0) {
                        styled.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                            start, start + separator + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    start += line.length + 1
                }
                stats.text = styled
            }
        }
        stats.isVisible = text != null
    }
    val badgeAudio: TextView = topInfoPanel.findViewById(R.id.badge_audio)
    val badgeSubtitle: TextView = topInfoPanel.findViewById(R.id.badge_subtitle)
    val buttonBack: ImageButton = topInfoPanel.findViewById(R.id.button_back)

    // Controls
    val playPauseButton: ImageButton = controlsView.findViewById(R.id.button_play_pause)
    val rewindButton: ImageButton = controlsView.findViewById(R.id.button_rewind)
    val ffwdButton: ImageButton = controlsView.findViewById(R.id.button_ffwd)
    val prevButton: ImageButton = controlsView.findViewById(R.id.button_prev)
    val nextButton: ImageButton = controlsView.findViewById(R.id.button_next)
    val seekBar: SegmentSeekBar = controlsView.findViewById(R.id.seek_bar)
    val bufferingValueTextView: TextView = controlsView.findViewById(R.id.buffering_value)
    val timeCurrentTextView: TextView = controlsView.findViewById(R.id.time_current)
    val timeDurationTextView: TextView = controlsView.findViewById(R.id.time_duration)
    val buttonQuality: TextView = controlsView.findViewById(R.id.button_quality)
    val buttonSpeed: TextView = controlsView.findViewById(R.id.button_speed)
    val buttonPip: ImageButton = controlsView.findViewById(R.id.button_pip)
    val buttonPlaylist: ImageButton = controlsView.findViewById(R.id.button_playlist)
    val buttonAudio: ImageButton = controlsView.findViewById(R.id.button_audio)
    val buttonSubs: ImageButton = controlsView.findViewById(R.id.button_subs)
    val buttonSettings: ImageButton = controlsView.findViewById(R.id.button_settings)

    // Playlist Dialog
    private var playlistDialog: Dialog? = null
    private var playlistAdapter: PlaylistAdapter? = null
    private var playlistGeneration = 0L

    private val errorScreen: View by lazy {
        rootView.findViewById<View>(R.id.error_screen)
            ?: requireNotNull(rootView.findViewById<ViewStub>(R.id.error_screen_stub)).inflate()
    }
    private val errorText: TextView by lazy { errorScreen.findViewById(R.id.error_text) }
    private var onErrorDetailsLongClick: ((CharSequence) -> Boolean)? = null
    private val errorDetails: TextView by lazy {
        errorScreen.findViewById<TextView>(R.id.error_details).apply {
            setOnLongClickListener { onErrorDetailsLongClick?.invoke(text) ?: false }
        }
    }

    /** Register the copy action without inflating the error screen during normal startup. */
    fun setErrorDetailsLongClickListener(listener: (CharSequence) -> Boolean) {
        onErrorDetailsLongClick = listener
    }
    private val errorHint: TextView by lazy { errorScreen.findViewById(R.id.error_hint) }
    val isErrorVisible: Boolean get() = rootView.findViewById<View>(R.id.error_screen)?.isVisible == true

    val buttonUpdate: TextView = controlsView.findViewById(R.id.button_update)

    private val gestures = PlaybackGestureOverlay(rootView, ::formatTime)
    val seekOverlay: View get() = gestures.seekOverlay
    val seekDeltaText: TextView get() = gestures.seekDeltaText
    val seekTargetText: TextView get() = gestures.seekTargetText

    private data class TimeLabelKey(
        val live: Boolean,
        val positionSeconds: Long,
        val remainingSeconds: Long?,
        val endMinute: Long?
    )
    private var lastTimeLabelKey: TimeLabelKey? = null

    private data class BufferLabelKey(
        val aheadSeconds: Long,
        val percent: Int,
        val bandwidthBps: Long?,
        val videoBitrateBps: Long?
    )
    private var lastBufferLabelKey: BufferLabelKey? = null
    private data class LoadingLabelKey(val initial: Boolean, val percent: Int?, val speedLabel: String? = null)
    private var lastLoadingLabelKey: LoadingLabelKey? = null

    private val timeFormat by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    private val timeFormatSeconds by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    // Прозрачность одиночных часов из настроек (CLOCK_OFF = часы выключены)
    private var clockTransparency: Int = SettingsRepository.CLOCK_OFF

    // Automatically displayed OSD must not steal focus or change live remote navigation.
    var isPassiveOsd: Boolean = false
        private set

    private var inPictureInPicture = false

    fun setPictureInPictureMode(enabled: Boolean) {
        inPictureInPicture = enabled
        if (enabled) {
            updateBufferingState(false, null, null)
            playlistDialog?.dismiss()
            hideControls()
            dimTarget = 0f
            dimOverlay.alpha = 0f
            gestures.hideImmediately()
            listOf(dimOverlay, skipSegmentButton).forEach {
                it.animate().cancel()
                it.isVisible = false
            }
        } else {
            showControls()
        }
        updateClockVisibility()
    }

    fun updateClockTransparency(transparency: Int) {
        clockTransparency = transparency
        if (transparency != SettingsRepository.CLOCK_OFF) {
            standaloneClock.alpha = (100 - transparency) / 100f
        }
        updateClockVisibility()
    }

    private fun updateClockVisibility() {
        standaloneClock.isVisible = !inPictureInPicture &&
            clockTransparency != SettingsRepository.CLOCK_OFF && !topInfoPanel.isVisible
    }

    /** Show the complete OSD for a channel preview without taking remote focus. */
    fun showOsdWithData(item: MediaItem, playlistSize: Int, showIndex: Boolean, fitPosters: Boolean = false) {
        if (inPictureInPicture || isInitialLoading) return
        bindInfoArtwork(item)
        loadPoster(PlayerArtwork.from(item).poster, item.absoluteIndex, playlistSize, showIndex, fitPosters)
        showControls(requestControlFocus = false)
    }

    fun showVolumeIndicator(percent: Int) = gestures.showVolumeIndicator(percent)

    fun showBrightnessIndicator(percent: Int) = gestures.showBrightnessIndicator(percent)

    fun hideGestureIndicatorDelayed() = gestures.hideGestureIndicatorDelayed()

    fun showDoubleTapOverlay(forward: Boolean, seconds: Int) = gestures.showDoubleTapOverlay(forward, seconds)

    fun updatePlaylistSwipe(offsetPx: Float, screenWidth: Int, title: String, isExitMode: Boolean, target: MediaItem? = null, showIndexBadge: Boolean = true) =
        gestures.updatePlaylistSwipe(offsetPx, screenWidth, title, isExitMode, target, showIndexBadge)

    fun animatePlaylistSwipeConfirm(isNext: Boolean, onAnimationEnd: () -> Unit) =
        gestures.animatePlaylistSwipeConfirm(isNext, onAnimationEnd)

    fun animatePlaylistSwipeCancel(screenWidth: Int) = gestures.animatePlaylistSwipeCancel(screenWidth)

    fun showSeekOverlay(deltaMs: Long, targetTimeMs: Long, isLive: Boolean = false, liveOffsetMs: Long = 0L) =
        gestures.showSeekOverlay(deltaMs, targetTimeMs, isLive, liveOffsetMs)

    fun hideSeekOverlay() = gestures.hideSeekOverlay()

    fun showFatalError(error: PlaybackException) {
        errorText.text = rootView.context.getString(R.string.error_playback_title)
        errorDetails.text = formatErrorDetails(error)
        showErrorHint(error)
        errorScreen.isVisible = true
        errorScreen.setBackgroundColor("#CC000000".toColorInt())
        updateBufferingState(false, null, null)
    }

    fun showVideoErrorState(error: PlaybackException) {
        errorText.text = rootView.context.getString(R.string.error_video_decoder)
        errorDetails.text = formatErrorDetails(error)
        showErrorHint(error)
        errorScreen.isVisible = true
        errorScreen.setBackgroundColor("#80000000".toColorInt())
        updateBufferingState(false, null, null)
    }

    fun hideError() {
        rootView.findViewById<View>(R.id.error_screen)?.isVisible = false
    }

    // Подсказка для известных причин: файл не отдало приложение-источник (content://)
    private fun showErrorHint(error: PlaybackException) {
        val isIoError = error.errorCode in 2000..2999
        val showHint = isIoError && PlaybackErrorLogic.isContentSourceError(error)
        errorHint.isVisible = showHint
        if (showHint) errorHint.setText(R.string.error_hint_content_source)
    }

    private fun formatErrorDetails(error: PlaybackException): String {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                val responseCode = cause.responseCode
                val responseMessage = cause.responseMessage ?: ""

                // Получаем URI и обрезаем, если он слишком длинный
                val fullUri = cause.dataSpec.uri.toString()
                val displayUri = if (fullUri.length > 120) {
                    // Оставляем первые 80 символов и последние 30
                    "${fullUri.take(80)}...${fullUri.takeLast(30)}"
                } else {
                    fullUri
                }

                return "HTTP $responseCode $responseMessage\n$displayUri"
            }
            cause = cause.cause
        }

        // ограничиваем длину сообщения
        val msg = error.message ?: ""
        val displayMsg = if (msg.length > 303) msg.take(300) + "..." else msg

        // Причины ниже кода ошибки: там видно, что именно не удалось (например, ответ файлового менеджера)
        val causes = PlaybackErrorLogic.causeLines(error).joinToString("") { "\n→ $it" }
        return "${error.errorCodeName} (${error.errorCode})\n$displayMsg$causes"
    }


    /**
     * Обновляет текстовые метки времени.
     * @param currentMs Текущая позиция
     * @param durationMs Общая длительность
     * @param speed Текущая скорость (для расчета времени окончания)
     * @param isLive Флаг прямого эфира
     * @param liveOffsetMs Смещение прямого эфира
     */
    private data class TimeLabelInput(
        val currentMs: Long, val durationMs: Long, val speed: Float, val isLive: Boolean, val liveOffsetMs: Long
    )
    private var pendingTimeLabels: TimeLabelInput? = null

    private fun refreshVisibleTimeLabels() {
        pendingTimeLabels?.let { renderTimeLabels(it.currentMs, it.durationMs, it.speed, it.isLive, it.liveOffsetMs) }
    }

    fun updateTimeLabels(
        currentMs: Long,
        durationMs: Long,
        speed: Float,
        isLive: Boolean,
        liveOffsetMs: Long
    ) {
        // Keep latest state, but do not format or rewrite hidden text every playback tick.
        pendingTimeLabels = TimeLabelInput(currentMs, durationMs, speed, isLive, liveOffsetMs)
        if (controlsView.isVisible || topInfoPanel.isVisible) refreshVisibleTimeLabels()
    }

    private fun renderTimeLabels(
        currentMs: Long,
        durationMs: Long,
        speed: Float,
        isLive: Boolean,
        liveOffsetMs: Long
    ) {
        // Текст имеет точность до секунды (время окончания — до минуты).
        // Не форматируем и не обновляем TextView пять раз в секунду без изменения значения.
        val now = System.currentTimeMillis()
        val safeOffset = if (liveOffsetMs != androidx.media3.common.C.TIME_UNSET) liveOffsetMs else 0L
        val remaining = if (durationMs > 0) (durationMs - currentMs).coerceAtLeast(0) else null
        val endTime = remaining?.let { now + (it / speed).toLong() }
        val key = if (isLive) {
            TimeLabelKey(true, (now - safeOffset) / 1000, abs(safeOffset) / 1000, null)
        } else {
            TimeLabelKey(false, currentMs / 1000, remaining?.div(1000), endTime?.div(60000))
        }
        if (lastTimeLabelKey == key) return
        lastTimeLabelKey = key
        val colorWhite = ContextCompat.getColor(rootView.context, R.color.tv_white)
        val colorRed = ContextCompat.getColor(rootView.context, R.color.error_red)

        if (isLive) {
            // Вычисляем реальное время: Сейчас + Смещение (оно отрицательное)
            // Если liveOffsetMs = TIME_UNSET, считаем что это 0 (прямой эфир)
            val wallClockTime = now - safeOffset

            timeCurrentTextView.text = timeFormatSeconds.format(Date(wallClockTime))

            val absOffset = abs(safeOffset)
            val textDuration = StringBuilder()
            textDuration.append(rootView.context.getString(R.string.state_live))
            if (absOffset < 60000) {
                timeDurationTextView.setTextColor(colorRed)
                textEndsAt.setTextColor(colorRed)
            } else {
                textDuration.append(" ")
                textDuration.append(
                    rootView.context.getString(R.string.seek_delta_format, "-", formatTime(absOffset))
                )
                timeDurationTextView.setTextColor(colorWhite)
                textEndsAt.setTextColor(colorWhite)
            }

            timeDurationTextView.text = textDuration.toString()

            textEndsAt.text = rootView.context.getString(R.string.state_live)
            textEndsAt.isVisible = true
            return
        }

        timeCurrentTextView.text = formatTime(currentMs)
        timeDurationTextView.setTextColor(colorWhite)
        textEndsAt.setTextColor(colorWhite)
        if (remaining != null && endTime != null) {
            timeDurationTextView.text = rootView.context.getString(R.string.seek_delta_format, "-", formatTime(remaining))

            val endTimeStr = timeFormat.format(Date(endTime))
            textEndsAt.text = rootView.context.getString(R.string.time_ends_at, endTimeStr)
            textEndsAt.isVisible = true
        } else {
            // Если длительность неизвестна (стрим?)
            timeDurationTextView.text = "--:--"
            textEndsAt.isVisible = false
        }
    }

    fun setAspectRatio(ratio: Float) {
        aspectRatioFrame.setAspectRatio(ratio)
    }

    /**
     * Устанавливает режим масштабирования для AspectRatioFrameLayout.
     * В режиме ZOOM использует RESIZE_MODE_FIT и применяет ручное масштабирование.
     */
    fun setResizeMode(mode: ResizeMode, scalePercent: Int) {
        val resizeMode = when (mode) {
            ResizeMode.FIT, ResizeMode.SCALE -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            ResizeMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            ResizeMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
        aspectRatioFrame.resizeMode = resizeMode

        // Применяем ручное масштабирование только в режиме SCALE
        if (mode == ResizeMode.SCALE) {
            // Масштаб: 1.0 (100%) до 2.0 (200%)
            val scale = scalePercent / 100f
            aspectRatioFrame.scaleX = scale
            aspectRatioFrame.scaleY = scale
        } else {
            // Сбрасываем масштабирование для всех остальных режимов
            aspectRatioFrame.scaleX = 1.0f
            aspectRatioFrame.scaleY = 1.0f
        }
        // Сдвиг картинки возможен только в пределах увеличения (без увеличения - сброс)
        panVideo(0f, 0f)
    }

    /** Сдвигает увеличенную картинку (жест двумя пальцами), не выходя за края увеличения. */
    fun panVideo(dx: Float, dy: Float) {
        val scale = aspectRatioFrame.scaleX
        val maxX = (aspectRatioFrame.width * (scale - 1f) / 2f).coerceAtLeast(0f)
        val maxY = (aspectRatioFrame.height * (scale - 1f) / 2f).coerceAtLeast(0f)
        aspectRatioFrame.translationX = (aspectRatioFrame.translationX + dx).coerceIn(-maxX, maxX)
        aspectRatioFrame.translationY = (aspectRatioFrame.translationY + dy).coerceIn(-maxY, maxY)
    }

    private var controlsShowGeneration = 0L

    fun showControls(focusOnSeekBar: Boolean = false, requestControlFocus: Boolean = true) {
        if (inPictureInPicture || isInitialLoading) return
        val wasVisible = controlsView.isVisible
        if (requestControlFocus) isPassiveOsd = false
        else if (!wasVisible) isPassiveOsd = true
        val startedAt = if (!wasVisible) SystemClock.elapsedRealtime() else 0L
        controlsView.visibility = View.VISIBLE
        topInfoPanel.visibility = View.VISIBLE
        renderInfoArtwork()
        renderPoster()
        refreshVisibleTimeLabels()
        if (!wasVisible) {
            pendingSeekProgress?.let { seekBar.progress = it }
            pendingBufferedProgress?.let { seekBar.secondaryProgress = it }
        }
        refreshVisibleBufferLabel()
        renderVideoStatistics()
        updateClockVisibility() // Скрываем одиночные часы, т.к. показана панель

        if (requestControlFocus) {
            if (focusOnSeekBar) seekBar.requestFocus() else playPauseButton.requestFocus()
        }
        if (!wasVisible) {
            val generation = ++controlsShowGeneration
            val preparedAt = SystemClock.elapsedRealtime()
            controlsView.doOnPreDraw {
                if (controlsShowGeneration == generation && controlsView.isVisible) {
                    Log.i("LunaStartup", "osd.firstPreDraw: totalMs=${SystemClock.elapsedRealtime() - startedAt} " +
                        "prepareMs=${preparedAt - startedAt}")
                }
            }
        }
    }

    fun hideControls(keepSkipFocus: Boolean = true) {
        controlsShowGeneration++
        isPassiveOsd = false
        val preserveSkip = keepSkipFocus && skipSegmentButton.hasFocus()
        controlsView.visibility = View.GONE
        topInfoPanel.visibility = View.GONE
        updateClockVisibility() // Показываем одиночные часы, если они разрешены

        // Сохраняем фокус только если он уже был на кнопке: ручной уход не отменяем.
        if (preserveSkip && !inPictureInPicture && skipSegmentButton.isVisible &&
            !skipSegmentButton.isInTouchMode && skipSegmentButton.hasWindowFocus() &&
            skipSegmentButton.requestFocus()) return
        rootView.findViewById<View>(R.id.root_container).requestFocus()
    }

    fun loadPoster(uri: android.net.Uri?, playlistIndex: Int, playlistSize: Int, showIndex: Boolean, fitPosters: Boolean = false) {
        pendingPoster = PosterKey(uri, playlistIndex, playlistSize, showIndex, fitPosters)
        if (topInfoPanel.isVisible) renderPoster()
    }

    private fun renderPoster() {
        val key = pendingPoster ?: return
        if (posterKey == key) return
        posterKey = key
        videoPoster.scaleType = if (key.fitPosters) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        PosterCard.bind(videoPoster, posterPlaceholderText, posterNumberBadge, key.uri, key.index, key.size <= 1, key.showIndex)
    }

    // Колбэки текущего показа плейлиста (диалог переиспользуется между показами)
    private var playlistOnItemSelected: ((String) -> Unit)? = null
    private var playlistOnDismiss: (() -> Unit)? = null

    /**
     * @param items элементы для показа (может быть отфильтрованный по группе список)
     * @param onItemSelected UUID реально выбранной строки
     */
    fun showPlaylistDialog(
        items: List<MediaItem>,
        playingUuid: String?,
        showIndexBadge: Boolean,
        shouldLoop: Boolean,
        fitPosters: Boolean,
        isSingleVideo: Boolean,
        onItemSelected: (String) -> Unit,
        onDismiss: () -> Unit
    ) {
        val context = rootView.context
        playlistOnItemSelected = onItemSelected
        playlistOnDismiss = onDismiss
        if (playlistDialog == null) {
            playlistDialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar)
            playlistDialog?.setContentView(R.layout.dialog_playlist)
            playlistDialog?.setCanceledOnTouchOutside(true)
            playlistDialog?.window?.apply {
                setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setGravity(Gravity.END)
                setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            }

            val recycler = playlistDialog?.findViewById<RecyclerView>(R.id.playlist_recycler)
            recycler?.layoutManager = CenterLayoutManager(context)
            playlistAdapter = PlaylistAdapter(
                onLoopRequest = { targetPos ->
                    recycler?.scrollToPosition(targetPos)
                    recycler?.postDelayed({
                        recycler.findViewHolderForAdapterPosition(targetPos)?.itemView?.requestFocus()
                    }, 50)
                },
                onItemClick = { index ->
                    val uuid = playlistAdapter?.currentList?.getOrNull(index)?.uuid
                    if (uuid != null && isPlaylistDialogShowing) {
                        playlistOnItemSelected?.invoke(uuid)
                        playlistDialog?.dismiss()
                    }
                }
            )
            recycler?.adapter = playlistAdapter
            playlistDialog?.setOnDismissListener {
                playlistGeneration++
                playlistOnDismiss?.invoke()
            }
        }

        playlistAdapter?.shouldLoop = shouldLoop
        playlistAdapter?.fitPosters = fitPosters
        playlistAdapter?.isSingleVideo = isSingleVideo
        playlistAdapter?.setShowIndexBadge(showIndexBadge)
        updatePlaylistItems(items, playingUuid)
        playlistDialog?.show()
        val metrics = context.resources.displayMetrics
        val width = (450 * metrics.density).toInt().coerceAtMost((metrics.widthPixels * 0.94f).toInt())
        playlistDialog?.window?.setLayout(width, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    val isPlaylistDialogShowing: Boolean
        get() = playlistDialog?.isShowing == true

    fun setPlaylistKeyListener(listener: (keyCode: Int, event: android.view.KeyEvent) -> Boolean) {
        playlistDialog?.setOnKeyListener { _, keyCode, event -> listener(keyCode, event) }
    }

    fun setPlaylistHeaderClickListener(listener: (() -> Unit)?) {
        playlistDialog?.findViewById<View>(R.id.playlist_header)?.apply {
            setOnClickListener(listener?.let { l -> View.OnClickListener { l() } })
            isClickable = listener != null
        }
    }

    fun updatePlaylistProgress(values: Map<String, Int>) {
        playlistAdapter?.setProgressPercent(values)
    }

    fun updatePlaylistHeader(text: String) {
        playlistDialog?.findViewById<TextView>(R.id.playlist_header)?.text = text
    }

    fun updatePlaylistItems(items: List<MediaItem>, playingUuid: String?) {
        val generation = ++playlistGeneration
        playlistAdapter?.setPlayingItemUuid(playingUuid)
        playlistAdapter?.submitList(items) {
            val recycler = playlistDialog?.findViewById<RecyclerView>(R.id.playlist_recycler) ?: return@submitList
            val targetIdx = items.indexOfFirst { it.uuid == playingUuid }.coerceAtLeast(0)

            // Используем post, чтобы скролл сработал после того, как RecyclerView обновит лейаут
            recycler.post {
                if (generation != playlistGeneration || !isPlaylistDialogShowing || items.isEmpty()) return@post
                recycler.scrollToPosition(targetIdx)
                // Не переносим фокус по устаревшему индексу после смены группы.
                recycler.postDelayed({
                    if (generation == playlistGeneration && isPlaylistDialogShowing &&
                        playlistAdapter?.currentList?.getOrNull(targetIdx)?.uuid == items[targetIdx].uuid) {
                        recycler.findViewHolderForAdapterPosition(targetIdx)?.itemView?.requestFocus()
                    }
                }, 50)
            }
        }
    }

    /** Initial loading keeps the artwork/progress; rebuffering keeps the video and shows transfer speed. */
    internal fun updateBufferingState(
        isBuffering: Boolean,
        percent: Int?,
        artwork: PlayerArtwork?,
        downloadBytesPerSecond: Long? = null
    ) {
        val visible = isBuffering && !inPictureInPicture && !isErrorVisible
        val initial = visible && artwork != null
        bindLoadingArtwork(if (initial) artwork?.background else null)
        bindInitialLoadingInfo(if (initial) artwork else null)
        initialLoadingContainer.isVisible = initial
        if (visible && !initial) bufferingContainer.isVisible = true
        else if (bufferingLayer.isInitialized()) bufferingContainer.isVisible = false
        if (!visible) {
            lastLoadingLabelKey = null
            return
        }

        if (initial) {
            if (controlsView.isVisible || topInfoPanel.isVisible) hideControls(keepSkipFocus = false)
            val fill = percent?.coerceIn(0, 100)
            val key = LoadingLabelKey(true, fill)
            if (lastLoadingLabelKey == key) return
            lastLoadingLabelKey = key
            initialLoadingProgress.isIndeterminate = fill == null
            if (fill != null) {
                initialLoadingProgress.progress = fill
                initialLoadingStatus.text = rootView.context.getString(R.string.buffer_percentage, fill)
            } else {
                initialLoadingStatus.setText(R.string.luna_loading_preparing)
            }
        } else {
            val speed = downloadBytesPerSecond?.takeIf { it > 0 }?.let {
                if (it >= 1_000_000L) String.format(Locale.getDefault(), "%.1f MB/s", it / 1_000_000.0)
                else String.format(Locale.getDefault(), "%.0f KB/s", it / 1000.0)
            }
            val key = LoadingLabelKey(false, null, speed)
            if (lastLoadingLabelKey == key) return
            lastLoadingLabelKey = key
            bufferingSpeed.isVisible = speed != null
            bufferingSpeed.text = speed
        }
    }

    /**
     * Сетевая статистика над полосой перемотки (режим BUFFER_DISPLAY_PANEL).
     */
    private var pendingSeekProgress: Int? = null
    private var pendingBufferedProgress: Int? = null

    fun updateSeekProgress(progress: Int) {
        pendingSeekProgress = progress
        if (controlsView.isVisible) seekBar.progress = progress
    }

    fun updateBufferedProgress(progress: Int) {
        pendingBufferedProgress = progress
        if (controlsView.isVisible) seekBar.secondaryProgress = progress
    }

    private data class BufferLabelInput(val percent: Int, val displayMode: Int, val stats: com.lunaplayer.player.BufferStats?)
    private var pendingBufferLabel: BufferLabelInput? = null

    fun updateBufferDisplay(percent: Int, displayMode: Int, stats: com.lunaplayer.player.BufferStats?) {
        pendingBufferLabel = BufferLabelInput(percent, displayMode, stats)
        if (controlsView.isVisible) refreshVisibleBufferLabel()
    }

    private fun refreshVisibleBufferLabel() {
        val input = pendingBufferLabel ?: return
        val (percent, displayMode, stats) = input
        if (displayMode == SettingsRepository.BUFFER_DISPLAY_PANEL) {
            bufferingValueTextView.isVisible = true
            val key = BufferLabelKey((stats?.aheadMs ?: 0L) / 1000L, percent, stats?.bandwidthBps, stats?.videoBitrateBps)
            if (lastBufferLabelKey == key) return
            lastBufferLabelKey = key
            val context = rootView.context
            val speed = key.bandwidthBps?.let { String.format(Locale.getDefault(), "%.2f", it / 1_000_000.0) } ?: "—"
            val bitrate = key.videoBitrateBps?.let { String.format(Locale.getDefault(), "%.2f", it / 1_000_000.0) } ?: "—"
            val label = context.getString(R.string.buffer_info_format, key.aheadSeconds, percent, speed, bitrate)
            if (bufferingValueTextView.text.toString() != label) bufferingValueTextView.text = label
        } else {
            lastBufferLabelKey = null
            bufferingValueTextView.isVisible = false
        }
    }

    /** Стиль субтитров из настроек. */
    fun applySubtitleStyle(style: SubtitleStyle) {
        SubtitleStyleOptions.apply(subtitleView, style)
    }

    fun formatTime(millis: Long): String {
        val seconds = (millis / 1000) % 60
        val minutes = (millis / (1000 * 60)) % 60
        val hours = (millis / (1000 * 60 * 60))
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }
    }

    private var dimTarget = 0f

    fun animateDimming(targetAlpha: Float) {
        if (dimTarget == targetAlpha) return
        dimTarget = targetAlpha
        dimOverlay.animate().withEndAction(null).cancel()
        if (targetAlpha > 0f) {
            dimOverlay.isVisible = true
            dimOverlay.animate()
                .alpha(targetAlpha)
                .setDuration(800) // Плавное затемнение (800мс)
                .start()
        } else {
            dimOverlay.animate()
                .alpha(0f)
                .setDuration(300) // Быстрое осветление (300мс)
                .withEndAction { dimOverlay.isVisible = false }
                .start()
        }
    }
}
