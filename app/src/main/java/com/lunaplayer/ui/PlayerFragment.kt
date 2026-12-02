package com.lunaplayer.ui

import android.annotation.SuppressLint
import com.lunaplayer.utils.startupTrace
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LiveData
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.TrackLogic
import com.lunaplayer.logic.TrackMenuLogic
import com.lunaplayer.logic.HomeLogic
import com.lunaplayer.model.MenuItem
import com.lunaplayer.model.PlaybackSpeed
import com.lunaplayer.model.ResizeMode
import com.lunaplayer.ui.controller.PlaybackSideMenu
import com.lunaplayer.ui.controller.PlaybackLevelDialog
import com.lunaplayer.ui.controller.PlayerInputHandler
import com.lunaplayer.ui.controller.PlayerTimerController
import com.lunaplayer.ui.controller.PlayerTouchHandler
import com.lunaplayer.ui.controller.PlayerUiController
import com.lunaplayer.ui.controller.SettingsNavigationController
import com.lunaplayer.ui.controller.SettingsPageInflater
import com.lunaplayer.ui.controller.SettingsWarmupPolicy
import com.lunaplayer.ui.controller.StartupOsdInflater
import com.lunaplayer.utils.IntentUtils
import com.lunaplayer.utils.isLunaTv
import com.lunaplayer.utils.afr.AfrFormatItem
import com.lunaplayer.utils.afr.AutoFrameRateHelper
import com.lunaplayer.utils.afr.DisplayHolder
import com.lunaplayer.utils.afr.DisplaySyncHelper
import com.lunaplayer.utils.afr.TvQuickActions
import com.lunaplayer.viewmodel.PlayerViewModel
import com.lunaplayer.viewmodel.SPEED_MENU_CUSTOM
import com.lunaplayer.viewmodel.SUBTITLE_MENU_LOAD_FILE
import com.lunaplayer.viewmodel.PlaylistUiState
import com.lunaplayer.viewmodel.UpdateViewModel
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerFragment : Fragment() {

    private var dimJob: Job? = null
    private var embeddedSettings: EmbeddedSettingsSession? = null
    private var settingsWarmupJob: Job? = null
    private var preparedSettingsPage: SettingsPageInflater? = null
    private var lastSettingsWarmupInputAt = 0L
    private var settingsWasPlaying = false
    internal val isSettingsOpen: Boolean get() = embeddedSettings?.isShowing == true

    internal fun handleSettingsKey(event: KeyEvent): Boolean = embeddedSettings?.handleKey(event) == true

    // Время первого нажатия "Назад" для подтверждения выхода
    private var lastExitBackPressMs = 0L
    private val speedDialog = PlaybackLevelDialog()
    private var resumeDialog: Dialog? = null
    private var groupDialog: Dialog? = null
    private var inPictureInPicture = false
    private var skipPreviousFocusId = View.NO_ID
    private var skipFocusPending = false
    private val skipWindowFocusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
        if (hasFocus) requestPendingSkipFocus()
    }
    private val viewModel: PlayerViewModel by activityViewModels()
    private val updateViewModel: UpdateViewModel by viewModels()

    private val sideMenu = PlaybackSideMenu()

    // Контроллеры
    private var _ui: PlayerUiController? = null
    private var attachedSurfacePlayer: Player? = null
    private var startupObserverTimings: MutableMap<String, Long>? = null
    private val ui get() = _ui!!
    private lateinit var inputHandler: PlayerInputHandler
    private lateinit var timerController: PlayerTimerController

    // Накопление перемотки по двойному тапу
    private var doubleTapSeekSeconds = 0
    private val doubleTapResetHandler = Handler(Looper.getMainLooper())
    private val performDoubleTapSeekRunnable = Runnable {
        if (doubleTapSeekSeconds != 0) {
            val current = viewModel.currentPosition.value ?: 0L
            val target = current + (doubleTapSeekSeconds * 1000L)
            viewModel.seekTo(target.coerceAtLeast(0))
            doubleTapSeekSeconds = 0
        }
    }

    // Накопитель для плавного изменения громкости
    private var volumeAccumulator = 0f

    // Переменные для горизонтального свайпа
    private var swipeAction = SettingsRepository.SWIPE_NONE
    private var verticalGesturesEnabled = true // Жесты громкости и яркости
    private var hiddenControlButtons: Set<String> = emptySet() // Кнопки, скрытые в настройках

    // Масштабирование двумя пальцами (только 2D)
    private var pinchZoom = 100f
    private var bufferDisplayMode = SettingsRepository.BUFFER_DISPLAY_OFF
    private var isSwipeSeeking = false
    private var swipeSeekStartPosition = 0L
    private var swipeSeekCurrentPosition = 0L

    // Состояние для плейлиста
    private var swipePlaylistAccumulator = 0f
    private var isPlaylistSwipeActive = false

    // Храним, что именно мы сейчас тянем (для finish)
    private var currentSwipeTargetIsNext: Boolean? = null
    private var currentSwipeIsExit: Boolean = false


    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = startupTrace("fragment.createView") {
        val view = startupTrace("fragment.inflate") {
            val root = inflater.inflate(R.layout.player_fragment, container, false)
            StartupOsdInflater.install(root, inflater, (activity as? PlayerActivity)?.takeStartupOsd())
            root
        }

        _ui = startupTrace("fragment.controller") { PlayerUiController(view) }

        timerController = PlayerTimerController(
            scope = viewLifecycleOwner.lifecycleScope,
            onHideControls = {
                if (ui.controlsView.isVisible && viewModel.zapPreviewItem.value == null) ui.hideControls()
            },
            clockViews = listOf(ui.standaloneClock, ui.textClock)
        )

        // Используем Application Context для репозитория, чтобы избежать утечек
        val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)

        timerController.controlsTimeoutMs = settingsRepo.getOsdTimeoutSeconds() * 1000L

        // Устанавливаем видимость часов на основе настроек
        ui.updateClockTransparency(settingsRepo.getClockTransparency())
        applyBufferDisplayMode(settingsRepo.getBufferDisplayMode())

        inputHandler = PlayerInputHandler(
            viewModel, ui,
            settingsRepo,
            onShowMainMenu = { showMainMenu() },
            onShowControls = { ui.showControls(); timerController.resetControlsTimer() },
            onHideControls = { ui.hideControls() },
            onResetHideTimer = { timerController.resetControlsTimer() },
            onShowPlaylist = { showPlaylist() }
        )

        swipeAction = settingsRepo.getHorizontalSwipeAction()
        verticalGesturesEnabled = settingsRepo.isVolumeBrightnessGesturesEnabled()
        hiddenControlButtons = settingsRepo.getHiddenControlButtons()
        ui.buttonBack.isVisible = settingsRepo.isBackButtonEnabled()

        // === ИНИЦИАЛИЗАЦИЯ ЖЕСТОВ ===
        val displayMetrics = resources.displayMetrics

        // Remote-only sessions never need to allocate touch detectors during startup.
        val touchHandler by lazy(LazyThreadSafetyMode.NONE) { PlayerTouchHandler(
            context = requireContext(),
            screenWidth = displayMetrics.widthPixels,
            onSingleTap = {
                // Логика одиночного тапа (показать/скрыть контролы)
                if (ui.controlsView.isVisible) {
                    ui.hideControls()
                } else {
                    ui.showControls()
                    timerController.resetControlsTimer()
                }
            },
            onDoubleTapSeek = { forward ->
                handleDoubleTapSeek(forward)
            },
            onVolumeChange = { deltaPercent ->
                changeVolume(deltaPercent)
            },
            onBrightnessChange = { deltaPercent ->
                changeBrightness(deltaPercent)
            },
            onHorizontalScroll = { deltaX ->
                handleHorizontalSwipe(deltaX, displayMetrics.widthPixels)
            },
            onGestureEnd = {
                ui.hideGestureIndicatorDelayed()
                volumeAccumulator = 0f

                // Завершение горизонтального свайпа
                finishHorizontalSwipe()
            },
            isVerticalGesturesEnabled = { verticalGesturesEnabled }
        ) }

        val gestureDetector by lazy(LazyThreadSafetyMode.NONE) { GestureDetector(requireContext(), touchHandler) }

        // Двумя пальцами: развести/свести - масштаб (режим "Масштаб" 100-200%), двигать - сдвиг картинки
        val scaleDetector by lazy(LazyThreadSafetyMode.NONE) { ScaleGestureDetector(requireContext(), object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private var lastFocusX = 0f
            private var lastFocusY = 0f

            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (touchHandler.isScrolling) return false
                pinchZoom = if (viewModel.resizeMode.value == ResizeMode.SCALE) {
                    (viewModel.zoomScale.value ?: 100).toFloat()
                } else {
                    100f
                }
                lastFocusX = detector.focusX
                lastFocusY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                pinchZoom = (pinchZoom * detector.scaleFactor).coerceIn(100f, 200f)
                val percent = pinchZoom.roundToInt()
                if (percent != viewModel.zoomScale.value || viewModel.resizeMode.value != ResizeMode.SCALE) {
                    viewModel.setZoomScale(percent)
                }
                ui.panVideo(detector.focusX - lastFocusX, detector.focusY - lastFocusY)
                lastFocusX = detector.focusX
                lastFocusY = detector.focusY
                return true
            }
        }).apply {
            // Двойной тап с протяжкой не масштабирует: двойной тап - перемотка
            isQuickScaleEnabled = false
        } }

        // Вешаем слушатель на корневой контейнер
        view.findViewById<View>(R.id.root_container).setOnTouchListener { _, event ->
            if (ui.isInitialLoading) return@setOnTouchListener true
            if (event.action == MotionEvent.ACTION_DOWN) {
                lastSettingsWarmupInputAt = SystemClock.elapsedRealtime()
                resetDimTimer() // Осветляем при касании
            }
            if (event.action == MotionEvent.ACTION_UP) {
                touchHandler.onActionUp()
            }
            if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && !touchHandler.isScrolling) {
                touchHandler.onMultiTouch()
            }
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            true // Поглощаем событие
        }

        view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) = startupTrace("fragment.viewCreated") {
        super.onViewCreated(view, savedInstanceState)

        // Сохраняем оригинальный режим ТВ при старте
        startupTrace("fragment.afrSave") {
            AutoFrameRateHelper.instance(requireContext()).saveOriginalState(requireActivity())
        }

        view.requestFocus()
        view.viewTreeObserver.addOnWindowFocusChangeListener(skipWindowFocusListener)
        startupTrace("fragment.controls") { setupControls() }
        startupObserverTimings = linkedMapOf()
        startupTrace("fragment.observers") { observeViewModel() }
        // Update checks are independent of playback and must not run inside the initial traversal.
        val owner = viewLifecycleOwner
        view.doOnPreDraw {
            val timings = startupObserverTimings
            startupObserverTimings = null
            if (timings != null) {
                val largest = timings.entries.sortedByDescending { it.value }.take(5)
                    .joinToString(",") { "${it.key}:${it.value / 1_000_000L}" }
                android.util.Log.i("LunaStartup", "fragment.initialObservers: totalMs=${timings.values.sum() / 1_000_000L} sources=${timings.size} topMs=$largest")
            }
            view.post {
                if (this.view === view && owner.lifecycle.currentState != Lifecycle.State.DESTROYED) {
                    startupTrace("fragment.updateObservers") { observeUpdates() }
                }
            }
        }
        startupTrace("fragment.backHandler") { setupBackPressedHandler() }
        startupTrace("fragment.clock") { timerController.startClock() }

        startupTrace("fragment.surface") { viewModel.player?.let(::attachSurfaceToPlayer) }

        // Подписываемся на событие пересоздания плеера
        viewModel.playerRecreatedEvent.observe(viewLifecycleOwner) { newPlayer ->
            // Плеер обновился. Нужно привязать Surface.
            attachSurfaceToPlayer(newPlayer)
        }
    }

    private fun attachSurfaceToPlayer(player: Player) {
        val controller = _ui ?: return
        if (player !== viewModel.player || player === attachedSurfacePlayer) return
        player.setVideoSurfaceView(controller.standardSurfaceView)
        attachedSurfacePlayer = player
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (_ui == null || !::inputHandler.isInitialized) return false

        // Осветляем экран, если пользователь нажал любую кнопку на пульте
        if (event.action == KeyEvent.ACTION_DOWN) {
            lastSettingsWarmupInputAt = SystemClock.elapsedRealtime()
            resetDimTimer()
        }

        val handled = inputHandler.handleKeyEvent(event, activity?.currentFocus)
        return handled
    }

    // === ЛОГИКА ЖЕСТОВ ===

    private fun handleDoubleTapSeek(forward: Boolean) {
        doubleTapResetHandler.removeCallbacks(performDoubleTapSeekRunnable)

        // Если направление сменилось, сбрасываем накопление
        if ((forward && doubleTapSeekSeconds < 0) || (!forward && doubleTapSeekSeconds > 0)) {
            doubleTapSeekSeconds = 0
        }

        val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)
        val step = if (forward) settingsRepo.getSeekForwardSeconds() else settingsRepo.getSeekBackSeconds()
        if (forward) doubleTapSeekSeconds += step else doubleTapSeekSeconds -= step

        ui.showDoubleTapOverlay(doubleTapSeekSeconds > 0, abs(doubleTapSeekSeconds))

        // Выполняем перемотку через небольшую задержку, чтобы пользователь мог тапнуть еще раз
        doubleTapResetHandler.postDelayed(performDoubleTapSeekRunnable, 600)
    }

    private fun changeVolume(deltaPercent: Float) {
        val audioManager = requireContext().getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

        val stepsDelta = deltaPercent * maxVolume * 1.2f

        volumeAccumulator += stepsDelta

        // Применяем изменения к системе, если накопился целый шаг
        if (abs(volumeAccumulator) >= 1.0f) {
            val stepsToApply = volumeAccumulator.toInt()
            volumeAccumulator -= stepsToApply // Оставляем дробную часть для плавности

            val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val newSystemVolume = (currentVolume + stepsToApply).coerceIn(0, maxVolume)

            if (newSystemVolume != currentVolume) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newSystemVolume, 0)
            }
        }

        // Обновляем UI всегда, используя (Текущая громкость + Остаток аккумулятора)
        val finalSystemVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val visualVolume = (finalSystemVolume + volumeAccumulator).coerceIn(0f, maxVolume.toFloat())
        val percent = (visualVolume * 100) / maxVolume
        ui.showVolumeIndicator(percent.toInt())
    }

    private fun changeBrightness(deltaPercent: Float) {
        val window = requireActivity().window
        val lp = window.attributes

        // Если яркость еще не задана вручную, берем системную (примерно 0.5 как fallback)
        var currentBrightness = if (lp.screenBrightness < 0) 0.5f else lp.screenBrightness

        // deltaPercent приходит как доля экрана (например 0.05)
        currentBrightness = (currentBrightness + deltaPercent).coerceIn(0.01f, 1.0f)

        lp.screenBrightness = currentBrightness
        window.attributes = lp

        ui.showBrightnessIndicator((currentBrightness * 100).toInt())
    }

    private fun handleHorizontalSwipe(deltaX: Float, screenWidth: Int) {
        if (swipeAction == SettingsRepository.SWIPE_NONE) return

        if (swipeAction == SettingsRepository.SWIPE_SEEK) {
            // === SEEK MODE (Перемотка) ===
            val duration = viewModel.duration.value ?: 0L
            if (duration <= 0) return

            if (!isSwipeSeeking) {
                isSwipeSeeking = true
                swipeSeekStartPosition = viewModel.currentPosition.value ?: 0L
                swipeSeekCurrentPosition = swipeSeekStartPosition
                timerController.stopControlsTimer()
            }

            // Чувствительность: Полный экран = 300 секунд
            val seekSensitivity = 300_000L
            val timeDelta = ((deltaX / screenWidth) * seekSensitivity).toLong()

            swipeSeekCurrentPosition = (swipeSeekCurrentPosition + timeDelta).coerceIn(0, duration)

            // Используем центральный оверлей (тот же, что и для кнопок)
            val totalDelta = swipeSeekCurrentPosition - (viewModel.player?.currentPosition ?: 0L)
            val isLive = viewModel.isLive.value ?: false
            val liveOffset = if (isLive) ((viewModel.duration.value ?: 0L) - swipeSeekCurrentPosition).coerceAtLeast(0) else 0L
            ui.showSeekOverlay(totalDelta, swipeSeekCurrentPosition, isLive, liveOffset)

            // Визуально двигаем сикбар
            ui.updateSeekProgress(swipeSeekCurrentPosition.toInt())
            updateTimeLabelsUI(swipeSeekCurrentPosition)
        }
        else if (swipeAction == SettingsRepository.SWIPE_PLAYLIST || swipeAction == SettingsRepository.SWIPE_EXIT_NEXT) {
            // === PLAYLIST MODE (в режиме "Выход или След" вправо - всегда выход) ===
            swipePlaylistAccumulator += deltaX
            isPlaylistSwipeActive = true
            val showIndexBadge = SettingsRepository.getInstance(requireContext().applicationContext).isShowPlaylistIndexEnabled()

            // В эфирном режиме листаем каналы текущей группы по кругу
            val isLiveMode = viewModel.isOverallLiveMode()

            if (swipePlaylistAccumulator < 0) {
                // Тянем ВЛЕВО -> NEXT
                currentSwipeTargetIsNext = true
                val liveItem = if (isLiveMode) viewModel.getRelativePlaylistItem(1) else null
                val nextTitle = liveItem?.title ?: viewModel.getNextTrackTitle()

                if (nextTitle != null) {
                    currentSwipeIsExit = false
                    // Передаем название и карточку следующего видео
                    val targetItem = liveItem ?: viewModel.getAdjacentPlaylistItem(next = true)
                    ui.updatePlaylistSwipe(swipePlaylistAccumulator, screenWidth, nextTitle, false, targetItem, showIndexBadge)
                } else {
                    currentSwipeIsExit = true
                    ui.updatePlaylistSwipe(swipePlaylistAccumulator, screenWidth, getString(R.string.action_exit), true)
                }
            } else {
                // Тянем ВПРАВО -> PREV
                currentSwipeTargetIsNext = false
                val exitOnly = swipeAction == SettingsRepository.SWIPE_EXIT_NEXT
                val liveItem = if (isLiveMode && !exitOnly) viewModel.getRelativePlaylistItem(-1) else null
                val prevTitle = if (exitOnly) null else liveItem?.title ?: viewModel.getPrevTrackTitle()

                if (prevTitle != null) {
                    currentSwipeIsExit = false
                    // Передаем название и карточку предыдущего видео
                    val targetItem = liveItem ?: viewModel.getAdjacentPlaylistItem(next = false)
                    ui.updatePlaylistSwipe(swipePlaylistAccumulator, screenWidth, prevTitle, false, targetItem, showIndexBadge)
                } else {
                    currentSwipeIsExit = true
                    ui.updatePlaylistSwipe(swipePlaylistAccumulator, screenWidth, getString(R.string.action_exit), true)
                }
            }
        }
    }

    private fun finishHorizontalSwipe() {
        val screenWidth = resources.displayMetrics.widthPixels

        // 1. Завершение перемотки
        if (swipeAction == SettingsRepository.SWIPE_SEEK && isSwipeSeeking) {
            viewModel.seekTo(swipeSeekCurrentPosition)
            ui.hideSeekOverlay()
            isSwipeSeeking = false
            timerController.resetControlsTimer()

            // Блокируем обновление UI от плеера на полсекунды, чтобы не дергалось
            viewModel.isUserInteracting = true
            Handler(Looper.getMainLooper()).postDelayed({
                viewModel.isUserInteracting = false
            }, 500)
        }

        // 2. Завершение свайпа плейлиста
        if (isPlaylistSwipeActive) {
            val threshold = screenWidth / 2 // Половина экрана
            val draggedDistance = abs(swipePlaylistAccumulator)

            if (draggedDistance > threshold) {
                // CONFIRM
                val isNext = currentSwipeTargetIsNext ?: true // fallback

                ui.animatePlaylistSwipeConfirm(isNext) {
                    if (currentSwipeIsExit) {
                        // Логика выхода
                        requireActivity().finish()
                    } else {
                        // Переключение трека
                        val liveTarget = if (viewModel.isOverallLiveMode()) {
                            viewModel.getRelativePlaylistItem(if (isNext) 1 else -1)
                        } else null
                        when {
                            liveTarget != null -> viewModel.playPlaylistItem(liveTarget.absoluteIndex)
                            isNext -> viewModel.nextTrack()
                            else -> viewModel.prevTrack()
                        }
                    }
                }
            } else {
                // CANCEL
                ui.animatePlaylistSwipeCancel(screenWidth)
            }

            // Сброс
            swipePlaylistAccumulator = 0f
            isPlaylistSwipeActive = false
            currentSwipeTargetIsNext = null
        }
    }
    private fun showSkipSegmentButton() {
        val button = ui.skipSegmentButton
        val undo = viewModel.canUndoSkip.value == true
        val visible = (viewModel.activeSkipSegment.value != null || undo) && !inPictureInPicture && !ui.isErrorVisible
        if (!visible) {
            val hadFocus = button.hasFocus()
            button.isVisible = false
            if (hadFocus) {
                val previous = view?.findViewById<View>(skipPreviousFocusId)
                if (previous?.isShown != true || !previous.requestFocus()) {
                    if (ui.controlsView.isVisible) ui.playPauseButton.requestFocus()
                    else view?.requestFocus()
                }
            }
            skipPreviousFocusId = View.NO_ID
            skipFocusPending = false
            return
        }

        val label = if (undo) R.string.skip_undo else R.string.skip_segment
        val newAction = !button.isVisible || button.text.toString() != getString(label)
        button.setText(label)
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (undo) R.drawable.ic_luna_segment_return else R.drawable.ic_luna_segment_skip, 0, 0, 0
        )
        button.isVisible = true
        button.bringToFront()

        if (newAction) skipFocusPending = !button.hasFocus()
        requestPendingSkipFocus()
    }

    private fun requestPendingSkipFocus() {
        val controller = _ui ?: return
        val button = controller.skipSegmentButton
        if (isSettingsOpen || !skipFocusPending || !button.isShown || inPictureInPicture || controller.isErrorVisible) return
        if (button.isInTouchMode) {
            skipFocusPending = false
            return
        }
        // Если сегмент появился в диалоге, ждём возврата фокуса окна.
        if (!button.hasWindowFocus() || sideMenu.isShowing ||
            speedDialog.isShowing || controller.isPlaylistDialogShowing) return
        if (button.hasFocus()) {
            skipFocusPending = false
            return
        }
        skipPreviousFocusId = view?.findFocus()?.id ?: View.NO_ID
        if (button.requestFocus()) skipFocusPending = false
    }

    private fun setupControls() {
        ui.skipSegmentButton.setOnClickListener {
            if (viewModel.canUndoSkip.value == true) viewModel.undoSegmentSkip()
            else viewModel.skipCurrentSegment()
            timerController.resetControlsTimer()
        }
        // Долгое нажатие на подробности ошибки копирует их (чтобы приложить к issue)
        ui.setErrorDetailsLongClickListener { details ->
            val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.error), details))
            Toast.makeText(requireContext(), R.string.error_copied, Toast.LENGTH_SHORT).show()
            true
        }
        updateControlButtonsVisibility()
        ui.buttonBack.setOnClickListener { requireActivity().finish() }
        ui.buttonPip.setOnClickListener {
            (activity as? PlayerActivity)?.enterPlayerPictureInPicture(showError = true)
        }
        // Основные клики
        ui.touchZoneTop.setOnClickListener {
            if (ui.isInitialLoading || sideMenu.isShowing) return@setOnClickListener

            // В эфирном режиме верхняя зона открывает плейлист
            if (viewModel.isOverallLiveMode()) {
                showPlaylist()
                return@setOnClickListener
            }

            // Получаем текущую настройку действия кнопки "Вверх"
            val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)

            when (settingsRepo.getUpButtonAction()) {
                SettingsRepository.UP_ACTION_MENU -> { // Боковое меню
                    ui.hideControls()
                    showMainMenu()
                }
                SettingsRepository.UP_ACTION_CONTROLS -> {
                    if (ui.controlsView.isVisible) {
                        ui.hideControls()
                        showMainMenu()
                    } else {
                        ui.showControls()
                        timerController.resetControlsTimer()
                    }
                }
                // UP_ACTION_NONE -> Ничего не делать
            }
        }

        ui.controlsView.setOnClickListener { timerController.resetControlsTimer() }

        // Кнопки плеера
        ui.playPauseButton.setOnClickListener { viewModel.togglePlayPause() }
        ui.rewindButton.setOnClickListener { viewModel.seekBack() }
        ui.ffwdButton.setOnClickListener { viewModel.seekForward() }
        ui.prevButton.setOnClickListener { viewModel.prevTrack() }
        ui.nextButton.setOnClickListener { viewModel.nextTrack() }

        ui.buttonSpeed.setOnClickListener {
            ui.hideControls()
            showPlaybackSpeedMenu()
        }

        ui.buttonAudio.setOnClickListener {
            ui.hideControls()
            showAudioTrackMenu()
        }

        ui.buttonSubs.setOnClickListener {
            ui.hideControls()
            showSubtitlesMenu()
        }

        ui.buttonSettings.setOnClickListener {
            ui.hideControls()
            showMainMenu()
        }
        ui.buttonSettings.setOnLongClickListener {
            openGlobalSettings()
            true
        }

        ui.buttonPlaylist.setOnClickListener { showPlaylist() }
        ui.buttonQuality.setOnClickListener { showQualityMenu() }

        // SeekBar
        ui.seekBar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val duration = seekBar?.max?.toLong() ?: 0L
                    val isLive = viewModel.isLive.value ?: false
                    val speed = viewModel.playbackSpeed.value ?: 1.0f

                    val liveOffset = if (isLive) (duration - progress.toLong()).coerceAtLeast(0) else 0L

                    ui.updateTimeLabels(progress.toLong(), duration, speed, isLive, liveOffset)
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {
                viewModel.isUserInteracting = true
                timerController.stopControlsTimer()
            }
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                seekBar?.progress?.let { viewModel.seekTo(it.toLong()) }
                viewModel.isUserInteracting = false
                timerController.resetControlsTimer()
            }
        })
    }

    /**
     * @param focusId ID элемента, на который нужно установить фокус.
     */
    private fun showMainMenu(focusId: String? = null) {
        if (ui.isInitialLoading) return
        val menuItems = viewModel.getMainMenuItems(requireContext())

        showSideMenu(getString(R.string.menu_main_title), menuItems, focusId) { selected ->
            if (selected == null) return@showSideMenu

            when (selected.id) {
                "audio" -> showAudioTrackMenu()
                "subtitles" -> showSubtitlesMenu()
                "segments" -> showSegmentsMenu()
                "sound" -> showSoundMenu()
                "speed" -> showPlaybackSpeedMenu()
                "global_settings" -> openGlobalSettings()
            }
        }
    }

    /** A single detached page, never a hidden Activity or an active settings model. */
    private fun scheduleSettingsWarmup() {
        if (settingsWarmupJob?.isActive == true || preparedSettingsPage != null || embeddedSettings != null) return
        val host = activity as? AppCompatActivity ?: return
        if (!host.isLunaTv() || SettingsRepository.getInstance(host.applicationContext).isFrameRateMatchingEnabled()) return
        if (!viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        settingsWarmupJob = viewLifecycleOwner.lifecycleScope.launch {
            // Keep speculative view creation out of startup, including initial adaptive selection.
            delay(SettingsWarmupPolicy.START_DELAY_MS)
            repeat(5) {
                val player = viewModel.player
                val itemId = player?.currentMediaItem?.mediaId
                val counters = player?.videoDecoderCounters
                if (player != null && itemId != null && counters != null && canWarmSettings()) {
                    counters.ensureUpdated()
                    val rendered = counters.renderedOutputBufferCount
                    val dropped = counters.droppedBufferCount
                    val position = player.currentPosition
                    val started = SystemClock.elapsedRealtime()
                    val speed = player.playbackParameters.speed
                    delay(SettingsWarmupPolicy.SAMPLE_MS)
                    if (player === viewModel.player && itemId == player.currentMediaItem?.mediaId &&
                        player.playbackParameters.speed == speed && canWarmSettings()) {
                        counters.ensureUpdated()
                        val now = SystemClock.elapsedRealtime()
                        if (SettingsWarmupPolicy.stable(
                                elapsedMs = now - started,
                                rendered = counters.renderedOutputBufferCount - rendered,
                                dropped = counters.droppedBufferCount - dropped,
                                positionDeltaMs = player.currentPosition - position,
                                speed = speed
                            )) {
                            val inflater = SettingsPageInflater(host)
                            preparedSettingsPage = inflater
                            inflater.prepareFirst(SettingsNavigationController.initialPageLayout(null, 0)) {
                                android.util.Log.i("LunaSettings", "warmup.ready: elapsedMs=${SystemClock.elapsedRealtime() - now}")
                                // The first page takes priority. Only prepare the detached shell if playback
                                // is still quiet and the user has not opened settings in the meantime.
                                if (preparedSettingsPage === inflater && canWarmSettings(allowPreparedPage = true)) {
                                    val shellStartedAt = SystemClock.elapsedRealtime()
                                    inflater.prepareShell {
                                        android.util.Log.i("LunaSettings", "warmup.shellReady: elapsedMs=${SystemClock.elapsedRealtime() - shellStartedAt}")
                                    }
                                }
                            }
                            android.util.Log.i("LunaSettings", "warmup.request: bufferMs=${player.totalBufferedDuration}")
                            return@launch
                        }
                    }
                } else {
                    delay(SettingsWarmupPolicy.SAMPLE_MS)
                }
            }
        }
    }

    private fun canWarmSettings(allowPreparedPage: Boolean = false): Boolean {
        val controller = _ui ?: return false
        val host = activity ?: return false
        val player = viewModel.player ?: return false
        return !host.isFinishing && !inPictureInPicture && embeddedSettings == null &&
            (allowPreparedPage || preparedSettingsPage == null) && viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            view?.hasWindowFocus() == true && !controller.isInitialLoading && !controller.isErrorVisible &&
            !controller.controlsView.isVisible && !sideMenu.isShowing && !speedDialog.isShowing &&
            !controller.isPlaylistDialogShowing && resumeDialog?.isShowing != true &&
            groupDialog?.isShowing != true && !viewModel.isUserInteracting &&
            SystemClock.elapsedRealtime() - lastSettingsWarmupInputAt >= SettingsWarmupPolicy.INPUT_QUIET_MS &&
            player.isPlaying && player.playbackState == Player.STATE_READY && !player.isLoading &&
            player.totalBufferedDuration >= SettingsWarmupPolicy.MIN_BUFFER_MS &&
            !viewModel.isDirectAudioOutput &&
            !SettingsRepository.getInstance(host.applicationContext).isFrameRateMatchingEnabled()
    }

    private fun cancelSettingsWarmup(discard: Boolean) {
        settingsWarmupJob?.cancel()
        settingsWarmupJob = null
        if (discard) {
            preparedSettingsPage?.release()
            preparedSettingsPage = null
        }
    }

    /** Переход без смены запрошенного режима экрана AFR и без старых колбэков меню. */
    private fun openGlobalSettings(focusItemId: Int = 0) {
        val host = activity ?: return
        if (_ui == null || inPictureInPicture || host.isFinishing || isSettingsOpen || ui.isInitialLoading) return
        val startedAt = SystemClock.elapsedRealtime()
        cancelSettingsWarmup(discard = false)
        val repo = SettingsRepository.getInstance(host.applicationContext)
        val playerRoot = view as? ViewGroup
        val container = playerRoot?.parent as? FrameLayout
        // Initial rollout: preserve existing behavior for AFR, direct HDMI output and update entry.
        if (host is AppCompatActivity && host.isLunaTv() && focusItemId == 0 &&
            !repo.isFrameRateMatchingEnabled() && !viewModel.isDirectAudioOutput &&
            playerRoot != null && container != null) {
            startupTrace("settings.openEmbedded") {
                timerController.stopControlsTimer()
                sideMenu.dismissSilently()
                ui.hideControls(keepSkipFocus = false)
                viewModel.stopZap()
                viewModel.saveCurrentSettings()
                settingsWasPlaying = viewModel.player?.playWhenReady == true
                showEmbeddedSettings(host, playerRoot, container, startedAt, 0)
                viewModel.player?.pause()
            }
            return
        }
        // A standalone screen has independent models and may change locale or reset preferences.
        cancelSettingsWarmup(discard = true)
        embeddedSettings?.release()
        embeddedSettings = null
        val intent = Intent(host, GlobalSettingsActivity::class.java).apply {
            putExtra(IntentUtils.EXTRA_SETTINGS_OPENED_AT, startedAt)
            if (focusItemId != 0) putExtra("FOCUS_ITEM_ID", focusItemId)
            if (host.isLunaTv()) {
                // На ТВ новое окно не должно сбрасывать выбранную плеером частоту/разрешение.
                val modeId = host.window.attributes.preferredDisplayModeId
                if (modeId > 0) putExtra(IntentUtils.EXTRA_SETTINGS_DISPLAY_MODE, modeId)
            }
        }
        startupTrace("settings.open") {
            viewModel.stopZap()
            timerController.stopControlsTimer()
            sideMenu.dismissSilently()
            ui.hideControls()
            startActivity(intent)
        }
    }

    private fun showEmbeddedSettings(
        host: AppCompatActivity,
        playerRoot: ViewGroup,
        container: FrameLayout,
        openedAt: Long,
        focusItemId: Int
    ) {
        val session = embeddedSettings ?: EmbeddedSettingsSession(
            host = host,
            parentOwner = viewLifecycleOwner,
            playerRoot = playerRoot,
            container = container,
            onClose = { closeEmbeddedSettings() },
            onReset = {
                // Reset requires fresh settings models, but must not resume the movie between screens.
                embeddedSettings?.release()
                embeddedSettings = null
                showEmbeddedSettings(host, playerRoot, container, SystemClock.elapsedRealtime(), R.id.item_reset_settings)
            },
            onLocaleChanging = { closeEmbeddedSettings(retain = false) }
        )
        embeddedSettings = session
        dimJob?.cancel()
        ui.animateDimming(0f)
        val prepared = preparedSettingsPage
        preparedSettingsPage = null
        if (focusItemId != 0) prepared?.release()
        session.show(openedAt, focusItemId, if (focusItemId == 0) prepared else null)
    }

    internal fun closeEmbeddedSettings(resume: Boolean = true, apply: Boolean = true, retain: Boolean = true) {
        cancelSettingsWarmup(discard = true)
        val session = embeddedSettings ?: return
        val wasShowing = session.isShowing
        if (retain && resume && apply && session.canRetain) {
            session.hide()
        } else {
            embeddedSettings = null
            session.release()
        }
        if (!wasShowing) return
        val wasPlaying = settingsWasPlaying
        settingsWasPlaying = false
        if (_ui == null || !apply) return
        val startedAt = SystemClock.elapsedRealtime()
        applyCurrentSettings()
        viewModel.resumePlayWhenReady = resume && wasPlaying
        if (resume && wasPlaying && viewLifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            viewModel.player?.play()
        }
        view?.requestFocus()
        resetDimTimer()
        requestPendingSkipFocus()
        android.util.Log.i("LunaSettings", "embeddedClosed: applyMs=${SystemClock.elapsedRealtime() - startedAt}")
    }

    private fun showSegmentsMenu() {
        showSideMenu(getString(R.string.pref_skip_segments), viewModel.getSegmentModeItems(requireContext())) { item ->
            item?.id?.toIntOrNull()?.let { viewModel.setQuickSegmentMode(it) }
            showMainMenu("segments")
        }
    }

    private fun showSoundMenu() {
        showSideMenu(getString(R.string.luna_menu_sound), viewModel.getSoundMenuItems(requireContext())) { item ->
            if (item == null) {
                showMainMenu("sound")
            } else {
                sideMenu.dismiss()
                viewModel.setSoundLeveling(item.id == "on")
            }
        }
    }

    private fun showAudioTrackMenu() {
        val menuItems = viewModel.getAudioTrackMenuItems(requireContext())
        if (menuItems.isEmpty()) return
        val itemId = viewModel.player?.currentMediaItem?.mediaId
        val trackCount = viewModel.audioMenuCount()

        showSideMenu(
            getString(R.string.menu_audio_title, trackCount),
            menuItems
        ) { selected ->
            if (selected == null) {
                showMainMenu("audio")
            } else {
                if (itemId != null && itemId == viewModel.player?.currentMediaItem?.mediaId &&
                    TrackMenuLogic.containsSelection(viewModel.getAudioTrackMenuItems(requireContext()), selected)) {
                    viewModel.selectAudioMenuItem(selected.id)
                }
                sideMenu.dismiss()
            }
        }
    }

    private fun showSubtitlesMenu() {
        val menuItems = viewModel.getSubtitleMenuItems(requireContext())
        if (menuItems.isEmpty()) return
        val itemId = viewModel.player?.currentMediaItem?.mediaId
        // -2: пункты "Выкл" и "Загрузить из файла"
        val trackCount = (menuItems.size - 2).coerceAtLeast(0)

        showSideMenu(
            getString(R.string.menu_subtitle_title, trackCount),
            menuItems
        ) { selected ->
            if (selected == null) {
                showMainMenu("subtitles")
            } else {
                val stillValid = itemId != null && itemId == viewModel.player?.currentMediaItem?.mediaId &&
                    TrackMenuLogic.containsSelection(viewModel.getSubtitleMenuItems(requireContext()), selected)
                sideMenu.dismiss()
                if (stillValid) {
                    if (selected.id == SUBTITLE_MENU_LOAD_FILE) openSubtitleFile()
                    else selected.id.toIntOrNull()?.let {
                        viewModel.selectTrackByIndex(C.TRACK_TYPE_TEXT, it, fromUser = true)
                    }
                }
            }
        }
    }

    // Выбор файла субтитров через системный диалог (на части ТВ его нет)
    private val pickSubtitleLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = IntentUtils.resolveFileName(requireContext(), uri)
            viewModel.addExternalSubtitle(uri, name)
        }
    }

    private fun openSubtitleFile() {
        try {
            pickSubtitleLauncher.launch(arrayOf("*/*"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.subtitle_no_file_picker, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showPlaybackSpeedMenu(initialFocusId: String? = null) {
        val menuItems = viewModel.getPlaybackSpeedMenuItems(requireContext())

        showSideMenu(
            getString(R.string.playback_speed), menuItems, initialFocusId,
            onItemLongClick = { item -> setDefaultSpeedFromMenu(item) }
        ) { selected ->
            when {
                selected == null -> showMainMenu("speed")
                selected.id == SPEED_MENU_CUSTOM -> {
                    // Своя скорость: применяем сохраненную и открываем ползунок
                    viewModel.setPlaybackSpeed(selected.data as? Float ?: viewModel.getCustomPlaybackSpeed())
                    showCustomSpeedDialog()
                }
                else -> {
                    selected.id.toFloatOrNull()?.let { viewModel.setPlaybackSpeed(it) }
                    sideMenu.dismiss()
                }
            }
        }
    }

    /** Долгое нажатие в меню скорости: пункт становится скоростью по умолчанию. */
    private fun setDefaultSpeedFromMenu(item: MenuItem) {
        val speed = if (item.id == SPEED_MENU_CUSTOM) item.data as? Float else item.id.toFloatOrNull()
        if (speed == null) return
        viewModel.setDefaultPlaybackSpeed(speed)
        Toast.makeText(
            requireContext(), getString(R.string.playback_speed_default_set, PlaybackSpeed.label(speed)), Toast.LENGTH_SHORT
        ).show()
        updateSideMenuItems(viewModel.getPlaybackSpeedMenuItems(requireContext()))
    }

    private fun showCustomSpeedDialog() {
        val steps = ((PlaybackSpeed.CUSTOM_MAX - PlaybackSpeed.CUSTOM_MIN) / PlaybackSpeed.CUSTOM_STEP).roundToInt()
        fun speedAt(progress: Int) = PlaybackSpeed.normalize(PlaybackSpeed.CUSTOM_MIN + progress * PlaybackSpeed.CUSTOM_STEP)
        val current = PlaybackSpeed.normalize(viewModel.playbackSpeed.value ?: 1.0f)
        speedDialog.show(
            context = requireContext(),
            max = steps,
            progress = ((current - PlaybackSpeed.CUSTOM_MIN) / PlaybackSpeed.CUSTOM_STEP).roundToInt(),
            title = { getString(R.string.playback_speed_custom_value, PlaybackSpeed.label(speedAt(it))) },
            onChange = { viewModel.setCustomPlaybackSpeed(speedAt(it)) },
            // После закрытия возвращаемся в меню скорости (боковое меню всё ещё открыто)
            onDismiss = {
                if (_ui != null && !inPictureInPicture) showPlaybackSpeedMenu(SPEED_MENU_CUSTOM)
            }
        )
    }

    private fun updateSideMenuItems(items: List<MenuItem>) = sideMenu.updateItems(items)

    private fun showSideMenu(
        title: String,
        items: List<MenuItem>,
        initialFocusId: String? = null,
        onItemLongClick: ((MenuItem) -> Unit)? = null,
        onItemSelected: (MenuItem?) -> Unit
    ) {
        if (_ui == null || inPictureInPicture || activity?.isFinishing == true) return
        viewModel.stopZap()
        timerController.stopControlsTimer()
        ui.hideControls()
        sideMenu.show(
            requireContext(), title, items, initialFocusId, onItemLongClick,
            canDispatchDismiss = { _ui != null && !inPictureInPicture },
            onDismiss = { timerController.resetControlsTimer() },
            onItemSelected = onItemSelected
        )
    }

    private fun applyBufferDisplayMode(mode: Int) {
        bufferDisplayMode = mode
        updateBufferDisplay(viewModel.bufferStats.value?.percent ?: 0)
    }

    private fun updateBufferDisplay(percent: Int) {
        ui.updateBufferDisplay(percent, bufferDisplayMode, viewModel.bufferStats.value)
        // Рядом с часами: и в одиночных часах, и в часах инфопанели
        timerController.bufferText =
            if (bufferDisplayMode == SettingsRepository.BUFFER_DISPLAY_CLOCK) "$percent%" else ""
    }

    private fun resetDimTimer() {
        dimJob?.cancel()
        if (inPictureInPicture || isSettingsOpen) return
        ui.animateDimming(0f) // Сразу осветляем экран при любой активности

        // Затемняем только при паузе пользователем. Во время буферизации,
        // после ошибки или в конце видео playWhenReady остается true.
        val isPausedByUser = viewModel.player?.playWhenReady == false
        if (isPausedByUser) {
            val repo = SettingsRepository.getInstance(requireContext())
            val dimLevel = repo.getPauseDimLevel()
            val delayMs = repo.getPauseDimDelaySeconds() * 1000L
            if (dimLevel > 0) {
                dimJob = viewLifecycleOwner.lifecycleScope.launch {
                    delay(delayMs)
                    ui.animateDimming(dimLevel / 100f)
                }
            }
        }
    }

    private fun observeUpdates() {
        updateViewModel.updateInfo.observe(viewLifecycleOwner) { info ->
            // Версия приложения остаётся в глобальных настройках, не в OSD.
            ui.buttonUpdate.isVisible = info != null
            if (info != null) {
                ui.buttonUpdate.text = getString(R.string.update_btn_update_fmt, info.version)
                ui.buttonUpdate.alpha = 1.0f
                ui.buttonUpdate.setOnClickListener {
                    openGlobalSettings(R.id.item_update)
                }
            } else {
                ui.buttonUpdate.setOnClickListener(null)
            }
        }

        updateViewModel.isCheckingUpdates.observe(viewLifecycleOwner) { checking ->
            if (checking) {
                ui.buttonUpdate.text = getString(R.string.update_btn_checking)
                ui.buttonUpdate.isEnabled = false
            } else {
                ui.buttonUpdate.isEnabled = true
            }
        }

        updateViewModel.toastMessage.observe(viewLifecycleOwner) { msg ->
            if (msg != null) {
                Toast.makeText(requireContext().applicationContext, msg, Toast.LENGTH_LONG).show()
                updateViewModel.clearToast()
            }
        }
    }

    /** Measure initial state delivery, not just observer registration; no timing during steady playback. */
    private fun <T> LiveData<T>.observePlayerState(name: String, observer: (T) -> Unit) {
        observe(viewLifecycleOwner) { value ->
            val timings = startupObserverTimings
            if (timings == null) {
                observer(value)
            } else {
                val started = SystemClock.elapsedRealtimeNanos()
                try {
                    observer(value)
                } finally {
                    timings[name] = (timings[name] ?: 0L) + (SystemClock.elapsedRealtimeNanos() - started)
                }
            }
        }
    }

    private fun observeViewModel() {
        viewModel.isPlaying.observePlayerState("isPlaying") { isPlaying ->
            if (isPlaying) scheduleSettingsWarmup()
            else cancelSettingsWarmup(discard = false)
            if (isPlaying) {
                // Если мы играем, значит фатальной ошибки нет.
                // Но ошибка видео может быть (тогда videoDisabledError не null).
                if (viewModel.videoDisabledError.value == null) {
                    ui.hideError()
                }
            }
            ui.playPauseButton.setImageResource(if (isPlaying) R.drawable.ic_luna_player_pause else R.drawable.ic_luna_player_play)
            ui.playPauseButton.contentDescription = getString(if (isPlaying) R.string.pip_action_pause else R.string.pip_action_play)

            // Сбрасываем таймер затемнения при снятии/постановке на паузу
            resetDimTimer()
        }
        // Фатальная ошибка (плеер стоп)
        viewModel.fatalError.observePlayerState("fatalError") { error ->
            if (error != null) {
                ui.showFatalError(error)
                showSkipSegmentButton()
            } else if (viewModel.videoDisabledError.value == null) {
                ui.hideError()
                refreshLoadingArtwork()
                showSkipSegmentButton()
            }
        }

        // Ошибка видео (звук идет)
        viewModel.videoDisabledError.observePlayerState("videoDisabledError") { error ->
            if (error != null) {
                ui.showVideoErrorState(error)
                showSkipSegmentButton()
            } else {
                // Если ошибка ушла (например, сменили видео), скрываем экран
                // Но только если нет фатальной ошибки
                if (viewModel.fatalError.value == null) {
                    ui.hideError()
                    refreshLoadingArtwork()
                    showSkipSegmentButton()
                }
            }
        }

        viewModel.activeSkipSegment.observePlayerState("activeSkipSegment") { showSkipSegmentButton() }
        viewModel.canUndoSkip.observePlayerState("canUndoSkip") { showSkipSegmentButton() }
        viewModel.segmentMarkers.observePlayerState("segmentMarkers") { markers ->
            ui.seekBar.setSegmentMarkers(markers, viewModel.player?.duration ?: 0L)
        }
        viewModel.duration.observePlayerState("duration") { duration ->
            ui.seekBar.max = duration.toInt()
            // Если длительность стала известна после разметки, обновляем её масштаб.
            ui.seekBar.setSegmentMarkers(viewModel.segmentMarkers.value.orEmpty(), duration)
            // Обновляем метки при изменении длительности
            val current = viewModel.currentPosition.value ?: 0L
            updateTimeLabelsUI(current)
            refreshPlaylistProgress()
        }
        viewModel.currentPosition.observePlayerState("currentPosition") { position ->
            if (!viewModel.isUserInteracting) {
                ui.updateSeekProgress(position.toInt())
                updateTimeLabelsUI(position)
            }
            refreshPlaylistProgress()
        }
        viewModel.videoTitle.observePlayerState("videoTitle") { refreshInfoPanelData() }
        viewModel.currentWindowIndex.observePlayerState("currentWindowIndex") {
            refreshInfoPanelData()
            refreshPlaylistProgress()
        }
        viewModel.loadingArtworkItemId.observePlayerState("loadingArtworkItemId") { refreshLoadingArtwork() }

        // Единый OSD при смене элемента (по настройке или в эфирном режиме)
        viewModel.showInfoPanelEvent.observePlayerState("showInfoPanelEvent") { event ->
            event.getContentIfNotHandled()?.let {
                if (!isSettingsOpen && !sideMenu.isShowing && !speedDialog.isShowing &&
                    !ui.isPlaylistDialogShowing && resumeDialog?.isShowing != true && groupDialog?.isShowing != true) {
                    ui.showControls(requestControlFocus = false)
                    if (viewModel.zapPreviewItem.value == null && ui.controlsView.isVisible) {
                        timerController.resetControlsTimer()
                    }
                }
            }
        }

        // Выбор канала Влево/Вправо в эфирном режиме
        var hadZapPreview = false
        viewModel.zapPreviewItem.observePlayerState("zapPreviewItem") { item ->
            if (item != null) {
                hadZapPreview = true
                val showIndex = SettingsRepository.getInstance(requireContext().applicationContext).isShowPlaylistIndexEnabled()
                timerController.stopControlsTimer()
                ui.showOsdWithData(item, viewModel.currentPlaylist.value?.size ?: 0, showIndex,
                    fitPosters = viewModel.isM3uPlaylist.value == true)
            } else if (hadZapPreview) {
                // Restore current item data and resume the shared OSD timeout.
                hadZapPreview = false
                refreshInfoPanelData()
                if (ui.controlsView.isVisible) timerController.resetControlsTimer()
            }
        }

        viewModel.hasPrevious.observePlayerState("hasPrevious") {
            ui.prevButton.alpha = if (it) 1.0f else 0.3f; ui.prevButton.isEnabled = it
        }
        viewModel.hasNext.observePlayerState("hasNext") {
            ui.nextButton.alpha = if (it) 1.0f else 0.3f; ui.nextButton.isEnabled = it
        }
        viewModel.playlistSize.observePlayerState("playlistSize") { ui.buttonPlaylist.isVisible = it > 1 }
        viewModel.currentQualityName.observePlayerState("currentQualityName") { ui.buttonQuality.text = it }
        // Выбор качества и аудио - только если есть из чего выбирать, субтитры - если они есть
        // (загрузка субтитров из файла остается в боковом меню)
        viewModel.trackCounts.observePlayerState("trackCounts") { updateControlButtonsVisibility() }

        viewModel.videoResolution.observePlayerState("videoResolution") {
            updateVideoBadge()
            updateVideoStatistics()
        }
        viewModel.videoStatistics.observePlayerState("videoStatistics") { updateVideoStatistics() }
        viewModel.tunnelingActive.observePlayerState("tunnelingActive") { updateVideoBadge() }
        viewModel.videoAspectRatio.observePlayerState("videoAspectRatio") { ui.setAspectRatio(it) }
        viewModel.audioOutputInfo.observePlayerState("audioOutputInfo") { updateVideoStatistics() }
        viewModel.currentAudioTrack.observePlayerState("currentAudioTrack") { trackOption ->
            updateAudioBadge()
        }
        viewModel.currentSubtitleTrack.observePlayerState("currentSubtitleTrack") { trackOption ->
            val name = TrackLogic.subtitleBadge(trackOption)
            ui.badgeSubtitle.isVisible = name.isNotEmpty()
            ui.badgeSubtitle.text = name
        }
        viewModel.playbackSpeed.observePlayerState("playbackSpeed") { speed ->
            ui.buttonSpeed.text = PlaybackSpeed.label(speed)
            val pos = viewModel.currentPosition.value ?: 0L
            updateTimeLabelsUI(pos)
        }

        viewModel.resizeMode.observePlayerState("resizeMode") { mode ->
            val zoom = viewModel.zoomScale.value ?: 115
            ui.setResizeMode(mode, zoom)
        }

        viewModel.zoomScale.observePlayerState("zoomScale") { zoom ->
            // Обновляем UI, если мы в режиме SCALE
            if (viewModel.resizeMode.value == ResizeMode.SCALE) {
                ui.setResizeMode(ResizeMode.SCALE, zoom)
            }
        }

        viewModel.isBuffering.observePlayerState("isBuffering") { refreshLoadingArtwork() }

        // Один снимок статистики содержит и процент, и остальные данные буфера.
        viewModel.bufferStats.observePlayerState("bufferStats") { stats ->
            if (viewModel.isBuffering.value == true) refreshLoadingArtwork()
            updateBufferDisplay(stats.percent)
        }

        viewModel.bufferedPosition.observePlayerState("bufferedPosition") { bufferedPos ->
            ui.updateBufferedProgress(bufferedPos.toInt())
        }

        // Видео всегда выводится напрямую в SurfaceView, без промежуточного GL.
        viewModel.cues.observePlayerState("cues") { cues ->
            ui.subtitleView.setCues(cues)
        }

        viewModel.toastMessage.observePlayerState("toastMessage") { msg ->
            if (msg != null) {
                Toast.makeText(requireContext().applicationContext, msg, Toast.LENGTH_LONG).show()
                viewModel.clearToast()
            }
        }

        // === ИНТЕГРАЦИЯ AFR ===
        viewModel.afrTriggerEvent.observePlayerState("afrTriggerEvent") { format ->
            val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)

            if (settingsRepo.isFrameRateMatchingEnabled()) {

                // 1. Проверка на короткие видео (Skip Shorts)
                val durationMs = viewModel.player?.duration ?: C.TIME_UNSET
                if (settingsRepo.isAfrSkipShortsEnabled() && durationMs in 1..60000) {
                    return@observePlayerState
                }

                val afrHelper = AutoFrameRateHelper.instance(requireContext())

                // Применяем настройки пользователя
                afrHelper.setResolutionSwitchEnabled(settingsRepo.isAfrResolutionSwitchEnabled())
                afrHelper.setFpsCorrectionEnabled(settingsRepo.isAfrFpsCorrectionEnabled())
                afrHelper.setDoubleRefreshRateEnabled(settingsRepo.isAfrDoubleRefreshRateEnabled())
                afrHelper.setSkip24RateEnabled(settingsRepo.isAfrSkip24RateEnabled())

                // 2. Настраиваем слушатель для паузы
                afrHelper.setListener(object : DisplaySyncHelper.AutoFrameRateListener {
                    override fun onModeStart(newMode: DisplayHolder.Mode?) {
                        val pauseMs = settingsRepo.getAfrPauseMs()
                        android.util.Log.i("LunaPlayback", "afr.modeStart mode=${newMode?.modeId} pauseMs=$pauseMs " +
                            "playWhenReady=${viewModel.player?.playWhenReady}")
                        if (pauseMs > 0) {
                            viewModel.player?.playWhenReady = false
                            Handler(Looper.getMainLooper()).postDelayed({
                                android.util.Log.i("LunaPlayback", "afr.resume afterMs=$pauseMs")
                                viewModel.player?.playWhenReady = true
                            }, pauseMs.toLong())
                        }
                    }
                    override fun onModeError(newMode: DisplayHolder.Mode?) {
                        android.util.Log.i("LunaPlayback", "afr.modeError mode=${newMode?.modeId}")
                    }
                    override fun onModeCancel() {
                        android.util.Log.i("LunaPlayback", "afr.modeCancel")
                    }
                })

                // Обертка для совместимости с AFR
                val afrFormat = object : AfrFormatItem {
                    override fun getWidth() = format.width
                    override fun getHeight() = format.height
                    override fun getFrameRate() = format.frameRate
                }

                // 3. Применяем системный AFR
                android.util.Log.i("LunaPlayback", "afr.request fps=${format.frameRate} size=${format.width}x${format.height}")
                afrHelper.apply(requireActivity(), afrFormat)

                // 4. Отправляем команду демону tvQuickActions
                TvQuickActions.sendStartAFR(requireContext(), format.frameRate, format.height)
            }
        }

        viewModel.isLive.observePlayerState("isLive") {
            val pos = viewModel.currentPosition.value ?: 0L
            updateTimeLabelsUI(pos)
        }

        viewModel.playlistUiState.observePlayerState("playlistUiState") { state ->
            if (ui.isPlaylistDialogShowing) {
                updatePlaylistHeader(state)
                ui.updatePlaylistItems(state.items, viewModel.player?.currentMediaItem?.mediaId)
                refreshPlaylistProgress()
            }
        }

        viewModel.showResumeDialogEvent.observePlayerState("showResumeDialogEvent") { data ->
            if (data != null && !inPictureInPicture && !isSettingsOpen) {
                showResumeDialog(data.first, data.second)
            } else if (data == null) {
                resumeDialog?.dismiss()
                resumeDialog = null
            }
        }
    }

    private fun refreshLoadingArtwork() = startupTrace("osd.loadingArtwork") {
        val player = viewModel.player
        val buffering = player?.playbackState == Player.STATE_BUFFERING &&
            viewModel.fatalError.value == null && viewModel.videoDisabledError.value == null
        val item = viewModel.getPlayingItem()
        val artwork = item?.takeIf { it.uuid == viewModel.loadingArtworkItemId.value }?.let {
            PlayerArtwork.from(it)
        }
        val stats = viewModel.bufferStats.value
        val ahead = if (player != null) (player.bufferedPosition - player.currentPosition).coerceAtLeast(0L) else 0L
        val percent = stats?.percentForItem(player?.currentMediaItem?.mediaId, ahead)
        val speed = stats?.takeIf { it.mediaId == player?.currentMediaItem?.mediaId }?.downloadBytesPerSecond
        val wasInitial = ui.isInitialLoading
        ui.updateBufferingState(buffering, percent, artwork, speed)
        if (!wasInitial && ui.isInitialLoading) timerController.stopControlsTimer()
    }

    private fun refreshInfoPanelData() = startupTrace("osd.info") {
        val item = viewModel.getPlayingItem()
        ui.bindInfoArtwork(item, viewModel.videoTitle.value)
        viewModel.player?.let { p ->
            val posterUri = if (item != null) PlayerArtwork.from(item).poster else p.mediaMetadata.artworkUri
            val index = p.currentMediaItemIndex
            val size = p.mediaItemCount

            // Получаем настройку
            val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)
            val showIndex = settingsRepo.isShowPlaylistIndexEnabled()

            // Передаем в UI
            ui.loadPoster(posterUri, index, size, showIndex, fitPosters = viewModel.isM3uPlaylist.value == true)
        }
    }

    private fun updateTimeLabelsUI(currentPos: Long) {
        val player = viewModel.player ?: return
        val duration = viewModel.duration.value ?: 0L
        val speed = viewModel.playbackSpeed.value ?: 1.0f
        val isLive = viewModel.isLive.value ?: false
        val liveOffset = player.currentLiveOffset

        ui.updateTimeLabels(currentPos, duration, speed, isLive, liveOffset)
    }

    private fun showResumeDialog(position: Long, duration: Long) {
        if (_ui == null || inPictureInPicture || activity?.isFinishing == true) return
        resumeDialog?.setOnCancelListener(null)
        resumeDialog?.dismiss()
        val timeStr = ui.formatTime(position)
        val totalStr = ui.formatTime(duration)

        timerController.stopControlsTimer()

        val dialog = Dialog(requireContext(), R.style.Theme_App_Dialog)
        resumeDialog = dialog
        dialog.setContentView(R.layout.dialog_resume)
        dialog.setCanceledOnTouchOutside(false)

        val messageView = dialog.findViewById<TextView>(R.id.resume_message)
        val btnResume = dialog.findViewById<Button>(R.id.btn_resume)
        val btnStartOver = dialog.findViewById<Button>(R.id.btn_start_over)

        messageView.text = getString(R.string.resume_dialog_msg, timeStr, totalStr)
        val resumeProgress = dialog.findViewById<ProgressBar>(R.id.resume_progress)
        val fill = HomeLogic.watchProgress(position, duration)
        resumeProgress.progress = fill ?: 0
        resumeProgress.isVisible = fill != null

        btnResume.setOnClickListener {
            viewModel.resumePlayback(position)
            dialog.dismiss()
            timerController.resetControlsTimer()
        }

        btnStartOver.setOnClickListener {
            viewModel.cancelResume()
            dialog.dismiss()
            timerController.resetControlsTimer()
        }

        dialog.setOnCancelListener {
            viewModel.cancelResume()
            timerController.resetControlsTimer()
        }

        dialog.show()
        val metrics = resources.displayMetrics
        val width = (400 * metrics.density).toInt().coerceAtMost((metrics.widthPixels * 0.94f).toInt())
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)

        // Фокус для Android TV
        btnResume.requestFocus()
    }

    private fun setInfoBadge(view: TextView, label: String) {
        view.isVisible = label.isNotBlank()
        if (!android.text.TextUtils.equals(view.text, label)) view.text = label
    }

    private fun updateVideoBadge() {
        val parts = viewModel.videoBadgeParts
        val resolution = parts?.resolution.orEmpty()
        val tunnel = viewModel.tunnelingActive.value == true
        setInfoBadge(ui.badgeResolution, if (tunnel && resolution.isNotBlank()) "$resolution ↳" else resolution)
        setInfoBadge(ui.badgeCodec, parts?.codec.orEmpty())
        setInfoBadge(ui.badgeHdr, parts?.hdr.orEmpty())
    }

    private fun updateAudioBadge() {
        setInfoBadge(ui.badgeAudio, TrackLogic.sourceAudioBadge(viewModel.currentAudioTrack.value))
    }

    private fun updateVideoStatistics() {
        val stats = viewModel.videoStatistics.value
        if (stats == null) {
            ui.updateVideoStatistics(null)
            return
        }
        fun decimal(value: Number?): String = value?.let {
            String.format(java.util.Locale.getDefault(), "%.2f", it.toDouble())
        } ?: "—"
        val sourceFps = viewModel.videoBadgeParts?.sourceFps ?: stats.sourceFps
        val sourceLabel = sourceFps?.let {
            com.lunaplayer.utils.MediaFormatHelper.formatFrameRate(it)
        } ?: "—"
        fun dimensions(width: Int, height: Int): String =
            if (width > 0 && height > 0) "$width × $height" else "—"
        val mode = view?.display?.mode
        val displaySize = mode?.let { dimensions(it.physicalWidth, it.physicalHeight) } ?: "—"
        val displayHz = mode?.refreshRate?.takeIf { it.isFinite() && it > 0f }
        val tunneling = when (stats.tunneling) {
            true -> getString(R.string.video_statistics_on)
            false -> getString(R.string.video_statistics_off)
            null -> "—"
        }
        ui.updateVideoStatistics(getString(R.string.video_statistics_format,
            stats.decoder ?: "—", sourceLabel, decimal(stats.renderedFps),
            stats.droppedFrames, decimal(stats.elapsedMs / 1000.0),
            decimal(stats.bitrate?.div(1_000_000.0)), decimal(displayHz),
            viewModel.audioOutputInfo.value?.takeIf { it.isNotBlank() } ?: "—",
            dimensions(stats.width, stats.height), stats.codec ?: "—",
            stats.colorFormat ?: "—", displaySize, tunneling))
    }

    private fun showPlaylist() {
        if (ui.isInitialLoading) return
        viewModel.stopZap()
        val initialState = viewModel.playlistUiState.value
        if (initialState == null || (viewModel.currentPlaylist.value ?: emptyList()).isEmpty()) {
            Toast.makeText(requireContext().applicationContext, getString(R.string.msg_playlist_empty), Toast.LENGTH_SHORT).show()
            return
        }

        timerController.stopControlsTimer()
        ui.hideControls()

        val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)
        val showIndex = settingsRepo.isShowPlaylistIndexEnabled()
        val isM3u = viewModel.isM3uPlaylist.value == true
        var isSelectionMade = false

        ui.showPlaylistDialog(
            items = initialState.items,
            playingUuid = viewModel.player?.currentMediaItem?.mediaId,
            showIndexBadge = showIndex,
            shouldLoop = isM3u || viewModel.isLive.value == true,
            fitPosters = isM3u,
            isSingleVideo = (viewModel.player?.mediaItemCount ?: 0) <= 1,
            onItemSelected = { uuid ->
                // UUID берём из реально показанной строки, а не из нового списка группы.
                val item = viewModel.currentPlaylist.value?.firstOrNull { it.uuid == uuid }
                if (item != null) {
                    isSelectionMade = true
                    viewModel.playPlaylistItem(item.absoluteIndex)
                }
            },
            onDismiss = {
                // Группу сменили, но ничего не выбрали - возвращаем группу текущего элемента
                if (!isSelectionMade) viewModel.revertToPlayingGroup()
                if (!inPictureInPicture && _ui != null) timerController.resetControlsTimer()
            }
        )

        refreshPlaylistProgress()
        val hasGroups = initialState.availableGroups.isNotEmpty()
        updatePlaylistHeader(initialState)
        // Выбор группы: клик по заголовку или Влево/Вправо в списке
        ui.setPlaylistHeaderClickListener(if (hasGroups) ({ showGroupSelectionDialog() }) else null)
        ui.setPlaylistKeyListener { keyCode, event ->
            if (hasGroups && event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { viewModel.cycleGroup(-1); return@setPlaylistKeyListener true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { viewModel.cycleGroup(1); return@setPlaylistKeyListener true }
                }
            }
            false
        }
    }

    private fun refreshPlaylistProgress() {
        if (ui.isPlaylistDialogShowing) ui.updatePlaylistProgress(viewModel.playlistProgressPercent())
    }

    private fun updatePlaylistHeader(state: PlaylistUiState) {
        if (state.availableGroups.isEmpty()) {
            ui.updatePlaylistHeader("${getString(R.string.playlist)} · ${state.items.size}")
        } else {
            val groupName = state.groupName ?: getString(R.string.group_all)
            ui.updatePlaylistHeader("$groupName [${state.items.size}]")
        }
    }

    private fun showGroupSelectionDialog() {
        val state = viewModel.playlistUiState.value ?: return
        if (state.availableGroups.isEmpty()) return

        val groups = listOf<String?>(null) + state.availableGroups // null = Все
        val currentIndex = groups.indexOf(state.groupName).coerceAtLeast(0)
        val displayGroups = groups.map { it ?: getString(R.string.group_all) }

        groupDialog?.dismiss()
        groupDialog = ChoiceDialog.show(requireContext(), getString(R.string.select_group), displayGroups, currentIndex) { selectedIdx ->
            if (_ui != null && !inPictureInPicture) viewModel.selectGroup(groups[selectedIdx])
        }
    }

    private fun showQualityMenu() {
        val options = viewModel.videoQualityOptions.value.orEmpty()
        if (options.isEmpty()) return
        val itemId = viewModel.player?.currentMediaItem?.mediaId
        val current = viewModel.currentQualityName.value
        val items = options.mapIndexed { index, option ->
            val details = listOfNotNull(
                if (option.width > 0 && option.height > 0) "${option.width} × ${option.height}" else null,
                option.bitrate.takeIf { it > 0 }?.let {
                    getString(R.string.track_video_bitrate, it / 1_000_000.0)
                }
            ).joinToString(" · ").ifBlank { null }
            MenuItem(index.toString(), if (option.isAuto) getString(R.string.track_quality_auto) else option.name,
                description = details, isSelected = option.name == current)
        }
        showSideMenu(getString(R.string.button_label_quality), items) { selected ->
            if (selected != null) {
                val index = selected.id.toIntOrNull()
                // Список мог измениться при автоматическом переходе на другую серию.
                if (itemId == viewModel.player?.currentMediaItem?.mediaId &&
                    viewModel.videoQualityOptions.value == options) {
                    index?.let { options.getOrNull(it) }?.let(viewModel::setVideoQuality)
                }
                sideMenu.dismiss()
            }
        }
    }

    /** Видимость кнопок нижней панели: доступность функции и выбор пользователя в настройках. */
    private fun updateControlButtonsVisibility() {
        fun shown(key: String) = key !in hiddenControlButtons
        // До подсчета дорожек кнопки выбора остаются видимыми, как в разметке
        val counts = viewModel.trackCounts.value
        ui.buttonSpeed.isVisible = shown(SettingsRepository.BUTTON_SPEED)
        ui.buttonPip.isVisible = shown(SettingsRepository.BUTTON_PIP) &&
            (activity as? PlayerActivity)?.supportsPictureInPicture == true
        ui.buttonQuality.isVisible = shown(SettingsRepository.BUTTON_QUALITY) && (counts == null || counts.video > 1)
        ui.buttonAudio.isVisible = shown(SettingsRepository.BUTTON_AUDIO) && (counts == null || counts.audio > 1)
        ui.buttonSubs.isVisible = shown(SettingsRepository.BUTTON_SUBTITLES) && (counts == null || counts.subtitles > 0)
    }

    private fun shouldAskExitConfirmation(): Boolean {
        val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)
        if (!settingsRepo.isConfirmExitEnabled()) return false
        return SystemClock.elapsedRealtime() - lastExitBackPressMs > EXIT_CONFIRM_WINDOW_MS
    }

    private fun setupBackPressedHandler() {
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val settings = embeddedSettings
                if (settings?.isShowing == true) {
                    if (!settings.handleBack()) closeEmbeddedSettings()
                    return
                }
                if (ui.controlsView.isVisible) {
                    viewModel.stopZap()
                    timerController.stopControlsTimer()
                    ui.hideControls()
                } else if (shouldAskExitConfirmation()) {
                    // Первое нажатие только предупреждает, выход - повторным нажатием
                    lastExitBackPressMs = SystemClock.elapsedRealtime()
                    Toast.makeText(requireContext().applicationContext, R.string.press_back_exit, Toast.LENGTH_SHORT).show()
                } else {
                    isEnabled = false
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (!isSettingsOpen) applyCurrentSettings()
        if (viewModel.player?.isPlaying == true) scheduleSettingsWarmup()
    }

    private fun applyCurrentSettings() {
        val startedAt = SystemClock.elapsedRealtime()
        // Обновляем настройку свайпа при возврате на экран
        val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)
        swipeAction = settingsRepo.getHorizontalSwipeAction()
        verticalGesturesEnabled = settingsRepo.isVolumeBrightnessGesturesEnabled()
        hiddenControlButtons = settingsRepo.getHiddenControlButtons()
        ui.buttonBack.isVisible = settingsRepo.isBackButtonEnabled()
        updateControlButtonsVisibility()

        timerController.controlsTimeoutMs = settingsRepo.getOsdTimeoutSeconds() * 1000L
        if (ui.controlsView.isVisible && viewModel.zapPreviewItem.value == null) timerController.resetControlsTimer()

        // Обновляем видимость часов и стиль субтитров (на случай, если изменили в настройках)
        ui.updateClockTransparency(settingsRepo.getClockTransparency())
        ui.applySubtitleStyle(settingsRepo.getSubtitleStyle())
        applyBufferDisplayMode(settingsRepo.getBufferDisplayMode())

        // Проверяем, нужно ли перезапустить плеер из-за смены настроек
        val uiReadyAt = SystemClock.elapsedRealtime()
        viewModel.checkSettingsAndRestart()
        android.util.Log.i("LunaStartup", "fragmentResume: uiMs=${uiReadyAt - startedAt} settingsMs=${SystemClock.elapsedRealtime() - uiReadyAt}")
    }

    override fun onStart() {
        startupTrace("fragment.start") {
            startupTrace("fragment.start.super") { super.onStart() }
            // Возобновляем, только если видео играло при уходе с экрана (или это новый плейлист).
            // Пауза снимается в onStop, а не в onPause, чтобы видео продолжало играть в PiP.
            // Плеер остановлен в onStop ради HDMI-выхода: готовим заново с той же позиции
            if (viewModel.stoppedInBackground) {
                viewModel.stoppedInBackground = false
                startupTrace("fragment.start.prepare") { viewModel.player?.prepare() }
            }
            if (viewModel.resumePlayWhenReady && !isSettingsOpen) {
                viewModel.player?.let { player ->
                    if (!player.playWhenReady) startupTrace("fragment.start.play") { player.play() }
                }
            }
        }
    }

    override fun onPause() {
        cancelSettingsWarmup(discard = true)
        super.onPause()
        startupTrace("fragment.pauseSave") { viewModel.saveCurrentSettings() }
    }

    override fun onStop() = startupTrace("fragment.stop") {
        // Retain a visible dashboard for child activities; drop unused pages when the player leaves foreground.
        if (!isSettingsOpen) {
            embeddedSettings?.release()
            embeddedSettings = null
        }
        viewModel.player?.let { player ->
            viewModel.resumePlayWhenReady = player.playWhenReady
            player.pause()
            // Битстрим на HDMI в системе один: плеер в фоне держит его, и следующий
            // запуск (например, из Lampa) получает ошибку AudioTrack. Освобождаем, позиция сохраняется.
            // При декодированном PCM поведение прежнее: только пауза.
            if (viewModel.isDirectAudioOutput) {
                player.stop()
                viewModel.stoppedInBackground = true
            }
        }
        startupTrace("fragment.stopSave") { viewModel.saveCurrentSettings() }
        super.onStop()
    }

    fun setPictureInPictureMode(enabled: Boolean) {
        inPictureInPicture = enabled
        if (_ui == null) return
        if (enabled) {
            cancelSettingsWarmup(discard = true)
            dimJob?.cancel()
            timerController.stopControlsTimer()
            closeAuxiliaryDialogs()
        }
        ui.setPictureInPictureMode(enabled)
        refreshLoadingArtwork()
        showSkipSegmentButton()
        if (!enabled) {
            resetDimTimer()
            timerController.resetControlsTimer()
            viewModel.showResumeDialogEvent.value?.let { showResumeDialog(it.first, it.second) }
        }
    }

    /** При уходе с экрана закрываем окна без перехода обратно в меню или изменения позиции. */
    private fun closeAuxiliaryDialogs() {
        sideMenu.dismissSilently()
        resumeDialog?.setOnCancelListener(null)
        groupDialog?.dismiss()
        groupDialog = null
        resumeDialog?.dismiss()
        resumeDialog = null
        speedDialog.dismissSilently()
    }

    override fun onDestroyView() = startupTrace("fragment.destroyView") {
        startupObserverTimings = null
        closeEmbeddedSettings(resume = false, apply = false)
        closeAuxiliaryDialogs()
        dimJob?.cancel()
        dimJob = null
        view?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(skipWindowFocusListener)
        skipFocusPending = false
        skipPreviousFocusId = View.NO_ID
        // Сначала отвязываем поверхность от плеера
        viewModel.player?.setVideoSurface(null)
        attachedSurfacePlayer = null

        // Останавливаем таймеры
        timerController.cleanup()
        inputHandler.cleanup()
        doubleTapResetHandler.removeCallbacksAndMessages(null)

        // Восстанавливаем оригинальный режим ТВ при выходе
        activity?.let {
            val afrHelper = AutoFrameRateHelper.instance(requireContext())
            afrHelper.restoreOriginalState(it)
            afrHelper.setListener(null)
            // Останавливаем tvQuickActions
            TvQuickActions.sendStopAFR(it)
        }

        ui.releaseArtwork()
        _ui = null
        super.onDestroyView()
    }

    companion object {
        private const val EXIT_CONFIRM_WINDOW_MS = 2000L

        fun newInstance() = PlayerFragment()
    }
}
