package com.lunaplayer.ui.controller

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewStub
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.isVisible
import coil.dispose
import com.lunaplayer.R
import com.lunaplayer.model.MediaItem
import com.lunaplayer.ui.PlayerArtwork
import com.lunaplayer.ui.PosterCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Только отображение жестов. Решения о перемотке, громкости и переключении принимает плеер. */
internal class PlaybackGestureOverlay(
    private val rootView: View,
    private val formatTime: (Long) -> String
) {
    val seekOverlay: View by lazy { inflateIndicator(R.id.seek_overlay_stub, R.id.seek_overlay) }
    val seekDeltaText: TextView by lazy { seekOverlay.findViewById(R.id.seek_delta) }
    val seekTargetText: TextView by lazy { seekOverlay.findViewById(R.id.seek_target_time) }

    // Touch-only indicators must not be constructed when a video is opened on TV.
    private fun inflateIndicator(stubId: Int, viewId: Int): View =
        rootView.findViewById<View>(viewId)
            ?: requireNotNull(rootView.findViewById<ViewStub>(stubId)).inflate()

    private val gestureContainer: View by lazy { inflateIndicator(R.id.gesture_indicator_container_stub, R.id.gesture_indicator_container) }
    private val gestureIcon: ImageView by lazy { rootView.findViewById(R.id.gesture_icon) }
    private val gestureProgress: ProgressBar by lazy { rootView.findViewById(R.id.gesture_progress) }
    private val gestureText: TextView by lazy { rootView.findViewById(R.id.gesture_text) }

    private val rewindOverlay: View by lazy { inflateIndicator(R.id.rewind_overlay_stub, R.id.rewind_overlay) }
    private val ffwdOverlay: View by lazy { inflateIndicator(R.id.ffwd_overlay_stub, R.id.ffwd_overlay) }
    private val rewindText: TextView by lazy { rootView.findViewById(R.id.rewind_text) }
    private val ffwdText: TextView by lazy { rootView.findViewById(R.id.ffwd_text) }

    private fun hideIndicator(id: Int) {
        rootView.findViewById<View>(id)?.isVisible = false
    }

    // Never inflate full-screen swipe layers during normal TV playback or cleanup.
    private val swipeLayers = lazy {
        rootView.findViewById<ViewStub>(R.id.swipe_overlays_stub)?.inflate() ?: rootView
    }
    private val overlayPrev: View by lazy { swipeLayers.value.findViewById(R.id.overlay_swipe_prev) }
    private val iconPrev: ImageView by lazy { swipeLayers.value.findViewById(R.id.icon_swipe_prev) }
    private val textPrevTitle: TextView by lazy { swipeLayers.value.findViewById(R.id.text_swipe_prev_title) }
    private val textPrevHint: TextView by lazy { swipeLayers.value.findViewById(R.id.text_swipe_prev_hint) }
    private val cardPrev: View by lazy { swipeLayers.value.findViewById(R.id.card_swipe_prev) }

    private val overlayNext: View by lazy { swipeLayers.value.findViewById(R.id.overlay_swipe_next) }
    private val iconNext: ImageView by lazy { swipeLayers.value.findViewById(R.id.icon_swipe_next) }
    private val textNextTitle: TextView by lazy { swipeLayers.value.findViewById(R.id.text_swipe_next_title) }
    private val textNextHint: TextView by lazy { swipeLayers.value.findViewById(R.id.text_swipe_next_hint) }
    private val cardNext: View by lazy { swipeLayers.value.findViewById(R.id.card_swipe_next) }
    // Видео, уже показанное в карточке шторки (свайп обновляет шторку на каждом движении пальца)
    private val boundSwipeCards = mutableMapOf<View, String?>()
    private val hideHandler = Handler(Looper.getMainLooper())
    private val hideGestureRunnable = Runnable {
        hideIndicator(R.id.gesture_indicator_container)
        hideIndicator(R.id.rewind_overlay)
        hideIndicator(R.id.ffwd_overlay)
    }

    private val timeFormatSeconds by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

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
            hideIndicator(R.id.rewind_overlay)
            ffwdText.text = "+${seconds}"
        } else {
            hideIndicator(R.id.ffwd_overlay)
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
        hideIndicator(R.id.gesture_indicator_container)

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
        if (!swipeLayers.isInitialized()) return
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
        hideIndicator(R.id.seek_overlay)
    }

    /** В PiP скрываем индикаторы и отменяем отложенные действия шторки. */
    fun hideImmediately() {
        hideHandler.removeCallbacks(hideGestureRunnable)
        val layers = listOfNotNull(rootView.findViewById<View>(R.id.seek_overlay),
            rootView.findViewById<View>(R.id.gesture_indicator_container),
            rootView.findViewById<View>(R.id.rewind_overlay),
            rootView.findViewById<View>(R.id.ffwd_overlay)) +
            if (swipeLayers.isInitialized()) listOf(overlayPrev, overlayNext) else emptyList()
        layers.forEach {
            it.animate().withEndAction(null).cancel()
            it.isVisible = false
        }
    }

    /** Освобождаем постеры и отложенные действия при уничтожении экрана. */
    fun release() {
        for (card in if (swipeLayers.isInitialized()) listOf(cardPrev, cardNext) else emptyList()) {
            card.findViewById<ImageView>(R.id.swipe_poster_image).apply {
                dispose()
                setImageDrawable(null)
            }
        }
        boundSwipeCards.clear()
        hideImmediately()
    }
}
