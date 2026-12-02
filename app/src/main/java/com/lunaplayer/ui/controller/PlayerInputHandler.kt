package com.lunaplayer.ui.controller

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import androidx.core.view.isVisible
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.RemoteSeekLogic
import com.lunaplayer.viewmodel.PlayerViewModel

class PlayerInputHandler(
    private val viewModel: PlayerViewModel,
    private val ui: PlayerUiController,
    private val repo: SettingsRepository,
    private val onShowMainMenu: () -> Unit,
    private val onShowControls: () -> Unit,
    private val onHideControls: () -> Unit,
    private val onResetHideTimer: () -> Unit,
    private val onShowPlaylist: () -> Unit
) {

    private val upNavigation = RemoteUpNavigation()

    private var seekAccelerationCount = 0
    private var lastSeekTime = 0L
    private var lastKeyCode = 0
    private val seekResetHandler = Handler(Looper.getMainLooper())
    private val seekResetRunnable = Runnable {
        seekAccelerationCount = 0
        lastKeyCode = 0
    }

    private var pendingSeekPosition: Long = -1L
    private var pendingSeekDelta: Long = 0L
    private val performSeekHandler = Handler(Looper.getMainLooper())
    private val performSeekRunnable = Runnable {
        if (pendingSeekPosition != -1L) {
            viewModel.seekTo(pendingSeekPosition)
            ui.hideSeekOverlay()

            // Сбрасываем состояние
            pendingSeekPosition = -1L
            pendingSeekDelta = 0L

            performSeekHandler.removeCallbacksAndMessages(null) // Чистим старые отложенные сбросы

            // Через небольшую задержку разрешаем обновление UI от плеера
            performSeekHandler.postDelayed({ viewModel.isUserInteracting = false }, 500)
        }
    }

    fun handleKeyEvent(event: KeyEvent, currentFocus: View?): Boolean {
        // Do not open OSD or change playback before initial preparation is complete.
        // BACK, system volume and other system keys must still reach Android.
        if (ui.isInitialLoading && when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                KeyEvent.KEYCODE_MEDIA_REWIND -> true
                else -> false
            }) {
            upNavigation.reset()
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false

        // 2. Навигация в плеере
        if (ui.controlsView.isVisible && viewModel.zapPreviewItem.value == null) onResetHideTimer()

        // Эфирный режим: OK — плейлист, Влево/Вправо — каналы.
        val isLiveMode = viewModel.isOverallLiveMode()
        // Passive OSD is visible as a whole but does not capture remote navigation.
        val controlsActive = ui.controlsView.isVisible && !ui.isPassiveOsd
        val isOkKey = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        // OK во время выбора канала - переключаем сразу
        if (isOkKey && viewModel.confirmZap()) return true
        if (event.keyCode != KeyEvent.KEYCODE_DPAD_LEFT && event.keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) {
            viewModel.stopZap()
        }

        // Два самостоятельных нажатия «Вверх», а не автоповтор удерживаемой кнопки.
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            val action = if (isLiveMode) SettingsRepository.UP_ACTION_CONTROLS else repo.getUpButtonAction()
            when (upNavigation.onUp(action, controlsActive, event.repeatCount > 0)) {
                RemoteUpNavigation.Action.SHOW_CONTROLS -> { onShowControls(); return true }
                RemoteUpNavigation.Action.SHOW_MENU -> { onShowMainMenu(); return true }
                RemoteUpNavigation.Action.CONSUME -> return true
                RemoteUpNavigation.Action.NAVIGATE -> Unit
            }
        } else {
            upNavigation.reset()
        }

        // Вниз выбирает видимую кнопку пропуска; OK активирует её, только когда она в фокусе.
        if (ui.skipSegmentButton.isVisible) {
            if (currentFocus?.id == R.id.button_skip_segment) {
                if (isOkKey) {
                    if (event.repeatCount == 0) ui.skipSegmentButton.performClick()
                    return true
                }
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    onShowControls()
                    return true
                }
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    // Пользователь намеренно покинул кнопку; следующий OK снова управляет плеером.
                    ui.hideControls(keepSkipFocus = false)
                    return true
                }
            } else if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && !ui.controlsView.isVisible) {
                ui.skipSegmentButton.requestFocus()
                return true
            } else if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && currentFocus?.id == R.id.seek_bar) {
                ui.skipSegmentButton.requestFocus()
                return true
            }
        }

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (!controlsActive && isLiveMode) {
                    onShowPlaylist()
                    return true
                }
                if (!controlsActive) {
                    when (repo.getOkButtonAction()) {
                        SettingsRepository.OK_ACTION_PAUSE -> viewModel.togglePlayPause()
                        SettingsRepository.OK_ACTION_PANEL -> onShowControls()
                        else -> { // OK_ACTION_PAUSE_PANEL (по умолчанию)
                            viewModel.togglePlayPause()
                            onShowControls()
                        }
                    }
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!controlsActive) {
                    when (if (isLiveMode) SettingsRepository.DOWN_ACTION_CONTROLS else repo.getDownButtonAction()) {
                        SettingsRepository.DOWN_ACTION_PLAYLIST -> onShowPlaylist()
                        SettingsRepository.DOWN_ACTION_MENU -> onShowMainMenu()
                        else -> onShowControls()
                    }
                    return true
                }
                // Если фокус на кнопках управления, переходим в плейлист
                if (currentFocus?.id in listOf(
                        R.id.button_play_pause, R.id.button_rewind,
                        R.id.button_ffwd, R.id.button_prev, R.id.button_next
                    )
                ) {
                    onShowPlaylist()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                if (ui.controlsView.isVisible && currentFocus?.id == R.id.seek_bar) {
                    onHideControls()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!controlsActive && isLiveMode) {
                    viewModel.zapChannel(if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)
                    return true
                }
                if (!controlsActive) {
                    // Показываем контролы и фокусируемся на сикбаре
                    ui.showControls(focusOnSeekBar = true)
                    onResetHideTimer()
                    if (repo.isSeekOnFirstArrowEnabled() && ui.controlsView.isVisible) {
                        handleSeekBarSeek(event.keyCode)
                    }
                    // By default the first arrow only reveals the seek bar.
                    return true
                }

                if (currentFocus?.id == R.id.seek_bar) {
                    handleSeekBarSeek(event.keyCode)
                    // Visible controls already extended their deadline at dispatch entry.
                    return true
                }
                return false
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                viewModel.togglePlayPause()
                onShowControls()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                viewModel.nextTrack()
                onShowControls()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                viewModel.prevTrack()
                onShowControls()
                return true
            }
        }
        return false
    }

    private fun handleSeekBarSeek(keyCode: Int) {
        val duration = viewModel.duration.value ?: 0L
        if (duration <= 0) return

        val delayMillis = 500L // Считаем серию нажатий в пределах этого времени

        performSeekHandler.removeCallbacks(performSeekRunnable)

        val currentTime = System.currentTimeMillis()

        if (lastKeyCode == keyCode && currentTime - lastSeekTime < delayMillis) {
            seekAccelerationCount++
        } else {
            seekAccelerationCount = 0
        }
        lastSeekTime = currentTime
        lastKeyCode = keyCode

        // Сброс счетчика при бездействии
        seekResetHandler.removeCallbacks(seekResetRunnable)
        seekResetHandler.postDelayed(seekResetRunnable, delayMillis)

        val fixedSeconds = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT)
            repo.getSeekBackSeconds() else repo.getSeekForwardSeconds()
        val step = RemoteSeekLogic.stepMs(duration, repo.isAdaptiveSeekEnabled(),
            fixedSeconds, repo.isSeekAccelerationEnabled(), seekAccelerationCount)

        // Определяем текущую базу для перемотки
        // Если мы уже мотаем (pendingSeekPosition != -1), то мотаем оттуда.
        // Иначе берем текущую позицию плеера как источник истины.
        val startPos = if (pendingSeekPosition != -1L) pendingSeekPosition else viewModel.player?.currentPosition ?: ui.seekBar.progress.toLong()

        val target = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT)
            (startPos - step).coerceAtLeast(0)
        else
            (startPos + step).coerceAtMost(duration)

        // Обновляем состояние
        pendingSeekPosition = target

        // Считаем общую дельту от реальной позиции плеера (для оверлея)
        val realPos = viewModel.player?.currentPosition ?: 0L
        pendingSeekDelta = target - realPos

        val speed = viewModel.playbackSpeed.value ?: 1.0f
        val isLive = viewModel.isLive.value ?: false
        val liveOffset = if (isLive) (duration - target).coerceAtLeast(0)  else 0L

        // Обновляем UI (но не плеер!)
        viewModel.isUserInteracting = true
        ui.updateSeekProgress(target.toInt())
        ui.updateTimeLabels(target, duration, speed, isLive, liveOffset)
        ui.showSeekOverlay(pendingSeekDelta, target, isLive, liveOffset)

        // Планируем выполнение seek через 500мс (как сброс ускорения)
        // Если пользователь нажмет еще раз до этого времени, таймер сбросится
        performSeekHandler.postDelayed(performSeekRunnable, delayMillis)
    }

    fun cleanup() {
        upNavigation.reset()
        seekResetHandler.removeCallbacksAndMessages(null)
        performSeekHandler.removeCallbacksAndMessages(null)
    }
}