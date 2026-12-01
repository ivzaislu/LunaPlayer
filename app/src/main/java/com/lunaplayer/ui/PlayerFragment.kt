package com.lunaplayer.ui

import android.annotation.SuppressLint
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
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.TrackLogic
import com.lunaplayer.logic.HomeLogic
import com.lunaplayer.model.AspectRatioMode
import com.lunaplayer.model.MenuItem
import com.lunaplayer.model.PlaybackSpeed
import com.lunaplayer.model.ResizeMode
import com.lunaplayer.ui.adapter.SideMenuAdapter
import com.lunaplayer.ui.controller.PlayerInputHandler
import com.lunaplayer.ui.controller.PlayerTimerController
import com.lunaplayer.ui.controller.PlayerTouchHandler
import com.lunaplayer.ui.controller.PlayerUiController
import com.lunaplayer.utils.IntentUtils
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

    // Время первого нажатия "Назад" для подтверждения выхода
    private var lastExitBackPressMs = 0L
    private var zoomDialog: Dialog? = null
    private var resumeDialog: Dialog? = null
    private var groupDialog: Dialog? = null
    private var sideMenuGeneration = 0L
    private var inPictureInPicture = false
    private var skipPreviousFocusId = View.NO_ID
    private var skipFocusPending = false
    private val skipWindowFocusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
        if (hasFocus) requestPendingSkipFocus()
    }
    private val viewModel: PlayerViewModel by activityViewModels()
    private val updateViewModel: UpdateViewModel by viewModels()

    private var sideMenuDialog: Dialog? = null
    private var sideMenuAdapter: SideMenuAdapter? = null
    // Пункты, показанные в боковом меню сейчас (клики по пунктам другого меню игнорируются)
    private var sideMenuItems: List<MenuItem> = emptyList()

    // Контроллеры
    private var _ui: PlayerUiController? = null
    private val ui get() = _ui!!
    private lateinit var inputHandler: PlayerInputHandler
    private lateinit var timerController: PlayerTimerController

    // Жесты
    private lateinit var gestureDetector: GestureDetector
    private lateinit var touchHandler: PlayerTouchHandler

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
    private lateinit var scaleDetector: ScaleGestureDetector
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
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.player_fragment, container, false)

        _ui = PlayerUiController(view)

        timerController = PlayerTimerController(
            scope = viewLifecycleOwner.lifecycleScope,
            onHideControls = { ui.hideControls() },
            clockViews = listOf(ui.standaloneClock, ui.textClock)
        )

        // Используем Application Context для репозитория, чтобы избежать утечек
        val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)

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

        touchHandler = PlayerTouchHandler(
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
        )

        gestureDetector = GestureDetector(requireContext(), touchHandler)

        // Двумя пальцами: развести/свести - масштаб (режим "Масштаб" 100-200%), двигать - сдвиг картинки
        scaleDetector = ScaleGestureDetector(requireContext(), object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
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
        }

        // Вешаем слушатель на корневой контейнер
        view.findViewById<View>(R.id.root_container).setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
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

        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Сохраняем оригинальный режим ТВ при старте
        val afrHelper = AutoFrameRateHelper.instance(requireContext())
        afrHelper.saveOriginalState(requireActivity())

        view.requestFocus()
        view.viewTreeObserver.addOnWindowFocusChangeListener(skipWindowFocusListener)
        setupControls()
        observeViewModel()
        setupBackPressedHandler()
        timerController.startClock()

        viewModel.player?.let(::attachSurfaceToPlayer)

        // Подписываемся на событие пересоздания плеера
        viewModel.playerRecreatedEvent.observe(viewLifecycleOwner) { newPlayer ->
            // Плеер обновился. Нужно привязать Surface.
            attachSurfaceToPlayer(newPlayer)
        }
    }

    private fun attachSurfaceToPlayer(player: Player) {
        player.setVideoSurfaceView(ui.standardSurfaceView)
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (_ui == null || !::inputHandler.isInitialized) return false

        // Осветляем экран, если пользователь нажал любую кнопку на пульте
        if (event.action == KeyEvent.ACTION_DOWN) {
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

        val step = 15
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
            ui.seekBar.progress = swipeSeekCurrentPosition.toInt()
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
        val visible = (viewModel.activeSkipSegment.value != null || undo) && !inPictureInPicture && !ui.errorScreen.isVisible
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
        if (!skipFocusPending || !button.isShown || inPictureInPicture || controller.errorScreen.isVisible) return
        if (button.isInTouchMode) {
            skipFocusPending = false
            return
        }
        // Если сегмент появился в диалоге, ждём возврата фокуса окна.
        if (!button.hasWindowFocus() || sideMenuDialog?.isShowing == true ||
            zoomDialog?.isShowing == true || controller.isPlaylistDialogShowing) return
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
        ui.errorDetails.setOnLongClickListener {
            val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.error), ui.errorDetails.text))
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
            if (sideMenuDialog?.isShowing == true) return@setOnClickListener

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
                SettingsRepository.UP_ACTION_INFO -> {
                    if (ui.topInfoPanel.isVisible) {
                        // Если панель уже есть, то показываем боковое меню
                        ui.hideControls()
                        showMainMenu()
                    } else {
                        ui.showInfoPanelOnly()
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
            // Останавливаем таймер скрытия интерфейса
            timerController.stopControlsTimer()
            // Скрываем контролы плеера, чтобы при возврате был чистый экран
            ui.hideControls()
            // Запускаем глобальные настройки
            val intent = Intent(requireContext(), GlobalSettingsActivity::class.java)
            startActivity(intent)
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
        val menuItems = viewModel.getMainMenuItems(requireContext())

        showSideMenu(getString(R.string.menu_main_title), menuItems, focusId) { selected ->
            if (selected == null) return@showSideMenu

            when (selected.id) {
                "audio" -> showAudioTrackMenu()
                "subtitles" -> showSubtitlesMenu()
                "segments" -> showSegmentsMenu()
                "sound" -> showSoundMenu()
                "speed" -> showPlaybackSpeedMenu()
                "global_settings" -> {
                    sideMenuDialog?.dismiss()
                    startActivity(Intent(requireContext(), GlobalSettingsActivity::class.java))
                }
            }
        }
    }

    private fun showSegmentsMenu(focusId: String? = null) {
        showSideMenu(getString(R.string.luna_menu_segments), viewModel.getSegmentMenuItems(requireContext()), focusId) { item ->
            when (item?.id) {
                null -> showMainMenu("segments")
                "intro" -> showSegmentModeMenu(false)
                "credits" -> showSegmentModeMenu(true)
            }
        }
    }

    private fun showSegmentModeMenu(credits: Boolean) {
        val title = if (credits) R.string.pref_skip_credits_mode else R.string.pref_skip_intro_mode
        showSideMenu(getString(title), viewModel.getSegmentModeItems(requireContext(), credits)) { item ->
            item?.id?.toIntOrNull()?.let { viewModel.setQuickSegmentMode(credits, it) }
            showSegmentsMenu(if (credits) "credits" else "intro")
        }
    }

    private fun showSoundMenu() {
        showSideMenu(getString(R.string.luna_menu_sound), viewModel.getSoundMenuItems(requireContext())) { item ->
            if (item == null) {
                showMainMenu("sound")
            } else {
                sideMenuDialog?.dismiss()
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
                    viewModel.getAudioTrackMenuItems(requireContext()).any {
                        it.copy(isSelected = false) == selected.copy(isSelected = false)
                    }) {
                    viewModel.selectAudioMenuItem(selected.id)
                }
                sideMenuDialog?.dismiss()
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
                    viewModel.getSubtitleMenuItems(requireContext()).any {
                        it.copy(isSelected = false) == selected.copy(isSelected = false)
                    }
                sideMenuDialog?.dismiss()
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
                    sideMenuDialog?.dismiss()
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
        showLevelDialog(
            max = steps,
            progress = ((current - PlaybackSpeed.CUSTOM_MIN) / PlaybackSpeed.CUSTOM_STEP).roundToInt(),
            title = { getString(R.string.playback_speed_custom_value, PlaybackSpeed.label(speedAt(it))) },
            onChange = { viewModel.setCustomPlaybackSpeed(speedAt(it)) },
            // После закрытия возвращаемся в меню скорости (sideMenuDialog все еще открыт)
            onDismiss = { showPlaybackSpeedMenu(SPEED_MENU_CUSTOM) }
        )
    }

    private fun showAspectRatioMenu() {
        val menuItems = viewModel.getAspectRatioMenuItems(requireContext())

        showSideMenu(getString(R.string.aspect_ratio), menuItems) { selected ->
            if (selected == null) {
                showMainMenu("aspect")
            } else {
                AspectRatioMode.entries.firstOrNull { it.name == selected.id }?.let {
                    viewModel.setAspectRatioMode(it)
                }
                sideMenuDialog?.dismiss()
            }
        }
    }

    private fun showResizeMenu() {
        val menuItems = viewModel.getResizeModeMenuItems(requireContext())
        var changed = false

        showSideMenu(getString(R.string.playback_zoom), menuItems) { selected ->
            if (selected == null) {
                if (changed) sideMenuDialog?.dismiss() else showMainMenu("resize")
            } else {
                val mode = ResizeMode.entries.firstOrNull { it.name == selected.id }
                if (mode != null) {
                    changed = true
                    if (mode == ResizeMode.SCALE && mode == viewModel.resizeMode.value) {
                        // Если SCALE уже выбран, или мы его только что выбрали, открываем диалог
                        showZoomLevelDialog()
                    } else {
                        // При повторном выборе закрываем диалог
                        if (mode == viewModel.resizeMode.value) sideMenuDialog?.dismiss()
                        else viewModel.setResizeMode(mode)
                    }
                }
                // Принудительно обновляем список в адаптере, чтобы выделить новый пункт.
                updateSideMenuItems(viewModel.getResizeModeMenuItems(requireContext()))
            }
        }
    }

    private fun showZoomLevelDialog() {
        val currentZoom = viewModel.zoomScale.value ?: 115
        showLevelDialog(
            max = 100, // 100% до 200% (100 шагов)
            progress = currentZoom - 100,
            title = { getString(R.string.playback_zoom_percent, it + 100) },
            onChange = { viewModel.setZoomScale(it + 100) },
            // После закрытия диалога возвращаемся в меню масштабирования
            // (sideMenuDialog все еще открыт)
            onDismiss = { showResizeMenu() }
        )
    }

    /**
     * Диалог с ползунком (зум, своя скорость): шаг 1 с пульта, OK закрывает.
     * @param title заголовок для положения ползунка
     * @param onChange новое положение, выбранное пользователем
     */
    private fun showLevelDialog(
        max: Int,
        progress: Int,
        title: (Int) -> String,
        onChange: (Int) -> Unit,
        onDismiss: () -> Unit
    ) {
        zoomDialog?.setOnDismissListener(null)
        zoomDialog?.dismiss()
        zoomDialog = Dialog(requireContext(), R.style.Theme_App_Dialog)
        zoomDialog?.setContentView(R.layout.dialog_zoom_level)

        val titleView = zoomDialog?.findViewById<TextView>(R.id.dialog_title)
        val seekBar = zoomDialog?.findViewById<android.widget.SeekBar>(R.id.seek_zoom)
        var isDpadChange = false

        seekBar?.max = max
        seekBar?.progress = progress.coerceIn(0, max)
        titleView?.text = title(seekBar?.progress ?: progress)

        seekBar?.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                // Обновляем заголовок при изменении
                titleView?.text = title(progress)
                if (fromUser || isDpadChange) onChange(progress)
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        // Перехват DPAD для шага 1 и закрытия по OK
        seekBar?.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val delta = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                        isDpadChange = true
                        seekBar.progress = (seekBar.progress + delta).coerceIn(0, seekBar.max)
                        isDpadChange = false
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        // Нажатие OK/Center на SeekBar закрывает диалог
                        zoomDialog?.dismiss()
                        return@setOnKeyListener true
                    }
                }
            }
            false // Передаем дальше
        }

        val dialog = zoomDialog ?: return
        dialog.setOnDismissListener {
            if (zoomDialog === dialog) {
                zoomDialog = null
                if (_ui != null && !inPictureInPicture) onDismiss()
            }
        }
        dialog.show()
        seekBar?.requestFocus()
    }

    /** Обновляет пункты открытого бокового меню (например, отметку выбранного), не теряя обработку кликов. */
    private fun updateSideMenuItems(items: List<MenuItem>) {
        sideMenuItems = items
        sideMenuAdapter?.submitList(items)
    }

    /**
     * @param initialFocusId ID элемента для начального фокуса.
     * Если null, фокус ставится на элемент с isSelected=true, либо на первый.
     * @param onItemSelected Колбек выбора.
     * Если передан MenuItem - пользователь выбрал пункт.
     * Если передан null - пользователь закрыл меню (назад/тап мимо).
     */
    private fun showSideMenu(
        title: String,
        items: List<MenuItem>,
        initialFocusId: String? = null,
        onItemLongClick: ((MenuItem) -> Unit)? = null,
        onItemSelected: (MenuItem?) -> Unit
    ) {
        if (_ui == null || inPictureInPicture || activity?.isFinishing == true) return
        val generation = ++sideMenuGeneration
        viewModel.stopZap()
        timerController.stopControlsTimer()
        ui.hideControls()

        if (sideMenuDialog == null) {
            // Используем кастомный стиль для бокового меню
            sideMenuDialog = Dialog(requireContext(), R.style.Theme_App_SideMenuDialog)
            sideMenuDialog?.setContentView(R.layout.dialog_side_menu)
            sideMenuDialog?.setCanceledOnTouchOutside(true)
            sideMenuDialog?.window?.apply {
                setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setGravity(Gravity.END)
            }
        }

        var isSelectionMade = false

        sideMenuDialog?.setOnDismissListener {
            if (generation != sideMenuGeneration || _ui == null || inPictureInPicture) return@setOnDismissListener
            timerController.resetControlsTimer()
            if (!isSelectionMade) {
                onItemSelected(null)
            } else {
                // Очистка списка, чтобы избежать утечек и проблем с DiffUtil при следующем открытии
                sideMenuAdapter?.submitList(emptyList())
            }
        }

        val header = sideMenuDialog?.findViewById<TextView>(R.id.menu_header)
        header?.text = title

        val recycler = sideMenuDialog?.findViewById<RecyclerView>(R.id.menu_recycler)
        val onItemClick: (MenuItem) -> Unit = { item ->
            // DiffUtil применяет новый список асинхронно, а обработчик меняется сразу.
            // Клик, пришедший в этот промежуток, относится к элементу предыдущего меню
            // (например, "audio" из главного меню) - игнорируем его.
            if (sideMenuItems.any { it === item }) {
                isSelectionMade = true
                onItemSelected(item)
            }
        }
        if (sideMenuAdapter == null) {
            sideMenuAdapter = SideMenuAdapter(onItemClick)
            recycler?.adapter = sideMenuAdapter
        } else {
            sideMenuAdapter?.onItemClick = onItemClick
        }
        // Долгое нажатие - только в меню, которые его поддерживают (скорость)
        sideMenuAdapter?.onItemLongClick = onItemLongClick?.let { handler ->
            { item: MenuItem -> if (sideMenuItems.any { it === item }) handler(item) }
        }

        sideMenuItems = items
        sideMenuAdapter?.submitList(items) {
            recycler?.post {
                if (generation != sideMenuGeneration || sideMenuDialog?.isShowing != true ||
                    items.isEmpty()) return@post
                var targetIndex = -1
                if (initialFocusId != null) {
                    targetIndex = items.indexOfFirst { it.id == initialFocusId }
                }

                if (targetIndex == -1) {
                    targetIndex = items.indexOfFirst { it.isSelected }
                }

                if (targetIndex == -1) targetIndex = 0

                // Скроллим и фокусируемся
                recycler.scrollToPosition(targetIndex)
                recycler.postDelayed({
                    if (generation == sideMenuGeneration && sideMenuDialog?.isShowing == true &&
                        sideMenuAdapter?.currentList?.getOrNull(targetIndex)?.id == items[targetIndex].id) {
                        recycler.findViewHolderForAdapterPosition(targetIndex)?.itemView?.requestFocus()
                    }
                }, 50)
            }
        }

        sideMenuDialog?.show()
        val metrics = resources.displayMetrics
        val menuWidth = (340 * metrics.density).toInt().coerceAtMost((metrics.widthPixels * 0.9f).toInt())
        sideMenuDialog?.window?.setLayout(menuWidth, ViewGroup.LayoutParams.MATCH_PARENT)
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
        if (inPictureInPicture) return
        ui.animateDimming(0f) // Сразу осветляем экран при любой активности

        // Затемняем только при паузе пользователем. Во время буферизации,
        // после ошибки или в конце видео playWhenReady остается true.
        val isPausedByUser = viewModel.player?.playWhenReady == false
        if (isPausedByUser) {
            val dimLevel = SettingsRepository.getInstance(requireContext()).getPauseDimLevel()
            if (dimLevel > 0) {
                dimJob = viewLifecycleOwner.lifecycleScope.launch {
                    delay(5000) // Ждем 5 секунд бездействия на паузе
                    ui.animateDimming(dimLevel / 100f)
                }
            }
        }
    }

    private fun observeViewModel() {
        viewModel.isPlaying.observe(viewLifecycleOwner) { isPlaying ->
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
        viewModel.fatalError.observe(viewLifecycleOwner) { error ->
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
        viewModel.videoDisabledError.observe(viewLifecycleOwner) { error ->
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

        // UpdateViewModel Observers
        updateViewModel.updateInfo.observe(viewLifecycleOwner) { info ->
            // Версия приложения остаётся в глобальных настройках, не в OSD.
            ui.buttonUpdate.isVisible = info != null
            if (info != null) {
                ui.buttonUpdate.text = getString(R.string.update_btn_update_fmt, info.version)
                ui.buttonUpdate.alpha = 1.0f
                ui.buttonUpdate.setOnClickListener {
                    val intent = Intent(requireContext(), GlobalSettingsActivity::class.java).apply {
                        putExtra("FOCUS_ITEM_ID", R.id.item_update)
                    }
                    startActivity(intent)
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

        viewModel.activeSkipSegment.observe(viewLifecycleOwner) { showSkipSegmentButton() }
        viewModel.canUndoSkip.observe(viewLifecycleOwner) { showSkipSegmentButton() }
        viewModel.segmentMarkers.observe(viewLifecycleOwner) { markers ->
            ui.seekBar.setSegmentMarkers(markers, viewModel.player?.duration ?: 0L)
        }
        viewModel.duration.observe(viewLifecycleOwner) { duration ->
            ui.seekBar.max = duration.toInt()
            // Если длительность стала известна после разметки, обновляем её масштаб.
            ui.seekBar.setSegmentMarkers(viewModel.segmentMarkers.value.orEmpty(), duration)
            // Обновляем метки при изменении длительности
            val current = viewModel.currentPosition.value ?: 0L
            updateTimeLabelsUI(current)
            refreshPlaylistProgress()
        }
        viewModel.currentPosition.observe(viewLifecycleOwner) { position ->
            if (!viewModel.isUserInteracting) {
                ui.seekBar.progress = position.toInt()
                updateTimeLabelsUI(position)
            }
            refreshPlaylistProgress()
        }
        viewModel.videoTitle.observe(viewLifecycleOwner) { refreshInfoPanelData() }
        viewModel.currentWindowIndex.observe(viewLifecycleOwner) {
            refreshInfoPanelData()
            refreshPlaylistProgress()
        }
        viewModel.loadingArtworkItemId.observe(viewLifecycleOwner) { refreshLoadingArtwork() }

        // Инфопанель при смене элемента (по настройке или в эфирном режиме)
        viewModel.showInfoPanelEvent.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let {
                if (!ui.controlsView.isVisible) ui.showInfoPanelOnly()
            }
        }

        // Выбор канала Влево/Вправо в эфирном режиме
        var hadZapPreview = false
        viewModel.zapPreviewItem.observe(viewLifecycleOwner) { item ->
            if (item != null) {
                hadZapPreview = true
                val showIndex = SettingsRepository.getInstance(requireContext().applicationContext).isShowPlaylistIndexEnabled()
                ui.showInfoPanelWithData(item, viewModel.currentPlaylist.value?.size ?: 0, showIndex)
            } else if (hadZapPreview) {
                // Выбор закончен или отменен: возвращаем данные текущего элемента и скрываем панель
                hadZapPreview = false
                refreshInfoPanelData()
                if (ui.controlsView.isVisible) ui.hideInfoPanel() else ui.showInfoPanelOnly()
            }
        }

        viewModel.hasPrevious.observe(viewLifecycleOwner) {
            ui.prevButton.alpha = if (it) 1.0f else 0.3f; ui.prevButton.isEnabled = it
        }
        viewModel.hasNext.observe(viewLifecycleOwner) {
            ui.nextButton.alpha = if (it) 1.0f else 0.3f; ui.nextButton.isEnabled = it
        }
        viewModel.playlistSize.observe(viewLifecycleOwner) { ui.buttonPlaylist.isVisible = it > 1 }
        viewModel.currentQualityName.observe(viewLifecycleOwner) { ui.buttonQuality.text = it }
        // Выбор качества и аудио - только если есть из чего выбирать, субтитры - если они есть
        // (загрузка субтитров из файла остается в боковом меню)
        viewModel.trackCounts.observe(viewLifecycleOwner) { updateControlButtonsVisibility() }

        viewModel.videoResolution.observe(viewLifecycleOwner) { updateVideoBadge() }
        viewModel.tunnelingActive.observe(viewLifecycleOwner) { updateVideoBadge() }
        viewModel.videoAspectRatio.observe(viewLifecycleOwner) { ui.setAspectRatio(it) }
        viewModel.audioOutputInfo.observe(viewLifecycleOwner) { updateAudioBadge() }
        viewModel.currentAudioTrack.observe(viewLifecycleOwner) { trackOption ->
            updateAudioBadge()
        }
        viewModel.currentSubtitleTrack.observe(viewLifecycleOwner) { trackOption ->
            val name = TrackLogic.subtitleBadge(trackOption)
            ui.badgeSubtitle.isVisible = name.isNotEmpty()
            ui.badgeSubtitle.text = if (name.isNotEmpty()) getString(R.string.osd_subtitle_badge, name) else ""
        }
        viewModel.playbackSpeed.observe(viewLifecycleOwner) { speed ->
            ui.buttonSpeed.text = PlaybackSpeed.label(speed)
            val pos = viewModel.currentPosition.value ?: 0L
            updateTimeLabelsUI(pos)
        }

        viewModel.resizeMode.observe(viewLifecycleOwner) { mode ->
            val zoom = viewModel.zoomScale.value ?: 115
            ui.setResizeMode(mode, zoom)
        }

        viewModel.zoomScale.observe(viewLifecycleOwner) { zoom ->
            // Обновляем UI, если мы в режиме SCALE
            if (viewModel.resizeMode.value == ResizeMode.SCALE) {
                ui.setResizeMode(ResizeMode.SCALE, zoom)
            }
        }

        viewModel.isBuffering.observe(viewLifecycleOwner) { refreshLoadingArtwork() }

        // Один снимок статистики содержит и процент, и остальные данные буфера.
        viewModel.bufferStats.observe(viewLifecycleOwner) { stats ->
            if (viewModel.isBuffering.value == true) refreshLoadingArtwork()
            updateBufferDisplay(stats.percent)
        }

        viewModel.bufferedPosition.observe(viewLifecycleOwner) { bufferedPos ->
            ui.seekBar.secondaryProgress = bufferedPos.toInt()
        }

        // Видео всегда выводится напрямую в SurfaceView, без промежуточного GL.
        viewModel.cues.observe(viewLifecycleOwner) { cues ->
            ui.subtitleView.setCues(cues)
        }

        viewModel.toastMessage.observe(viewLifecycleOwner) { msg ->
            if (msg != null) {
                Toast.makeText(requireContext().applicationContext, msg, Toast.LENGTH_LONG).show()
                viewModel.clearToast()
            }
        }

        // === ИНТЕГРАЦИЯ AFR ===
        viewModel.afrTriggerEvent.observe(viewLifecycleOwner) { format ->
            val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)

            if (settingsRepo.isFrameRateMatchingEnabled()) {

                // 1. Проверка на короткие видео (Skip Shorts)
                val durationMs = viewModel.player?.duration ?: C.TIME_UNSET
                if (settingsRepo.isAfrSkipShortsEnabled() && durationMs in 1..60000) {
                    return@observe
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
                        if (pauseMs > 0) {
                            viewModel.player?.playWhenReady = false
                            Handler(Looper.getMainLooper()).postDelayed({
                                viewModel.player?.playWhenReady = true
                            }, pauseMs.toLong())
                        }
                    }
                    override fun onModeError(newMode: DisplayHolder.Mode?) {}
                    override fun onModeCancel() {}
                })

                // Обертка для совместимости с AFR
                val afrFormat = object : AfrFormatItem {
                    override fun getWidth() = format.width
                    override fun getHeight() = format.height
                    override fun getFrameRate() = format.frameRate
                }

                // 3. Применяем системный AFR
                afrHelper.apply(requireActivity(), afrFormat)

                // 4. Отправляем команду демону tvQuickActions
                TvQuickActions.sendStartAFR(requireContext(), format.frameRate, format.height)
            }
        }

        viewModel.isLive.observe(viewLifecycleOwner) {
            val pos = viewModel.currentPosition.value ?: 0L
            updateTimeLabelsUI(pos)
        }

        viewModel.playlistUiState.observe(viewLifecycleOwner) { state ->
            if (ui.isPlaylistDialogShowing) {
                updatePlaylistHeader(state)
                ui.updatePlaylistItems(state.items, viewModel.player?.currentMediaItem?.mediaId)
                refreshPlaylistProgress()
            }
        }

        viewModel.showResumeDialogEvent.observe(viewLifecycleOwner) { data ->
            if (data != null && !inPictureInPicture) {
                showResumeDialog(data.first, data.second)
            } else if (data == null) {
                resumeDialog?.dismiss()
                resumeDialog = null
            }
        }
    }

    private fun refreshLoadingArtwork() {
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
        ui.updateBufferingState(buffering, percent, artwork)
    }

    private fun refreshInfoPanelData() {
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
            ui.loadPoster(posterUri, index, size, showIndex)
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

    // "↳" - туннельный режим: видео выводится напрямую аппаратным декодером
    private fun updateVideoBadge() {
        val info = viewModel.videoResolution.value.orEmpty()
        ui.badgeResolution.isVisible = info.isNotBlank()
        ui.badgeResolution.text = if (info.isNotBlank() && viewModel.tunnelingActive.value == true) "$info ↳" else info
    }


    private fun updateAudioBadge() {
        val label = TrackLogic.audioBadge(viewModel.currentAudioTrack.value, viewModel.audioOutputInfo.value)
        ui.badgeAudio.isVisible = label.isNotBlank()
        ui.badgeAudio.text = label
    }

    private fun showPlaylist() {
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
                sideMenuDialog?.dismiss()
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
                if (ui.controlsView.isVisible) {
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
        // Обновляем настройку свайпа при возврате на экран
        val settingsRepo = SettingsRepository.getInstance(requireContext().applicationContext)
        swipeAction = settingsRepo.getHorizontalSwipeAction()
        verticalGesturesEnabled = settingsRepo.isVolumeBrightnessGesturesEnabled()
        hiddenControlButtons = settingsRepo.getHiddenControlButtons()
        ui.buttonBack.isVisible = settingsRepo.isBackButtonEnabled()
        updateControlButtonsVisibility()

        // Обновляем видимость часов и стиль субтитров (на случай, если изменили в настройках)
        ui.updateClockTransparency(settingsRepo.getClockTransparency())
        ui.applySubtitleStyle(settingsRepo.getSubtitleStyle())
        applyBufferDisplayMode(settingsRepo.getBufferDisplayMode())

        // Проверяем, нужно ли перезапустить плеер из-за смены настроек
        viewModel.checkSettingsAndRestart()
    }

    override fun onStart() {
        super.onStart()
        // Возобновляем, только если видео играло при уходе с экрана (или это новый плейлист).
        // Пауза снимается в onStop, а не в onPause, чтобы видео продолжало играть в PiP.
        // Плеер остановлен в onStop ради HDMI-выхода: готовим заново с той же позиции
        if (viewModel.stoppedInBackground) {
            viewModel.stoppedInBackground = false
            viewModel.player?.prepare()
        }
        if (viewModel.resumePlayWhenReady) {
            viewModel.player?.play()
        }
    }

    override fun onPause() {
        super.onPause()
        viewModel.saveCurrentSettings()
    }

    override fun onStop() {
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
        viewModel.saveCurrentSettings()
        super.onStop()
    }

    fun setPictureInPictureMode(enabled: Boolean) {
        inPictureInPicture = enabled
        if (_ui == null) return
        if (enabled) {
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
        sideMenuGeneration++
        sideMenuDialog?.setOnDismissListener(null)
        zoomDialog?.setOnDismissListener(null)
        resumeDialog?.setOnCancelListener(null)
        groupDialog?.dismiss()
        groupDialog = null
        resumeDialog?.dismiss()
        resumeDialog = null
        zoomDialog?.dismiss()
        zoomDialog = null
        sideMenuDialog?.dismiss()
        sideMenuDialog?.findViewById<RecyclerView>(R.id.menu_recycler)?.adapter = null
        sideMenuDialog = null
        sideMenuAdapter = null
        sideMenuItems = emptyList()
    }

    override fun onDestroyView() {
        closeAuxiliaryDialogs()
        dimJob?.cancel()
        dimJob = null
        view?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(skipWindowFocusListener)
        skipFocusPending = false
        skipPreviousFocusId = View.NO_ID
        // Сначала отвязываем поверхность от плеера
        viewModel.player?.setVideoSurface(null)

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
