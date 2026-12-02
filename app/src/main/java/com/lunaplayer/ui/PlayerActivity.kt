package com.lunaplayer.ui

import android.Manifest
import com.lunaplayer.utils.startupTrace
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.view.KeyEvent
import android.view.FrameMetrics
import android.view.Window
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.doOnPreDraw
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.lunaplayer.BuildConfig
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.model.JustPlusReportSession
import com.lunaplayer.model.JustPlusPlaylist
import com.lunaplayer.utils.StartupPreparation
import com.lunaplayer.utils.PlayerStartupPolicy
import com.lunaplayer.ui.controller.StartupOsdInflater
import com.lunaplayer.utils.IntentUtils
import com.lunaplayer.utils.isLunaTv
import com.lunaplayer.viewmodel.PlayerViewModel
import java.lang.ref.WeakReference

private const val ACTION_PIP_PLAY_PAUSE = "com.justplus.player.luna.action.PIP_PLAY_PAUSE"

@UnstableApi
class PlayerActivity : AppCompatActivity() {

    companion object {
        // Лог жизненного цикла PiP (adb logcat -s PlayerPip): задачи, служебные запуски, кто закрывает плеер
        private const val PIP_TAG = "PlayerPip"
        private val startupPolicy = PlayerStartupPolicy()

        // Пометка интента, которым разворачиваем окно PiP (не новое видео)
        private const val EXTRA_RESTORE_PIP = "com.justplus.player.luna.extra.RESTORE_PIP"

        // Плеер в окне PiP. При входе в PiP система переносит его в отдельную задачу,
        // поэтому новый запуск видео создает второй плеер, а открытие приложения не возвращает в видео
        private var pipActivity: WeakReference<PlayerActivity>? = null

        private fun activePipPlayer(): PlayerActivity? = pipActivity?.get()?.takeIf {
            !it.isFinishing && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && it.isInPictureInPictureMode
        }

        /**
         * Разворачивает окно PiP на весь экран: повторный запуск активити в PiP система (SystemUI)
         * обрабатывает как возврат из PiP. @return false - окна PiP нет
         */
        fun restorePictureInPicture(): Boolean {
            val pip = activePipPlayer()
            Log.i(PIP_TAG, "restore: pip=${pip?.hashCode()} task=${pip?.taskId}")
            pip ?: return false
            pip.startActivity(
                Intent(pip, PlayerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra(EXTRA_RESTORE_PIP, true)
            )
            return true
        }
    }

    private var playerFragment: PlayerFragment? = null
    private var startupOsdInflater: StartupOsdInflater? = null

    internal fun takeStartupOsd(): ViewGroup? {
        val pending = startupOsdInflater
        startupOsdInflater = null
        return pending?.take()
    }
    private val viewModel: PlayerViewModel by viewModels()
    private var shouldReturnResult = false
    // Служебный запуск (иконка лаунчера, разворачивание PiP): сразу закрывается, плеер не создается
    private var isTrampoline = false
    private var isCompleted = false
    private var firstDrawSessionPosted = false
    private var firstFrameMetricsListener: Window.OnFrameMetricsAvailableListener? = null
    private var initialSetupAt = 0L
    private var initialStartDoneAt = 0L
    private var initialResumeDoneAt = 0L
    private var initialPostResumeDoneAt = 0L
    private val publishSessionAfterDraw = Runnable {
        if (!isFinishing && !isDestroyed && !isTrampoline) {
            viewModel.publishMediaSession()
        }
    }
    // Сохраняем Intent, чтобы обработать его после получения разрешения
    private var pendingIntent: Intent? = null
    private var pipPlayer: Player? = null
    private val pipListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            // Параметры PiP зависят только от состояния воспроизведения и размера видео
            if (events.containsAny(
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_VIDEO_SIZE_CHANGED,
                    Player.EVENT_PLAYER_ERROR,
                    Player.EVENT_MEDIA_ITEM_TRANSITION
                )
            ) {
                updatePictureInPictureParams()
            }
        }
    }

    // Последняя область видео, переданная в PiP (чтобы не обновлять параметры на каждый layout)
    private val lastPipSourceRect = Rect()

    private var pipReceiverRegistered = false

    // Кнопка "Пауза/Воспроизведение" в окне PiP
    private val pipControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_PIP_PLAY_PAUSE) viewModel.togglePlayPause()
        }
    }

    val supportsPictureInPicture: Boolean by lazy {
        !isLunaTv() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    private fun canEnterPictureInPicture(): Boolean {
        val player = viewModel.player ?: return false
        return supportsPictureInPicture && !isFinishing && playerFragment?.isSettingsOpen != true && player.currentMediaItem != null &&
            player.playerError == null && player.playbackState != Player.STATE_IDLE &&
            player.playbackState != Player.STATE_ENDED
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private fun buildPictureInPictureParams(): PictureInPictureParams {
        val frame = findViewById<View>(R.id.aspect_ratio_frame)
        val rect = Rect()
        val builder = PictureInPictureParams.Builder()
        if (frame != null && frame.getGlobalVisibleRect(rect) && rect.width() > 0 && rect.height() > 0) {
            val ratio = (rect.width().toFloat() / rect.height()).coerceIn(0.42f, 2.39f)
            builder.setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            builder.setSourceRectHint(rect)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(shouldAutoEnterPictureInPicture())
        }
        builder.setActions(buildPictureInPictureActions())
        return builder.build()
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private fun buildPictureInPictureActions(): List<RemoteAction> {
        val isPlaying = viewModel.player?.playWhenReady == true
        val title = getString(if (isPlaying) R.string.pip_action_pause else R.string.pip_action_play)
        val icon = Icon.createWithResource(this, if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
        val intent = PendingIntent.getBroadcast(
            this,
            0,
            Intent(ACTION_PIP_PLAY_PAUSE).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return listOf(RemoteAction(icon, title, title, intent))
    }

    private fun updatePictureInPictureParams() {
        // У служебного запуска нет плеера: не создаем ради параметров PiP ViewModel (а с ней и плеер)
        if (isTrampoline) return
        if (!supportsPictureInPicture || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (isInPictureInPictureMode) {
            // В окне PiP обновляем только кнопки (параметры объединяются с прежними)
            setPictureInPictureParams(
                PictureInPictureParams.Builder().setActions(buildPictureInPictureActions()).build()
            )
        } else {
            setPictureInPictureParams(buildPictureInPictureParams())
        }
    }

    private fun onVideoLayoutChanged() {
        val frame = findViewById<View>(R.id.aspect_ratio_frame)
        val rect = Rect()
        if (frame == null || !frame.getGlobalVisibleRect(rect) || rect == lastPipSourceRect) return
        lastPipSourceRect.set(rect)
        updatePictureInPictureParams()
    }

    fun enterPlayerPictureInPicture(showError: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isInPictureInPictureMode) return
        val entered = if (canEnterPictureInPicture()) {
            try {
                enterPictureInPictureMode(buildPictureInPictureParams())
            } catch (_: IllegalStateException) {
                false
            }
        } else false
        if (!entered && showError) {
            Toast.makeText(applicationContext, R.string.pip_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && shouldAutoEnterPictureInPicture()) {
            enterPlayerPictureInPicture()
        }
    }

    private fun shouldAutoEnterPictureInPicture(): Boolean =
        SettingsRepository.getInstance(applicationContext).isAutoPipEnabled() &&
            canEnterPictureInPicture() && viewModel.player?.playWhenReady == true

    override fun onStart() {
        startupTrace("activity.start") { super.onStart() }
        if (initialSetupAt != 0L && initialStartDoneAt == 0L) {
            initialStartDoneAt = SystemClock.elapsedRealtime()
        }
    }

    override fun onResume() {
        startupTrace("activity.resume") {
            super.onResume()
            updatePictureInPictureParams()
        }
        if (initialSetupAt != 0L && initialResumeDoneAt == 0L) {
            initialResumeDoneAt = SystemClock.elapsedRealtime()
        }
    }

    override fun onPostResume() {
        startupTrace("activity.postResume") { super.onPostResume() }
        if (initialSetupAt != 0L && initialPostResumeDoneAt == 0L) {
            initialPostResumeDoneAt = SystemClock.elapsedRealtime()
        }
    }

    override fun onStop() {
        if (!isTrampoline && !isChangingConfigurations && !isFinishing) {
            // If stopped before the first traversal (e.g. background or PiP), don't lose transport controls.
            viewModel.publishMediaSession()
            startupTrace("activity.stopReport") { viewModel.reportJustPlus() }
        }
        startupTrace("activity.stop.super") { super.onStop() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Размер окна при выходе из PiP (видео могло остаться маленьким)
        Log.i(PIP_TAG, "configChanged ${describe()} screen=${newConfig.screenWidthDp}x${newConfig.screenHeightDp}dp")
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        Log.i(PIP_TAG, "pipModeChanged=$inPip ${describe()} screen=${newConfig.screenWidthDp}x${newConfig.screenHeightDp}dp")
        if (isTrampoline) return
        if (inPip) pipActivity = WeakReference(this)
        else if (pipActivity?.get() === this) pipActivity = null
        playerFragment?.setPictureInPictureMode(inPip)
        if (!inPip) updatePictureInPictureParams()
    }

    // Регистрация коллбека для запроса разрешений
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            // Разрешение получено, обрабатываем отложенный интент
            pendingIntent?.let { handleIntent(it) }
        } else {
            // Разрешение не дано.
            // Для content:// это может быть не критично, пробуем открыть так.
            // Для file:// это фатально, но ExoPlayer сам выдаст ошибку, которую мы покажем.
            pendingIntent?.let { handleIntent(it) }
            Toast.makeText(applicationContext, "Storage permission denied. Some files may not play.", Toast.LENGTH_LONG).show()
        }
        pendingIntent = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val createdAt = SystemClock.elapsedRealtime()
        val createdCpuAt = SystemClock.currentThreadTimeMillis()
        super.onCreate(savedInstanceState)
        Log.i(PIP_TAG, "onCreate ${describe()} restored=${savedInstanceState != null} intent=$intent")

        // Разворачивание PiP создало новый экземпляр вместо подъема прежнего: прежний плеер не трогаем
        if (intent.getBooleanExtra(EXTRA_RESTORE_PIP, false)) {
            isTrampoline = true
            finish()
            return
        }

        // Запуск из лаунчера -> стартовый экран (история, плейлисты, хранилища, вход в настройки)
        if (isLaunchedFromLauncher(intent)) {
            isTrampoline = true
            // Видео в окне PiP: возвращаем его на весь экран вместо стартового экрана
            if (!restorePictureInPicture()) startActivity(Intent(this, FileBrowserActivity::class.java))
            finish()
            return
        }

        // Only the first actual player in a process overlaps speculative startup work.
        // Repeat launches have a warm model and too little lead time for the workers.
        val startupMode = startupPolicy.begin(restored = savedInstanceState != null)
        Log.i("LunaStartup", "player.startupMode: mode=$startupMode parallel=${startupMode.parallelPreparation}")
        val launchIntent = intent
        val scheme = launchIntent.data?.scheme
        val preparedPlaylist = if (startupMode.parallelPreparation &&
            (scheme == null || scheme == "http" || scheme == "https") &&
            runCatching { launchIntent.hasExtra("playlist") }.getOrDefault(false)) {
            StartupPreparation(StartupPreparation.worker) {
                val traceName = if (Looper.myLooper() == Looper.getMainLooper())
                    "intent.parseJustPlusMainFallback" else "intent.parseJustPlusWorker"
                startupTrace(traceName) { IntentUtils.parseJustPlusPlaylist(launchIntent) }
            }
        } else null

        // Держим экран включенным
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Настройка полноэкранного режима (поддержка вырезов/челок)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        // --- HDR / WIDE COLOR GAMUT SUPPORT ---
        // Сообщаем системе, что мы хотим использовать расширенный цветовой диапазон.
        // Это заставит экран переключиться в режим HDR, если контент и дисплей это поддерживают.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Используем WIDE_COLOR_GAMUT, так как он покрывает большинство сценариев
            // и меньше ломает UI, чем принудительный HDR.
            window.colorMode = ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
        }
        // --------------------------------------

        setContentView(R.layout.player_activity)

        // Скрываем системные панели
        hideSystemUI()
        val layoutReadyAt = SystemClock.elapsedRealtime()
        // Cold TV launch only. Repeat launches inflate once, on demand, in the fragment.
        if (startupMode.parallelPreparation && isLunaTv()) {
            startupOsdInflater = StartupOsdInflater(this)
        }
        val model = viewModel
        val modelReadyAt = SystemClock.elapsedRealtime()

        model.closeRequested.observe(this) { event ->
            if (event.getContentIfNotHandled() == null) return@observe
            // В окне PiP закрываем и его задачу, иначе просто выходим из плеера
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode) closeFromPictureInPicture(-1)
            else finish()
        }

        viewModel.playbackEnded.observe(this) { ended ->
            if (ended && (shouldReturnResult || viewModel.justPlusPlaylist != null)) {
                isCompleted = true
                finish() // Закрываем активити
            }
        }

        if (savedInstanceState == null) {
            startupTrace("intent.load") { checkPermissionsAndHandleIntent(launchIntent, preparedPlaylist) }

            val fragment = PlayerFragment.newInstance()
            playerFragment = fragment
            startupTrace("fragment.commit") {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.container, fragment)
                    .commitNow()
            }
        } else {
            playerFragment =
                supportFragmentManager.findFragmentById(R.id.container) as? PlayerFragment
        }
        val fragmentReadyAt = SystemClock.elapsedRealtime()
        if (supportsPictureInPicture) {
            viewModel.playerRecreatedEvent.observe(this) { player ->
                if (pipPlayer !== player) {
                    pipPlayer?.removeListener(pipListener)
                    pipPlayer = player
                    player.addListener(pipListener)
                }
                updatePictureInPictureParams()
            }
            pipPlayer = viewModel.player
            pipPlayer?.addListener(pipListener)
            ContextCompat.registerReceiver(
                this, pipControlReceiver, IntentFilter(ACTION_PIP_PLAY_PAUSE), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            pipReceiverRegistered = true
            findViewById<View>(R.id.aspect_ratio_frame)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                onVideoLayoutChanged()
            }
        }
        updatePictureInPictureParams()
        val setupReadyAt = SystemClock.elapsedRealtime()
        initialSetupAt = setupReadyAt
        observeFirstFrameMetrics()
        window.decorView.doOnPreDraw {
            val now = SystemClock.elapsedRealtime()
            Log.i("LunaStartup", "player firstPreDraw: totalMs=${now - createdAt} shellMs=${layoutReadyAt - createdAt} modelMs=${modelReadyAt - layoutReadyAt} contentMs=${fragmentReadyAt - modelReadyAt} setupMs=${setupReadyAt - fragmentReadyAt} preDrawMs=${now - setupReadyAt} mainCpuMs=${SystemClock.currentThreadTimeMillis() - createdCpuAt}")
            val startDone = initialStartDoneAt
            val resumeDone = initialResumeDoneAt
            val postResumeDone = initialPostResumeDoneAt
            fun duration(from: Long, to: Long): Long = if (from > 0 && to >= from) to - from else -1
            Log.i("LunaStartup", "player.firstLifecycle: setupToStartMs=${duration(initialSetupAt, startDone)} " +
                "startToResumeMs=${duration(startDone, resumeDone)} postResumeMs=${duration(resumeDone, postResumeDone)} " +
                "postResumeToPreDrawMs=${duration(postResumeDone, now)}")
            if (!firstDrawSessionPosted) {
                firstDrawSessionPosted = true
                // Run after the current traversal, not between prepare() and the first frame.
                window.decorView.post(publishSessionAfterDraw)
            }
        }
    }

    /** One frame only; never retain the continuously running metrics listener. */
    private fun observeFirstFrameMetrics() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            if (firstFrameMetricsListener == null) return@OnFrameMetricsAvailableListener
            fun ms(id: Int) = metrics.getMetric(id).let { if (it < 0L) -1L else it / 1_000_000L }
            Log.i("LunaStartup", "player.frameMetrics: firstDraw=${metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME)} " +
                "totalMs=${ms(FrameMetrics.TOTAL_DURATION)} layoutMs=${ms(FrameMetrics.LAYOUT_MEASURE_DURATION)} " +
                "drawMs=${ms(FrameMetrics.DRAW_DURATION)} syncMs=${ms(FrameMetrics.SYNC_DURATION)} " +
                "swapMs=${ms(FrameMetrics.SWAP_BUFFERS_DURATION)} unknownDelayMs=${ms(FrameMetrics.UNKNOWN_DELAY_DURATION)} " +
                "inputMs=${ms(FrameMetrics.INPUT_HANDLING_DURATION)} animationMs=${ms(FrameMetrics.ANIMATION_DURATION)} " +
                "commandMs=${ms(FrameMetrics.COMMAND_ISSUE_DURATION)} droppedReports=$dropped")
            clearFirstFrameMetrics()
        }
        firstFrameMetricsListener = listener
        window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun clearFirstFrameMetrics() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            firstFrameMetricsListener?.let { window.removeOnFrameMetricsAvailableListener(it) }
        }
        firstFrameMetricsListener = null
    }

    override fun onDestroy() {
        clearFirstFrameMetrics()
        Log.i(PIP_TAG, "onDestroy ${describe()} finishing=$isFinishing")
        window.decorView.removeCallbacks(publishSessionAfterDraw)
        startupOsdInflater?.release()
        startupOsdInflater = null
        if (pipActivity?.get() === this) pipActivity = null
        if (pipReceiverRegistered) {
            unregisterReceiver(pipControlReceiver)
            pipReceiverRegistered = false
        }
        pipPlayer?.removeListener(pipListener)
        pipPlayer = null
        startupTrace("activity.destroy.super") { super.onDestroy() }
    }

    private fun isLaunchedFromLauncher(intent: Intent): Boolean {
        val action = intent.action
        val categories = intent.categories
        val data = intent.data

        // Если Action MAIN и Category LAUNCHER (или LEANBACK_LAUNCHER) и НЕТ данных (Uri)
        return (Intent.ACTION_MAIN == action) &&
                (categories?.contains(Intent.CATEGORY_LAUNCHER) == true ||
                        categories?.contains(Intent.CATEGORY_LEANBACK_LAUNCHER) == true) &&
                data == null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.i(PIP_TAG, "onNewIntent ${describe()} intent=$intent")
        // Разворачивание окна PiP: видео то же, интент не меняем
        if (intent.getBooleanExtra(EXTRA_RESTORE_PIP, false)) return
        playerFragment?.closeEmbeddedSettings(resume = false)
        setIntent(intent)
        // Также проверяем разрешения при новом интенте
        checkPermissionsAndHandleIntent(intent)
    }

    private fun checkPermissionsAndHandleIntent(intent: Intent, preparedPlaylist: StartupPreparation<JustPlusPlaylist?>? = null) {
        val uri = intent.data

        // Если URI нет или это http/https, разрешение на файлы не нужно
        if (uri == null || uri.scheme == "http" || uri.scheme == "https") {
            handleIntent(intent, preparedPlaylist)
            return
        }

        // Определяем нужное разрешение в зависимости от версии Android
        val permissionToRequest = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ (API 33+): Запрашиваем доступ к видео
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            // Android 6-12: Старое разрешение
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(this, permissionToRequest) == PackageManager.PERMISSION_GRANTED) {
                handleIntent(intent)
            } else {
                pendingIntent = intent
                requestPermissionLauncher.launch(permissionToRequest)
            }
        } else {
            handleIntent(intent)
        }
    }

    private fun handleIntent(intent: Intent?, preparedPlaylist: StartupPreparation<JustPlusPlaylist?>? = null) {
        if (intent == null) return

        val session = try {
            if (preparedPlaylist != null) {
                val waitingAt = SystemClock.elapsedRealtime()
                try {
                    preparedPlaylist.consume()
                } finally {
                    Log.i("LunaStartup", "intent.preparedJoin: ms=${SystemClock.elapsedRealtime() - waitingAt}")
                }
            } else startupTrace("intent.parseJustPlus") { IntentUtils.parseJustPlusPlaylist(intent) }
        } catch (e: Exception) {
            Log.w(PIP_TAG, "Invalid Just+ playlist", e)
            val result = JustPlusReportSession.refused(e.message ?: "Invalid playlist")
            JustPlusReportSession.send(this, IntentUtils.justPlusResultCallback(intent), result)
            if (viewModel.player?.currentMediaItem == null) {
                setResult(RESULT_OK, result)
                isTrampoline = true
                finish()
            }
            return
        }
        if (session != null) {
            // Для сессии Just+ используем отдельный контракт результата, а не старый DDD result.
            shouldReturnResult = false
            isCompleted = false
            activePipPlayer()?.takeIf { it !== this }?.closeFromPictureInPicture(taskId)
            viewModel.loadJustPlusPlaylist(session)
            return
        }

        shouldReturnResult = intent.getBooleanExtra("return_result", false)
        isCompleted = false
        val (playlist, startIndex) = startupTrace("intent.parseMedia") { IntentUtils.parseLegacyIntent(this, intent) }

        // История "Продолжить просмотр" ведется только для видео со стартового экрана
        viewModel.setHistorySource(IntentUtils.parseHistorySource(intent))

        if (playlist.isNotEmpty()) {
            // Новое видео при открытом окне PiP: старый плеер закрываем, а не оставляем висеть вторым.
            // Только когда видео действительно пришло: служебный запуск окно PiP не закрывает
            activePipPlayer()?.takeIf { it !== this }?.closeFromPictureInPicture(taskId)
            viewModel.loadMedia(playlist, startIndex, forceM3uProbe = IntentUtils.isForceM3u(intent))
        }
    }

    private fun hideSystemUI() {
        // Используем WindowCompat для совместимости
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemUI()
        }
    }

    /**
     * Центральный обработчик всех нажатий кнопок.
     * Это самый надежный способ управлять UI плеера.
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode) {
            return super.dispatchKeyEvent(event)
        }
        if (playerFragment?.isSettingsOpen == true) {
            if (playerFragment?.handleSettingsKey(event) == true) return true
            return super.dispatchKeyEvent(event)
        }
        // Передаем событие во фрагмент для обработки.
        // Если фрагмент его обработал (вернул true), то мы прекращаем дальнейшее распространение.
        if (playerFragment?.handleKeyEvent(event) == true) {
            return true
        }
        // В противном случае, используем стандартное поведение.
        return super.dispatchKeyEvent(event)
    }

    override fun finish() {
        val startedAt = SystemClock.elapsedRealtime()
        // Stack traces are opt-in for lifecycle debugging, not allocated on each Back press.
        if (Log.isLoggable(PIP_TAG, Log.DEBUG)) {
            Log.d(PIP_TAG, "finish ${describe()}", Throwable("finish caller"))
        } else Log.i(PIP_TAG, "finish ${describe()}")
        // У служебного запуска нет плеера: не создаем ViewModel ради сохранения
        if (!isTrampoline) startupTrace("finish.prepare") { prepareFinish() }
        startupTrace("finish.framework") { super.finish() }
        Log.i("LunaStartup", "finish.return: ms=${SystemClock.elapsedRealtime() - startedAt}")
    }

    /**
     * Закрывает плеер в окне PiP вместе с его задачей (иначе в "Недавних" остается пустая).
     * @param newPlayerTaskId задача нового плеера: если она та же, закрываем только старый плеер
     */
    private fun closeFromPictureInPicture(newPlayerTaskId: Int) {
        if (isFinishing) return
        Log.i(PIP_TAG, "closeFromPictureInPicture ${describe()} newTask=$newPlayerTaskId", Throwable("close caller"))
        if (newPlayerTaskId == taskId) {
            finish()
        } else {
            prepareFinish()
            finishAndRemoveTask()
        }
    }

    private fun describe(): String {
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
        return "act=${hashCode()} task=$taskId pip=$inPip trampoline=$isTrampoline"
    }

    /** Сохраняет настройки видео и готовит результат для вызвавшего приложения. */
    private fun prepareFinish() {
        startupTrace("finish.save") { viewModel.saveCurrentSettings() }
        val sessionResult = startupTrace("finish.report") {
            viewModel.reportJustPlus(
                if (isCompleted || viewModel.player?.playbackState == Player.STATE_ENDED) "completion" else "user",
                finish = true
            )
        }
        if (sessionResult != null) {
            setResult(RESULT_OK, sessionResult)
            return
        }
        if (shouldReturnResult) {
            // Публичный action старого Intent API сохраняется для совместимости вызывающих приложений.
            val resultIntent = Intent("top.rootu.dddplayer.intent.result.VIEW")

            // Возвращаем URI текущего видео (полезно, если это был плейлист)
            resultIntent.data = viewModel.player?.currentMediaItem?.localConfiguration?.uri

            val duration = viewModel.player?.duration
            val position = if (isCompleted) duration else viewModel.player?.currentPosition

            resultIntent.putExtra("position", position)
            resultIntent.putExtra("duration", duration)

            // Сообщаем, закончилось ли видео само ("completion") или закрыл юзер ("user")
            resultIntent.putExtra("end_by", if (isCompleted) "completion" else "user")

            setResult(RESULT_OK, resultIntent)
        }
    }
}