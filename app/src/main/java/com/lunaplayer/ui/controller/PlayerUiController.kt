package com.lunaplayer.ui.controller

import android.app.Dialog
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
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
    val bufferingContainer: View = rootView.findViewById(R.id.buffering_container)
    val bufferingPercentage: TextView = rootView.findViewById(R.id.buffering_percentage)
    private val bufferingIndicator: ProgressBar = rootView.findViewById(R.id.buffering_indicator)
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
    private val controlsLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        positionInitialLoader()
    }

    init {
        controlsView.addOnLayoutChangeListener(controlsLayoutListener)
    }

    // Info Panel
    val videoTitleTextView: TextView = topInfoPanel.findViewById(R.id.video_title)
    private val videoLogo: ImageView = topInfoPanel.findViewById(R.id.video_logo)
    private val loadingArtwork: ImageView = rootView.findViewById(R.id.loading_artwork)
    private var currentArtwork: PlayerArtwork? = null
    private var loadingArtworkUri: android.net.Uri? = null
    private data class PosterKey(val uri: android.net.Uri?, val index: Int, val size: Int, val showIndex: Boolean)
    private var posterKey: PosterKey? = null

    fun bindInfoArtwork(item: MediaItem?, fallbackTitle: String? = null) {
        val artwork = item?.let { PlayerArtwork.from(it) }?.let {
            if (item.justPlus == null && fallbackTitle != null) it.copy(title = fallbackTitle) else it
        } ?: PlayerArtwork(fallbackTitle, null, null, null, null)
        if (artwork == currentArtwork) return
        currentArtwork = artwork
        videoLogo.dispose()
        videoLogo.setImageDrawable(null)
        videoLogo.isVisible = false
        videoTitleTextView.isVisible = true
        videoTitleTextView.text = artwork.fallbackTitle
        val logo = artwork.logo ?: return
        videoLogo.contentDescription = artwork.title
        videoLogo.load(logo) {
            size(480, 180)
            crossfade(false)
            listener(onSuccess = { _, result ->
                if (currentArtwork == artwork && PlayerArtwork.isWideLogo(
                    result.drawable.intrinsicWidth, result.drawable.intrinsicHeight)) {
                    videoLogo.isVisible = true
                    videoTitleTextView.text = artwork.episode
                    videoTitleTextView.isVisible = !artwork.episode.isNullOrBlank()
                }
            })
        }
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

    private fun positionInitialLoader() {
        // Используем фактическую высоту OSD вместе с его внешним отступом.
        val margin = (controlsView.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
        val offset = if (controlsView.isVisible) controlsView.height + margin else 0
        initialLoadingContainer.translationY = -offset.toFloat()
    }

    fun releaseArtwork() {
        playlistGeneration++
        playlistDialog?.setOnDismissListener(null)
        playlistDialog?.dismiss()
        playlistDialog?.findViewById<RecyclerView>(R.id.playlist_recycler)?.adapter = null
        playlistDialog = null
        playlistAdapter = null
        playlistOnItemSelected = null
        playlistOnDismiss = null
        controlsView.removeOnLayoutChangeListener(controlsLayoutListener)
        currentArtwork = null
        loadingArtworkUri = null
        posterKey = null
        videoLogo.dispose()
        videoLogo.setImageDrawable(null)
        loadingArtwork.dispose()
        loadingArtwork.setImageDrawable(null)
        videoPoster.dispose()
        videoPoster.setImageDrawable(null)
        for (card in listOf(cardPrev, cardNext)) {
            card.findViewById<ImageView>(R.id.swipe_poster_image).apply {
                dispose()
                setImageDrawable(null)
            }
        }
        boundSwipeCards.clear()
        bindInitialLoadingInfo(null)
        listOf(dimOverlay, overlayPrev, overlayNext, seekOverlay, gestureContainer,
            rewindOverlay, ffwdOverlay).forEach { it.animate().withEndAction(null).cancel() }
        hideHandler.removeCallbacks(hideInfoPanelRunnable)
        hideHandler.removeCallbacks(hideGestureRunnable)
    }
    val videoPoster: ImageView = topInfoPanel.findViewById(R.id.video_poster)
    val posterPlaceholderText: TextView = topInfoPanel.findViewById(R.id.poster_placeholder_text)
    val posterNumberBadge: TextView = topInfoPanel.findViewById(R.id.poster_number_badge)
    val textClock: TextView = topInfoPanel.findViewById(R.id.text_clock)
    val textEndsAt: TextView = topInfoPanel.findViewById(R.id.text_ends_at)
    val badgeResolution: TextView = topInfoPanel.findViewById(R.id.badge_resolution)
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

    val errorScreen: View = rootView.findViewById(R.id.error_screen)
    val errorText: TextView = rootView.findViewById(R.id.error_text)
    val errorDetails: TextView = rootView.findViewById(R.id.error_details)
    val errorHint: TextView = rootView.findViewById(R.id.error_hint)

    val buttonUpdate: TextView = controlsView.findViewById(R.id.button_update)

    val seekOverlay: View = rootView.findViewById(R.id.seek_overlay)
    val seekDeltaText: TextView = rootView.findViewById(R.id.seek_delta)
    val seekTargetText: TextView = rootView.findViewById(R.id.seek_target_time)

    private val gestureContainer: View = rootView.findViewById(R.id.gesture_indicator_container)
    private val gestureIcon: ImageView = rootView.findViewById(R.id.gesture_icon)
    private val gestureProgress: ProgressBar = rootView.findViewById(R.id.gesture_progress)
    private val gestureText: TextView = rootView.findViewById(R.id.gesture_text)

    private val rewindOverlay: View = rootView.findViewById(R.id.rewind_overlay)
    private val ffwdOverlay: View = rootView.findViewById(R.id.ffwd_overlay)
    private val rewindText: TextView = rootView.findViewById(R.id.rewind_text)
    private val ffwdText: TextView = rootView.findViewById(R.id.ffwd_text)

    private val overlayPrev: View = rootView.findViewById(R.id.overlay_swipe_prev)
    private val iconPrev: ImageView = rootView.findViewById(R.id.icon_swipe_prev)
    private val textPrevTitle: TextView = rootView.findViewById(R.id.text_swipe_prev_title)
    private val textPrevHint: TextView = rootView.findViewById(R.id.text_swipe_prev_hint)
    private val cardPrev: View = rootView.findViewById(R.id.card_swipe_prev)

    private val overlayNext: View = rootView.findViewById(R.id.overlay_swipe_next)
    private val iconNext: ImageView = rootView.findViewById(R.id.icon_swipe_next)
    private val textNextTitle: TextView = rootView.findViewById(R.id.text_swipe_next_title)
    private val textNextHint: TextView = rootView.findViewById(R.id.text_swipe_next_hint)
    private val cardNext: View = rootView.findViewById(R.id.card_swipe_next)
    // Видео, уже показанное в карточке шторки (свайп обновляет шторку на каждом движении пальца)
    private val boundSwipeCards = mutableMapOf<View, String?>()
    private val hideHandler = Handler(Looper.getMainLooper())
    private val hideGestureRunnable = Runnable {
        gestureContainer.isVisible = false
        rewindOverlay.isVisible = false
        ffwdOverlay.isVisible = false
    }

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

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val timeFormatSeconds = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    // Прозрачность одиночных часов из настроек (CLOCK_OFF = часы выключены)
    private var clockTransparency: Int = SettingsRepository.CLOCK_OFF

    // Автоскрытие инфопанели, показанной без панели управления
    private val hideInfoPanelRunnable = Runnable { hideInfoPanel() }

    private var inPictureInPicture = false

    fun setPictureInPictureMode(enabled: Boolean) {
        inPictureInPicture = enabled
        if (enabled) {
            updateBufferingState(false, null, null)
            playlistDialog?.dismiss()
            hideControls()
            hideHandler.removeCallbacks(hideGestureRunnable)
            hideHandler.removeCallbacks(hideInfoPanelRunnable)
            topInfoPanel.isVisible = false
            dimTarget = 0f
            dimOverlay.alpha = 0f
            listOf(seekOverlay, gestureContainer, rewindOverlay, ffwdOverlay,
                overlayPrev, overlayNext, dimOverlay, skipSegmentButton).forEach {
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

    /** Карточка соседнего видео вместо иконки; без [target] (выход) - иконка. */
    private fun setSwipeTarget(icon: ImageView, card: View, target: MediaItem?, iconRes: Int, showIndexBadge: Boolean) {
        icon.isVisible = target == null
        card.isVisible = target != null
        if (target == null) {
            icon.setImageResource(iconRes)
            return
        }
        val key = "${target.uuid}/$showIndexBadge"
        if (boundSwipeCards[card] == key) return
        boundSwipeCards[card] = key
        PosterCard.bind(
            card.findViewById(R.id.swipe_poster_image),
            card.findViewById(R.id.swipe_poster_placeholder),
            card.findViewById(R.id.swipe_poster_badge),
            PlayerArtwork.from(target).poster, target.absoluteIndex, isSingleVideo = false, showIndexBadge = showIndexBadge
        )
    }

    /**
     * Инфопанель с данными выбранного (еще не включенного) канала. Не скрывается сама,
     * пока идет выбор канала.
     */
    fun showInfoPanelWithData(item: MediaItem, playlistSize: Int, showIndex: Boolean) {
        if (inPictureInPicture) return
        hideHandler.removeCallbacks(hideInfoPanelRunnable)
        topInfoPanel.isVisible = true
        updateClockVisibility()
        bindInfoArtwork(item)
        loadPoster(PlayerArtwork.from(item).poster, item.absoluteIndex, playlistSize, showIndex)
    }

    /**
     * Показывает только верхнюю инфопанель (без панели управления) и скрывает ее через 3 секунды.
     */
    fun showInfoPanelOnly() {
        if (inPictureInPicture) return
        topInfoPanel.isVisible = true
        updateClockVisibility()
        hideHandler.removeCallbacks(hideInfoPanelRunnable)
        if (!controlsView.isVisible) {
            hideHandler.postDelayed(hideInfoPanelRunnable, 3000)
        }
    }

    fun hideInfoPanel() {
        hideHandler.removeCallbacks(hideInfoPanelRunnable)
        if (!controlsView.isVisible) {
            topInfoPanel.isVisible = false
            updateClockVisibility()
        }
    }

    fun showVolumeIndicator(percent: Int) {
        showGestureIndicator(if (percent <= 0) R.drawable.ic_luna_gesture_mute else R.drawable.ic_luna_gesture_volume, percent)
    }

    fun showBrightnessIndicator(percent: Int) {
        showGestureIndicator(R.drawable.ic_luna_gesture_brightness, percent)
    }

    private fun showGestureIndicator(iconRes: Int, percent: Int) {
        hideHandler.removeCallbacks(hideGestureRunnable)
        gestureContainer.isVisible = true
        gestureProgress.isVisible = true
        gestureIcon.setImageResource(iconRes)
        gestureProgress.progress = percent
        gestureText.text = rootView.context.getString(R.string.percentage_int_format, percent)
    }

    fun hideGestureIndicatorDelayed() {
        hideHandler.removeCallbacks(hideGestureRunnable)
        hideHandler.postDelayed(hideGestureRunnable, 1000) // Скрыть через 1 сек
    }

    fun showDoubleTapOverlay(forward: Boolean, seconds: Int) {
        hideHandler.removeCallbacks(hideGestureRunnable)

        if (forward) {
            ffwdOverlay.isVisible = true
            rewindOverlay.isVisible = false
            ffwdText.text = "+${seconds}"
        } else {
            ffwdOverlay.isVisible = false
            rewindOverlay.isVisible = true
            rewindText.text = "-${seconds}"
        }

        hideHandler.postDelayed(hideGestureRunnable, 600) // Быстрое скрытие
    }

    /**
     * Обновляет положение шторки плейлиста.
     * @param offsetPx Смещение в пикселях (положительное = тянем вправо, отрицательное = влево)
     * @param screenWidth Ширина экрана
     * @param title Заголовок следующего/предыдущего видео (или "Выход")
     * @param isExitMode Если true, показываем иконку выхода
     * @param target Видео, на которое переключит свайп: карточка с постером или номером вместо иконки
     */
    fun updatePlaylistSwipe(offsetPx: Float, screenWidth: Int, title: String, isExitMode: Boolean, target: MediaItem? = null, showIndexBadge: Boolean = true) {
        gestureContainer.isVisible = false

        // Порог срабатывания (50% экрана)
        val thresholdPassed = abs(offsetPx) > (screenWidth / 2)

        // Прозрачность подсказки: ярче, когда готовы переключить
        val hintAlpha = if (thresholdPassed) 1.0f else 0.7f
        val context = rootView.context

        if (offsetPx > 0) {
            // === PREV (Слева) ===
            overlayNext.isVisible = false
            overlayPrev.isVisible = true

            // Двигаем шторку
            overlayPrev.translationX = -screenWidth.toFloat() + offsetPx

            textPrevTitle.text = title
            textPrevHint.alpha = hintAlpha

            setSwipeTarget(iconPrev, cardPrev, target, if (isExitMode) R.drawable.ic_luna_exit else R.drawable.ic_luna_player_previous, showIndexBadge)
            if (isExitMode) {
                textPrevHint.text = if (thresholdPassed)
                    context.getString(R.string.swipe_release_exit)
                else
                    context.getString(R.string.swipe_pull_exit)
            } else {
                textPrevHint.text = if (thresholdPassed)
                    context.getString(R.string.swipe_release_next)
                else
                    context.getString(R.string.swipe_pull_next)
            }

        } else {
            // === NEXT (Справа) ===
            overlayPrev.isVisible = false
            overlayNext.isVisible = true

            // Двигаем шторку
            overlayNext.translationX = screenWidth.toFloat() + offsetPx

            textNextTitle.text = title
            textNextHint.alpha = hintAlpha

            setSwipeTarget(iconNext, cardNext, target, if (isExitMode) R.drawable.ic_luna_exit else R.drawable.ic_luna_player_next, showIndexBadge)
            if (isExitMode) {
                textNextHint.text = if (thresholdPassed)
                    context.getString(R.string.swipe_release_exit)
                else
                    context.getString(R.string.swipe_pull_exit)
            } else {
                textNextHint.text = if (thresholdPassed)
                    context.getString(R.string.swipe_release_next)
                else
                    context.getString(R.string.swipe_pull_next)
            }
        }
    }

    /**
     * Анимация завершения (растягивание на весь экран и действие)
     */
    fun animatePlaylistSwipeConfirm(isNext: Boolean, onAnimationEnd: () -> Unit) {
        val targetView = if (isNext) overlayNext else overlayPrev

        targetView.animate()
            .translationX(0f) // Доводим до центра (0)
            .setDuration(200)
            .withEndAction {
                onAnimationEnd()
                // Скрываем после действия (с задержкой или сразу, зависит от логики переключения)
                targetView.isVisible = false
            }
            .start()
    }

    /**
     * Анимация отмены (схлопывание обратно)
     */
    fun animatePlaylistSwipeCancel(screenWidth: Int) {
        if (overlayPrev.isVisible) {
            overlayPrev.animate()
                .translationX(-screenWidth.toFloat())
                .setDuration(300)
                .withEndAction { overlayPrev.isVisible = false }
                .start()
        }
        if (overlayNext.isVisible) {
            overlayNext.animate()
                .translationX(screenWidth.toFloat())
                .setDuration(300)
                .withEndAction { overlayNext.isVisible = false }
                .start()
        }
    }

    fun showSeekOverlay(deltaMs: Long, targetTimeMs: Long, isLive: Boolean = false, liveOffsetMs: Long = 0L) {
        seekOverlay.isVisible = true
        val sign = if (deltaMs > 0) "+" else "-"
        val absDelta = abs(deltaMs)
        val deltaStr = if (absDelta < 60000) "${absDelta / 1000}s" else formatTime(absDelta)
        seekDeltaText.text = rootView.context.getString(R.string.seek_delta_format, sign, deltaStr)
        if (isLive) {
            // В эфире показываем реальное время, на которое целимся
            val wallClockTarget = System.currentTimeMillis() - abs(liveOffsetMs)
            seekTargetText.text = timeFormatSeconds.format(Date(wallClockTarget))
        } else {
            seekTargetText.text = formatTime(targetTimeMs)
        }
    }

    fun hideSeekOverlay() {
        seekOverlay.isVisible = false
    }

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
        errorScreen.isVisible = false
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
    fun updateTimeLabels(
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

    fun showControls(focusOnSeekBar: Boolean = false) {
        if (inPictureInPicture) return
        controlsView.visibility = View.VISIBLE
        positionInitialLoader()
        topInfoPanel.visibility = View.VISIBLE
        updateClockVisibility() // Скрываем одиночные часы, т.к. показана панель

        if (focusOnSeekBar) seekBar.requestFocus() else playPauseButton.requestFocus()
    }

    fun hideControls(keepSkipFocus: Boolean = true) {
        val preserveSkip = keepSkipFocus && skipSegmentButton.hasFocus()
        controlsView.visibility = View.GONE
        positionInitialLoader()
        topInfoPanel.visibility = View.GONE
        updateClockVisibility() // Показываем одиночные часы, если они разрешены

        // Сохраняем фокус только если он уже был на кнопке: ручной уход не отменяем.
        if (preserveSkip && !inPictureInPicture && skipSegmentButton.isVisible &&
            !skipSegmentButton.isInTouchMode && skipSegmentButton.hasWindowFocus() &&
            skipSegmentButton.requestFocus()) return
        rootView.findViewById<View>(R.id.root_container).requestFocus()
    }

    fun loadPoster(uri: android.net.Uri?, playlistIndex: Int, playlistSize: Int, showIndex: Boolean) {
        val key = PosterKey(uri, playlistIndex, playlistSize, showIndex)
        if (posterKey == key) return
        posterKey = key
        PosterCard.bind(videoPoster, posterPlaceholderText, posterNumberBadge, uri, playlistIndex, playlistSize <= 1, showIndex)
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

    /** Процент — заполнение буфера, а не доля загруженного фильма. */
    internal fun updateBufferingState(isBuffering: Boolean, percent: Int?, artwork: PlayerArtwork?) {
        val visible = isBuffering && !inPictureInPicture && !errorScreen.isVisible
        val initial = visible && artwork != null
        bindLoadingArtwork(if (initial) artwork?.background else null)
        bindInitialLoadingInfo(if (initial) artwork else null)
        initialLoadingContainer.isVisible = initial
        bufferingContainer.isVisible = visible && !initial
        if (!visible) return

        val progress = if (initial) initialLoadingProgress else bufferingIndicator
        val label = if (initial) initialLoadingStatus else bufferingPercentage
        val context = rootView.context
        val fill = percent?.coerceIn(0, 100)
        progress.isIndeterminate = fill == null
        if (fill != null) {
            progress.progress = fill
            label.text = context.getString(R.string.buffer_percentage, fill)
        } else {
            label.setText(if (initial) R.string.luna_loading_preparing else R.string.luna_loading_buffering)
        }
        if (initial) positionInitialLoader()
    }

    /**
     * Сетевая статистика над полосой перемотки (режим BUFFER_DISPLAY_PANEL).
     */
    fun updateBufferDisplay(percent: Int, displayMode: Int, stats: com.lunaplayer.player.BufferStats?) {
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
