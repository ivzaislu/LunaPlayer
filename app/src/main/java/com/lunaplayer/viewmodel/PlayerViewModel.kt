package com.lunaplayer.viewmodel

import android.app.Application
import com.lunaplayer.utils.startupTrace
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.data.VideoSettings
import com.lunaplayer.logic.JustPlusVariantLogic
import com.lunaplayer.logic.JustPlusTrackLogic
import com.lunaplayer.model.JustPlusTrackPreferences
import com.lunaplayer.logic.JustPlusSegments
import com.lunaplayer.logic.FileChapterReader
import com.lunaplayer.logic.OnlineSegmentFinder
import com.lunaplayer.logic.SegmentSkipState
import com.lunaplayer.logic.StreamTypeLogic
import com.lunaplayer.logic.PlaybackMenuLogic
import com.lunaplayer.logic.PlaylistNavigationLogic
import com.lunaplayer.logic.TrackLogic
import com.lunaplayer.logic.TrackMenuLogic
import com.lunaplayer.model.AspectRatioMode
import com.lunaplayer.model.HistoryEntry
import com.lunaplayer.model.HistorySource
import com.lunaplayer.model.JustPlusPlaylist
import com.lunaplayer.model.JustPlusReportSession
import com.lunaplayer.model.MediaItem
import com.lunaplayer.model.MenuItem
import com.lunaplayer.model.PlaybackSpeed
import com.lunaplayer.model.ResizeMode
import com.lunaplayer.model.SubtitleItem
import com.lunaplayer.player.PlayerManager
import com.lunaplayer.player.BufferStats
import com.lunaplayer.player.PlaybackRetryBudget
import com.lunaplayer.player.PlaybackRecovery
import com.lunaplayer.player.NetworkBufferLoadControl
import com.lunaplayer.utils.MediaFormatHelper
import com.lunaplayer.utils.afr.RuntimeFpsDetector
import com.lunaplayer.utils.getString
import androidx.media3.common.MediaItem as Media3MediaItem

// --- Enums & Data Classes ---
data class TrackOption(
    val format: Format?, // null для пункта "Off"
    val nameFromMeta: String?,
    val index: Int, // Порядковый номер (для генерации "Track 1")
    val group: Tracks.Group?,
    val trackIndex: Int,
    val isOff: Boolean = false
)

data class VideoQualityOption(
    val name: String,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val group: Tracks.Group?,
    val trackIndex: Int,
    val isAuto: Boolean = false,
    val externalLabel: String? = null
)

// Обертка для одноразовых событий LiveData
open class Event<out T>(private val content: T) {
    var hasBeenHandled = false
        private set

    fun getContentIfNotHandled(): T? {
        return if (hasBeenHandled) {
            null
        } else {
            hasBeenHandled = true
            content
        }
    }
}

// Состояние плейлиста для UI (фильтр по группе M3U)
data class PlaylistUiState(
    val items: List<MediaItem> = emptyList(),
    val groupName: String? = null, // null = все группы
    val availableGroups: List<String> = emptyList() // Пусто, если в плейлисте нет групп
)

@UnstableApi
// Пункт "Загрузить из файла" в меню субтитров
const val SUBTITLE_MENU_LOAD_FILE = "load_file"
// Пункт "Своя скорость" в меню скорости
const val SPEED_MENU_CUSTOM = "custom_speed"

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val retryBudget = PlaybackRetryBudget()
    // Элементы (mediaId), которые уже пробовали открыть как HLS после ошибки контейнера
    private val hlsFallbackTried = mutableSetOf<String>()

    // Сохраняем UUID перезагружаемого видео, а не URL: ссылки разных серий могут совпадать.
    private var recoveringMediaId: String? = null

    private val repository = SettingsRepository.getInstance(application)

    // --- LiveData ---
    private val _isPlaying = MutableLiveData<Boolean>()
    val isPlaying: LiveData<Boolean> = _isPlaying
    private val _afrTriggerEvent = MutableLiveData<Format>()
    val afrTriggerEvent: LiveData<Format> = _afrTriggerEvent

    private var afrAppliedForCurrentItem = false

    // Детектор FPS
    private val fpsDetector = RuntimeFpsDetector()

    private val _currentPosition = MutableLiveData<Long>()
    val currentPosition: LiveData<Long> = _currentPosition
    private val _duration = MutableLiveData<Long>()
    val duration: LiveData<Long> = _duration
    private val _videoTitle = MutableLiveData<String?>()
    val videoTitle: LiveData<String?> = _videoTitle
    private var preparedArtworkId: String? = null
    private val _loadingArtworkItemId = MutableLiveData<String?>(null)
    val loadingArtworkItemId: LiveData<String?> = _loadingArtworkItemId

    private fun updateLoadingArtwork() {
        val p = player
        val id = p?.currentMediaItem?.mediaId
        if (p?.playbackState == Player.STATE_READY && id != null) preparedArtworkId = id
        // Идентификатор начальной загрузки нужен и для локальных файлов без обложки Just+.
        val next = if (id != null && id != preparedArtworkId &&
            p?.playbackState == Player.STATE_BUFFERING) id else null
        if (_loadingArtworkItemId.value != next) _loadingArtworkItemId.value = next
    }

    private val _isBuffering = MutableLiveData<Boolean>()
    val isBuffering: LiveData<Boolean> = _isBuffering
    private val _toastMessage = MutableLiveData<String?>()
    val toastMessage: LiveData<String?> = _toastMessage
    private val _cues = MutableLiveData<List<Cue>>()
    val cues: LiveData<List<Cue>> = _cues

    // Playlist State
    private val _currentPlaylist = MutableLiveData<List<MediaItem>>()
    val currentPlaylist: LiveData<List<MediaItem>> = _currentPlaylist
    private val _playlistUiState = MutableLiveData(PlaylistUiState())
    val playlistUiState: LiveData<PlaylistUiState> = _playlistUiState

    // Плейлист загружен из M3U файла/ссылки
    private val _isM3uPlaylist = MutableLiveData(false)
    val isM3uPlaylist: LiveData<Boolean> = _isM3uPlaylist
    private var loadMediaJob: kotlinx.coroutines.Job? = null

    // В текущем плейлисте уже играл live-поток (условие эфирного режима)
    private val _isSessionLive = MutableLiveData(false)
    val isSessionLive: LiveData<Boolean> = _isSessionLive

    // Переключение каналов с задержкой: канал, который будет включен
    private var zapJob: kotlinx.coroutines.Job? = null
    private val _zapPreviewItem = MutableLiveData<MediaItem?>(null)
    val zapPreviewItem: LiveData<MediaItem?> = _zapPreviewItem

    private val _showInfoPanelEvent = MutableLiveData<Event<Unit>>()
    val showInfoPanelEvent: LiveData<Event<Unit>> = _showInfoPanelEvent
    private val _currentWindowIndex = MutableLiveData(0)
    val currentWindowIndex: LiveData<Int> = _currentWindowIndex
    private val _playlistSize = MutableLiveData(0)
    val playlistSize: LiveData<Int> = _playlistSize
    private val _hasPrevious = MutableLiveData(false)
    val hasPrevious: LiveData<Boolean> = _hasPrevious
    private val _hasNext = MutableLiveData(false)
    val hasNext: LiveData<Boolean> = _hasNext

    // Quality & Info
    private val _videoResolution = MutableLiveData<String>()
    val videoResolution: LiveData<String> = _videoResolution
    internal var videoBadgeParts: MediaFormatHelper.VideoBadgeParts? = null
        private set
    private val _videoStatistics = MutableLiveData<PlayerManager.VideoStatistics?>()
    internal val videoStatistics: LiveData<PlayerManager.VideoStatistics?> = _videoStatistics
    private val _tunnelingActive = MutableLiveData(false)
    val tunnelingActive: LiveData<Boolean> = _tunnelingActive
    // Соотношение сторон для отображения: принудительное (если выбрано) или из видео
    private val _videoAspectRatio = MutableLiveData(1.777f)
    val videoAspectRatio: LiveData<Float> = _videoAspectRatio
    private var naturalAspectRatio = 1.777f
    private var lastDefaultAspectRatio = repository.getDefaultAspectRatioMode()
    private val _aspectRatioMode = MutableLiveData(lastDefaultAspectRatio)
    val aspectRatioMode: LiveData<AspectRatioMode> = _aspectRatioMode
    private val _videoQualityOptions = MutableLiveData<List<VideoQualityOption>>()
    val videoQualityOptions: LiveData<List<VideoQualityOption>> = _videoQualityOptions

    /** Число дорожек видео/аудио/субтитров (без "Авто" и "Выкл") - для скрытия лишних кнопок панели */
    data class TrackCounts(val video: Int, val audio: Int, val subtitles: Int)
    private val _trackCounts = MutableLiveData<TrackCounts>()
    val trackCounts: LiveData<TrackCounts> = _trackCounts
    private val _currentQualityName = MutableLiveData("Auto")
    val currentQualityName: LiveData<String> = _currentQualityName

    // Tracks & Nav
    private val _audioOutputInfo = MutableLiveData<String>()
    val audioOutputInfo: LiveData<String> = _audioOutputInfo
    private val _currentAudioTrack = MutableLiveData<TrackOption?>()
    val currentAudioTrack: LiveData<TrackOption?> = _currentAudioTrack

    private val _currentSubtitleTrack = MutableLiveData<TrackOption?>()
    val currentSubtitleTrack: LiveData<TrackOption?> = _currentSubtitleTrack
    private val _videoDisabledError = MutableLiveData<PlaybackException?>()
    val videoDisabledError: LiveData<PlaybackException?> = _videoDisabledError
    private val _fatalError = MutableLiveData<PlaybackException?>()
    val fatalError: LiveData<PlaybackException?> = _fatalError
    private val _bufferedPercentage = MutableLiveData(0)
    val bufferedPercentage: LiveData<Int> = _bufferedPercentage
    private val _bufferStats = MutableLiveData(BufferStats())
    val bufferStats: LiveData<BufferStats> = _bufferStats
    private val _bufferedPosition = MutableLiveData(0L)
    val bufferedPosition: LiveData<Long> = _bufferedPosition
    // Скорость воспроизведения (может быть своей, не из списка PlaybackSpeed)
    private val _playbackSpeed = MutableLiveData(repository.getDefaultPlaybackSpeed())
    val playbackSpeed: LiveData<Float> = _playbackSpeed
    // Скорость взята из настройки по умолчанию, а не выбрана в меню: в прямом эфире ее сбрасываем на 1.00x
    private var speedFromDefault = true

    private var lastDefaultResizeMode = repository.getDefaultResizeMode()
    private val _resizeMode = MutableLiveData(repository.getInitialResizeMode())
    val resizeMode: LiveData<ResizeMode> = _resizeMode

    private val _zoomScale = MutableLiveData(repository.getZoomScalePercent())
    val zoomScale: LiveData<Int> = _zoomScale

    private val _isLive = MutableLiveData<Boolean>()
    val isLive: LiveData<Boolean> = _isLive

    // Храним ID, которые нужно применить, когда треки загрузятся (восстановление треков)
    private var pendingAudioId: String? = null
    private var pendingSubtitleId: String? = null

    // Название внешних субтитров, которые нужно включить после их добавления
    private var pendingSubtitleLabel: String? = null

    // Аудиодорожку выбрал пользователь (запоминаем ее для других видео)
    private var audioChosenByUser = false
    // Выбор пользователя еще не учтен в статистике дорожек (учитываем один раз на видео)
    private var audioChoicePendingStat = false
    private var pendingAudioMemoryGeneration = -1L
    // Дорожка, выбранная пользователем в текущем плейлисте (для следующих элементов)
    private var sessionAudioSignature: String? = null
    // Дорожка для текущего видео уже определена (сохраненная, выбранная или найденная среди последних)
    private var audioTrackResolved = false
    // Субтитры для текущего видео уже выбраны (сохраненные, пользователем или автовключением)
    private var subtitleResolved = false
    // Настройки видео из базы прочитаны (автовключение ждет их, чтобы не перебить сохраненные субтитры)
    private var videoSettingsChecked = false

    // Internal
    private var audioOptions = listOf<TrackOption>()
    private var subtitleOptions = listOf<TrackOption>()
    private var currentAudioIndex = 0
    private var currentSubtitleIndex = 0
    private var currentUri: String? = null
    private var lastVideoSize: VideoSize? = null

    /** Размер кадра текущего видео (для подписи стереоформата: Half или Full) */
    val videoSize: VideoSize? get() = lastVideoSize
    var isUserInteracting = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) updateSkipSegment()
        }

    // Состояние воспроизведения при уходе с экрана (onPause), чтобы в onResume
    // не запускать видео, которое пользователь сам поставил на паузу
    var resumePlayWhenReady = true
    private val _playbackEnded = MutableLiveData<Boolean>()
    val playbackEnded: LiveData<Boolean> = _playbackEnded

    private val handler = Handler(Looper.getMainLooper())

    // Player Manager
    private val playerManager: PlayerManager

    // Безопасный доступ к плееру (может быть null, если не инициализирован)
    val player: ExoPlayer? get() = playerManager.exoPlayer
    val isDirectAudioOutput: Boolean get() = playerManager.isDirectAudioOutput
    /** Плеер остановлен в onStop, чтобы освободить HDMI-выход; в onStart его нужно подготовить заново. */
    var stoppedInBackground = false

    // Событие: Плеер был пересоздан (нужно привязать Surface)
    // Плеер нужно закрыть: "Стоп" через MediaSession
    private val _closeRequested = MutableLiveData<Event<Unit>>()
    val closeRequested: LiveData<Event<Unit>> = _closeRequested

    private val _playerRecreatedEvent = MutableLiveData<ExoPlayer>()
    val playerRecreatedEvent: LiveData<ExoPlayer> = _playerRecreatedEvent

    // Флаг для однократного срабатывания Resume при открытии плеера
    var justPlusPlaylist: JustPlusPlaylist? = null
        private set
    private var justPlusReport: JustPlusReportSession? = null
    private data class SessionTrackChoice(val pick: JustPlusTrackLogic.Pick, val reason: String, val mediaIndex: Int)
    private val sessionAudioChoices = mutableMapOf<String, SessionTrackChoice>()
    private val sessionSubtitleChoices = mutableMapOf<String, SessionTrackChoice>()
    private var viewerAudioPick: JustPlusTrackLogic.Pick? = null
    private var viewerSubtitlePick: JustPlusTrackLogic.Pick? = null
    private val habitualVoiceItems = mutableSetOf<String>()
    private var habitualVoiceMemoryGeneration = -1L
    private val seededAudioItems = mutableSetOf<String>()

    private fun resetSessionTrackChoices() {
        sessionAudioChoices.clear()
        sessionSubtitleChoices.clear()
        viewerAudioPick = null
        viewerSubtitlePick = null
        habitualVoiceItems.clear()
        seededAudioItems.clear()
    }

    private fun externalSubtitleIndex(option: TrackOption): Int? =
        option.format?.id?.substringAfterLast(':')?.takeIf { it.startsWith("jp-sub-") }
            ?.removePrefix("jp-sub-")?.toIntOrNull()

    private fun sessionTracks(options: List<TrackOption>, subtitle: Boolean): List<JustPlusTrackLogic.Track> {
        val numbered = options.withIndex().filter { !it.value.isOff && it.value.format != null }
            .let { entries -> if (subtitle) entries.sortedBy { externalSubtitleIndex(it.value)?.plus(1) ?: 0 } else entries }
        return numbered.mapIndexed { index, entry ->
            val option = entry.value
            val format = requireNotNull(option.format)
            val label = option.nameFromMeta?.takeIf { externalSubtitleIndex(option) == null }
                ?: format.label
            val name = label.orEmpty().lowercase(java.util.Locale.ROOT)
            JustPlusTrackLogic.Track(entry.index, index, format.language, label,
                supported = option.group?.isTrackSupported(option.trackIndex) == true,
                selected = option.group?.isTrackSelected(option.trackIndex) == true,
                forced = subtitle && (format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 ||
                    Regex("\\b(forced|signs)\\b").containsMatchIn(name)),
                sdh = subtitle && TrackLogic.isSubtitleSdh(option),
                commentary = !subtitle && (format.roleFlags and C.ROLE_FLAG_COMMENTARY != 0 ||
                    Regex("\\bcommentary\\b").containsMatchIn(name)), subtitle = subtitle)
        }
    }

    private fun applySessionLanguagePreferences(p: Player) {
        val root = justPlusPlaylist?.trackPreferences ?: return
        val builder = p.trackSelectionParameters.buildUpon()
        root.audio.languages?.takeIf { it.isNotEmpty() }?.let { builder.setPreferredAudioLanguages(*it.toTypedArray()) }
        root.subtitle.languages?.let { builder.setPreferredTextLanguages(*it.toTypedArray()) }
        p.trackSelectionParameters = builder.build()
    }

    private fun chooseSessionTrack(item: MediaItem, options: List<TrackOption>, selected: Int, subtitle: Boolean): Int {
        val session = justPlusPlaylist ?: return selected
        val itemPrefs = item.justPlus?.trackPreferences ?: JustPlusTrackPreferences()
        val tracks = sessionTracks(options, subtitle)
        if (tracks.none { it.supported }) return selected
        val choices = if (subtitle) sessionSubtitleChoices else sessionAudioChoices
        val saved = choices[item.uuid]
        val viewer = if (subtitle) viewerSubtitlePick.takeIf { repository.isSubtitleMemoryEnabled() } else viewerAudioPick
        val selectedSubs = if (subtitle) options.withIndex().filter { entry ->
            externalSubtitleIndex(entry.value)?.let { item.subtitles.getOrNull(it)?.selected == true } == true
        }.map { it.index }.toSet() else emptySet()
        val type = if (subtitle) C.TRACK_TYPE_TEXT else C.TRACK_TYPE_AUDIO
        val oldIndex = saved?.let {
            JustPlusTrackLogic.resolvePick(it.pick, tracks, subtitle) ?:
                tracks.firstOrNull { track -> track.index == it.mediaIndex && track.supported &&
                    JustPlusTrackLogic.inferredLanguage(track) == it.pick.language &&
                    track.forced == it.pick.forced && track.sdh == it.pick.sdh &&
                    track.commentary == it.pick.commentary &&
                    (it.pick.label == null || JustPlusTrackLogic.labelMatches(it.pick.label, track.label)) }?.menuIndex
        }
        // При первом открытии применяем контракт, при возврате — ранее выбранную дорожку.
        val fallback = if (subtitle) {
            val mode = repository.getSubtitleAutoMode()
            if (mode == SettingsRepository.SUB_AUTO_DEFAULT) {
                if (rootOrItemLanguages(itemPrefs, session.trackPreferences).isNullOrEmpty()) 0 else selected
            } else TrackLogic.autoSubtitleIndex(options, mode, preferredSubtitleLanguages(),
                audioOptions.getOrNull(currentAudioIndex)?.format?.language,
                repository.isStrictSubtitleLanguageEnabled(), selected) ?: 0
        } else selected
        val memory = if (!subtitle && oldIndex == null && player?.isCurrentMediaItemLive == false) {
            repository.titleDubMemory.get(item.justPlus)?.audio?.takeIf {
                val voice = item.justPlus?.voiceLabel
                (voice == null && it.voiceLabel == null) ||
                    (voice != null && it.voiceLabel != null && JustPlusTrackLogic.labelMatches(it.voiceLabel, voice))
            }
        } else null
        val choice = if (oldIndex != null) JustPlusTrackLogic.Choice(oldIndex, requireNotNull(saved).reason)
        else JustPlusTrackLogic.choose(tracks,
            if (subtitle) itemPrefs.subtitle else itemPrefs.audio,
            if (subtitle) session.trackPreferences.subtitle else session.trackPreferences.audio,
            subtitle, viewer, selectedSubs, fallback, memory,
            preferExplicitSubtitle = subtitle,
            habits = { language -> if (subtitle || player?.isCurrentMediaItemLive != false) emptyList()
                else repository.titleDubMemory.audioHabits(language) })
        if (choice == null) return selected
        val track = tracks.firstOrNull { it.menuIndex == choice.menuIndex }
        choices[item.uuid] = SessionTrackChoice(JustPlusTrackLogic.pick(track, tracks),
            choice.reason, track?.index ?: -1)
        if (choice.menuIndex != selected || (subtitle && choice.menuIndex == 0 &&
            player?.trackSelectionParameters?.disabledTrackTypes?.contains(type) != true)) {
            selectTrackByIndex(type, choice.menuIndex)
        }
        return choice.menuIndex
    }

    private fun rootOrItemLanguages(item: JustPlusTrackPreferences, root: JustPlusTrackPreferences) =
        item.subtitle.languages ?: root.subtitle.languages

    private fun rememberSessionTrack(trackType: Int, index: Int) {
        val item = getPlayingItem() ?: return
        if (justPlusPlaylist == null) return
        val subtitle = trackType == C.TRACK_TYPE_TEXT
        val tracks = sessionTracks(if (subtitle) subtitleOptions else audioOptions, subtitle)
        val track = tracks.firstOrNull { it.menuIndex == index }
        if (track == null && !subtitle) return
        val pick = JustPlusTrackLogic.pick(track, tracks)
        val entry = SessionTrackChoice(pick, "viewer", track?.index ?: -1)
        if (subtitle) {
            viewerSubtitlePick = pick.takeIf { repository.isSubtitleMemoryEnabled() }
            sessionSubtitleChoices[item.uuid] = entry
        } else {
            viewerAudioPick = pick
            sessionAudioChoices[item.uuid] = entry
            if (track != null && track.supported && player?.isCurrentMediaItemLive == false) {
                repository.titleDubMemory.rememberAudio(item.justPlus, track)
            }
        }
    }

    private fun captureSessionTracks(item: MediaItem, tracks: Tracks) {
        if (tracks.isEmpty) return
        fun report(subtitle: Boolean): com.lunaplayer.model.JustPlusTrackReport? {
            val options = if (subtitle) TrackLogic.extractSubtitleTracks(tracks, playerManager.getTrackMetadata())
                else TrackLogic.extractAudioTracks(tracks, playerManager.getTrackMetadata())
            val numbered = sessionTracks(options.first, subtitle)
            if (numbered.none { it.supported }) return null
            val current = numbered.firstOrNull { it.selected }
            val saved = (if (subtitle) sessionSubtitleChoices else sessionAudioChoices)[item.uuid]
            val matches = saved != null && JustPlusTrackLogic.resolvePick(saved.pick, numbered, subtitle) ==
                (current?.menuIndex ?: 0)
            return JustPlusTrackLogic.report(current, numbered, if (matches) saved!!.reason else "player", subtitle)
        }
        val audio = report(false)
        justPlusReport?.updateTracks(item.uuid, audio, report(true))
        if (player?.isPlaying == true && player?.isCurrentMediaItemLive == false) {
            if (habitualVoiceItems.remove(item.uuid) && habitualVoiceMemoryGeneration == repository.audioMemoryGeneration) {
                item.justPlus?.voiceLabel?.let { repository.titleDubMemory.rememberVoice(item.justPlus, it, manual = false) }
            }
            // Записываем автоматический выбор только если привычка действительно совпала
            // с играющей дорожкой и вызывающее приложение не выбрало её явно.
            val decision = sessionAudioChoices[item.uuid]
            if (decision?.reason in setOf("languages", "player") && audio?.chosenBy == decision?.reason &&
                audio?.index == decision?.mediaIndex && seededAudioItems.add(item.uuid)) {
                val options = TrackLogic.extractAudioTracks(tracks, playerManager.getTrackMetadata()).first
                val selected = sessionTracks(options, false).firstOrNull { it.selected && it.supported }
                val language = selected?.let(JustPlusTrackLogic::inferredLanguage)
                if (selected != null && language != null &&
                    repository.titleDubMemory.audioHabits(language).any { JustPlusTrackLogic.labelMatches(it, selected.label) }) {
                    repository.titleDubMemory.rememberAudio(item.justPlus, selected, manual = false)
                }
            }
        }
    }

    private var preferredExternalQuality: String? = null
    private val onlineSegmentFinder by lazy { OnlineSegmentFinder() }
    private var onlineSegmentKey: Pair<String, OnlineSegmentFinder.Key>? = null
    private var onlineSegmentJob: kotlinx.coroutines.Job? = null
    private var onlineSegments = emptyList<OnlineSegmentFinder.Match>()
    private var segmentDiagnostic: String? = null

    private fun segmentLog(message: String) {
        if (segmentDiagnostic == message) return
        segmentDiagnostic = message
        Log.d("LunaSegments", message)
    }
    private var localSegments = emptyList<JustPlusSegments.Segment>()
    private var chapterSegments = emptyList<JustPlusSegments.Segment>()

    private fun resetOnlineSegments() {
        onlineSegmentJob?.cancel()
        onlineSegmentJob = null
        onlineSegmentKey = null
        onlineSegments = emptyList()
        segmentDurationMs = -1L
    }

    private fun loadOnlineSegments(p: Player) {
        val item = getPlayingItem()
        val meta = item?.justPlus
        val id = p.currentMediaItem?.mediaId
        val key = if (repository.isOnlineSegmentSearchEnabled() && item?.uuid == id &&
            p.playbackState == Player.STATE_READY && meta != null) {
            OnlineSegmentFinder.Key.create(meta.imdbId, meta.tmdbId, meta.season, meta.episode, p.duration)
        } else null
        // Во время буферизации не отменяем уже начатый поиск для того же элемента.
        if (p.playbackState != Player.STATE_READY && onlineSegmentKey?.first == id &&
            repository.isOnlineSegmentSearchEnabled()) return
        val lookup = if (id != null && key != null) id to key else null
        if (lookup == onlineSegmentKey) return
        resetOnlineSegments()
        onlineSegmentKey = lookup
        if (lookup == null) return
        Log.d("LunaSegments", "online lookup started")
        onlineSegmentJob = viewModelScope.launch {
            fun publish(found: List<OnlineSegmentFinder.Match>) {
                if (onlineSegmentKey == lookup && player?.currentMediaItem?.mediaId == lookup.first &&
                    repository.isOnlineSegmentSearchEnabled()) {
                    if (onlineSegments != found) {
                        onlineSegments = found
                        segmentDurationMs = -1L
                        updateSkipSegment()
                    }
                }
            }
            val found = onlineSegmentFinder.find(lookup.second, ::publish)
            Log.d("LunaSegments", "online lookup completed: ${found.size} segments")
            publish(found)
        }
    }

    private var chapterKey: Pair<String, Uri>? = null
    private var chapterJob: kotlinx.coroutines.Job? = null
    private var fileChapters = emptyList<FileChapterReader.Chapter>()

    private fun resetFileChapters() {
        chapterJob?.cancel()
        chapterJob = null
        chapterKey = null
        fileChapters = emptyList()
        segmentDurationMs = -1L
    }

    private fun readFileChapters(id: String?, uri: Uri?) {
        val key = if (id != null && uri != null) id to uri else null
        if (key == chapterKey) return
        resetFileChapters()
        chapterKey = key
        if (key == null || key.second.scheme !in setOf("file", "content")) return
        chapterJob = viewModelScope.launch {
            val chapters = withContext(Dispatchers.IO) {
                FileChapterReader.read(getApplication<Application>(), key.second) { ensureActive() }
            }
            if (chapterKey == key && player?.currentMediaItem?.mediaId == key.first &&
                player?.currentMediaItem?.localConfiguration?.uri == key.second) {
                fileChapters = chapters
                segmentDurationMs = -1L
                updateSkipSegment()
            }
        }
    }

    private var segmentJson: String? = null
    private var segmentTimeline = JustPlusSegments.parse(null)
    private var segmentDurationMs = -1L
    private var scaledSegments = emptyList<JustPlusSegments.Segment>()
    private val segmentSkipState = SegmentSkipState()
    private val _segmentMarkers = MutableLiveData<List<JustPlusSegments.Segment>>(emptyList())
    internal val segmentMarkers: LiveData<List<JustPlusSegments.Segment>> = _segmentMarkers
    private data class SkipUndo(val itemId: String, val positionMs: Long)
    private var skipUndo: SkipUndo? = null
    private val _canUndoSkip = MutableLiveData(false)
    val canUndoSkip: LiveData<Boolean> = _canUndoSkip
    private val expireSkipUndo = Runnable { clearSkipUndo() }

    private fun clearSkipUndo() {
        handler.removeCallbacks(expireSkipUndo)
        skipUndo = null
        if (_canUndoSkip.value == true) _canUndoSkip.value = false
    }

    private fun updateSegmentMarkers(value: List<JustPlusSegments.Segment>) {
        if (_segmentMarkers.value != value) _segmentMarkers.value = value
    }
    private val _activeSkipSegment = MutableLiveData<JustPlusSegments.Segment?>(null)
    internal val activeSkipSegment: LiveData<JustPlusSegments.Segment?> = _activeSkipSegment

    private fun setActiveSkipSegment(segment: JustPlusSegments.Segment?) {
        if (_activeSkipSegment.value != segment) _activeSkipSegment.value = segment
    }

    private fun updateSkipSegment(allowAuto: Boolean = false) {
        val p = player
        val id = p?.currentMediaItem?.mediaId
        segmentSkipState.enter(id)
        readFileChapters(id, p?.currentMediaItem?.localConfiguration?.uri)
        if (skipUndo?.itemId != id) clearSkipUndo()
        if (p == null || p.isCurrentMediaItemLive ||
            !p.isCurrentMediaItemSeekable || p.duration <= 0) {
            segmentLog("unavailable: live=${p?.isCurrentMediaItemLive} seekable=${p?.isCurrentMediaItemSeekable} durationKnown=${(p?.duration ?: 0L) > 0}")
            setActiveSkipSegment(null)
            if (onlineSegmentKey != null) resetOnlineSegments()
            updateSegmentMarkers(emptyList())
            return
        }
        loadOnlineSegments(p)
        val json = getPlayingItem()?.justPlus?.segments
        if (segmentJson != json) {
            segmentJson = json
            segmentTimeline = JustPlusSegments.parse(json)
            segmentDurationMs = -1L
        }
        if (segmentDurationMs != p.duration) {
            segmentDurationMs = p.duration
            chapterSegments = FileChapterReader.merge(fileChapters, emptyList(), p.duration)
            localSegments = FileChapterReader.merge(fileChapters, segmentTimeline.scaled(p.duration), p.duration)
            scaledSegments = OnlineSegmentFinder.merge(localSegments, onlineSegments, p.duration)
            Log.d("LunaSegments", "timeline rebuilt: supplied=${segmentTimeline.segments.size} chapters=${fileChapters.size} online=${onlineSegments.size} usable=${scaledSegments.size}")
        }
        updateSegmentMarkers(scaledSegments)
        if (scaledSegments.isEmpty()) {
            val meta = getPlayingItem()?.justPlus
            segmentLog("no segments: justPlus=${meta != null} supplied=${!meta?.segments.isNullOrBlank()} onlineEnabled=${repository.isOnlineSegmentSearchEnabled()} lookupPossible=${onlineSegmentKey != null}")
        } else {
            segmentLog("segments available: count=${scaledSegments.size}")
        }
        if (p.playbackState != Player.STATE_READY || isUserInteracting ||
            _showResumeDialogEvent.value != null || skipUndo != null) {
            setActiveSkipSegment(null)
            return
        }
        val segment = JustPlusSegments.active(scaledSegments, p.currentPosition, p.duration)
        if (segment == null) {
            setActiveSkipSegment(null)
            return
        }
        val mode = repository.getSegmentSkipMode()
        if (mode == SettingsRepository.SEGMENT_SKIP_OFF) {
            setActiveSkipSegment(null)
            return
        }
        // Сильное расхождение длительностей означает другую версию файла.
        // В таком случае даже автоматический режим предлагает кнопку, но не перематывает сам.
        val reference = segmentTimeline.referenceDurationMs
        val fromChapter = segment in chapterSegments
        val online = onlineSegments.firstOrNull { it.segment == segment && segment !in localSegments }
        val reliable = if (online != null) online.votes >= 2 else fromChapter || reference == null ||
            kotlin.math.abs(p.duration.toDouble() - reference) <= reference * 0.1
        if (allowAuto && mode == SettingsRepository.SEGMENT_SKIP_AUTO && reliable &&
            p.isPlaying && segmentSkipState.canAutoSkip(segment)) {
            performSegmentSkip(segment)
        } else {
            if (_activeSkipSegment.value != segment) Log.d("LunaSegments", "show skip: kind=${segment.kind}")
            setActiveSkipSegment(segment)
        }
    }

    private fun performSegmentSkip(segment: JustPlusSegments.Segment) {
        val p = player ?: return
        val id = p.currentMediaItem?.mediaId ?: return
        if (p.currentPosition !in segment.startMs until segment.endMs) return
        segmentSkipState.markSkipped(segment)
        captureJustPlusProgress()
        // Отмена доступна в пределах текущей серии; после перехода не возвращаем старый эпизод.
        skipUndo = SkipUndo(id, p.currentPosition)
        _canUndoSkip.value = true
        handler.removeCallbacks(expireSkipUndo)
        handler.postDelayed(expireSkipUndo, 8000L)
        setActiveSkipSegment(null)
        seekTo(segment.endMs)
    }

    fun skipCurrentSegment() {
        updateSkipSegment()
        _activeSkipSegment.value?.let(::performSegmentSkip)
    }

    fun undoSegmentSkip() {
        val undo = skipUndo ?: return
        val p = player ?: return
        clearSkipUndo()
        if (p.currentMediaItem?.mediaId == undo.itemId) seekTo(undo.positionMs)
    }

    private fun sessionStartPosition(item: MediaItem?, mode: Int): Long {
        val position = item?.startPositionMs ?: 0L
        if (mode == SettingsRepository.RESUME_NEVER) return 0L
        // ask_resume=false означает точное указание позиции вызывающим приложением.
        if (justPlusPlaylist?.askResume == false) return position
        val timeline = JustPlusSegments.parse(item?.justPlus?.segments)
        val duration = timeline.referenceDurationMs ?: return position
        return if (timeline.watchedPosition(position, duration)) 0L else position
    }
    private data class VariantRestore(val id: String, val audioId: String?, val subtitleId: String?)
    private var variantRestore: VariantRestore? = null
    private val justPlusReportTimer = object : Runnable {
        override fun run() {
            if (player?.isPlaying != true) return
            reportJustPlus("interval")
            scheduleJustPlusReport()
        }
    }

    private fun scheduleJustPlusReport() {
        handler.removeCallbacks(justPlusReportTimer)
        val session = justPlusPlaylist ?: return
        if (session.resultCallback != null && session.reportIntervalMs > 0 && player?.isPlaying == true) {
            handler.postDelayed(justPlusReportTimer, session.reportIntervalMs)
        }
    }

    private fun captureJustPlusProgress(completed: Boolean = false) {
        val p = player ?: return
        val media = p.currentMediaItem ?: return
        val duration = if (p.isCurrentMediaItemLive) -1L else p.duration
        val position = if (completed && duration > 0) duration else p.currentPosition
        val item = _currentPlaylist.value?.firstOrNull { it.uuid == media.mediaId }
        if (item != null && justPlusPlaylist != null) {
            justPlusReport?.updateVoice(item.uuid, item.justPlus?.voiceLabel)
            captureSessionTracks(item, p.currentTracks)
        }
        justPlusReport?.record(media.mediaId, media.localConfiguration?.uri?.toString(),
            position, duration, p.isPlaying)
    }

    /** Снимок для плейлиста: читаем журнал, а текущую позицию берём прямо из Player. */
    internal fun playlistProgressPercent(): Map<String, Int> {
        if (isOverallLiveMode()) return emptyMap()
        val result = justPlusReport?.knownProgressPercent()?.toMutableMap() ?: mutableMapOf()
        val p = player ?: return result
        val id = p.currentMediaItem?.mediaId ?: return result
        val percent = if (p.isCurrentMediaItemLive) null
            else JustPlusReportSession.progressPercent(p.currentPosition, p.duration)
        if (percent == null) result.remove(id) else result[id] = percent
        return result
    }

    fun reportJustPlus(reason: String = "user", finish: Boolean = false): Intent? {
        val session = justPlusReport ?: return null
        if (!session.isFinalized) {
            startupTrace("report.capture") { captureJustPlusProgress(completed = reason == "completion") }
        }
        if (finish) handler.removeCallbacks(justPlusReportTimer)
        return startupTrace("report.result") { session.report(getApplication<Application>(), reason, finish) }
    }

    private fun isJustPlusCompleted(): Boolean = player?.playbackState == Player.STATE_ENDED

    private fun finishPreviousJustPlus() {
        if (justPlusReport?.needsFinalReport == true) {
            reportJustPlus(if (isJustPlusCompleted()) "completion" else "user", finish = true)
        }
        justPlusReport = null
        handler.removeCallbacks(justPlusReportTimer)
    }

    private var isFirstItemLoaded = false

    // Позиция из внешнего приложения, о которой нужно спросить (id элемента -> позиция)
    private var pendingExternalPosition: Pair<String, Long>? = null
    private val _showResumeDialogEvent = MutableLiveData<Pair<Long, Long>?>()
    val showResumeDialogEvent: LiveData<Pair<Long, Long>?> = _showResumeDialogEvent

    // Храним хэш настроек при старте
    private var lastSettingsHash = repository.getHardSettingsSignature()

    private val progressUpdater = object : Runnable {
        override fun run() {
            val p = playerManager.exoPlayer ?: return
            retryBudget.onPlaying(p.isPlaying, android.os.SystemClock.elapsedRealtime())
            playerManager.sampleVideoPerformance(p)
            if (p.isPlaying || p.isLoading) {
                if (!isUserInteracting) {
                    _currentPosition.value = p.currentPosition
                }
                updateBufferInfo(p)

                // Если AFR еще не сработал, проверяем формат
                if (!afrAppliedForCurrentItem) {
                    val format = p.videoFormat
                    if (format != null) {
                        updateVideoInfoBadge(format) // Обновляем инфо, а он сам решит, запускать ли детектор
                    }
                }
            }
            updateSkipSegment(allowAuto = true)
            handler.postDelayed(this, 200)
        }
    }

    private fun updateBufferInfo(p: Player) {
        val buffered = p.bufferedPosition
        if (_bufferedPosition.value != buffered) _bufferedPosition.value = buffered

        val ahead = (buffered - p.currentPosition).coerceAtLeast(0L)
        val remaining = if (!p.isCurrentMediaItemLive && p.duration > 0L)
            (p.duration - p.currentPosition).coerceAtLeast(0L) else null
        val target = remaining?.coerceAtMost(NetworkBufferLoadControl.MAX_BUFFER_MS.toLong())
            ?: NetworkBufferLoadControl.MAX_BUFFER_MS.toLong()
        val percent = if (remaining != null && ahead >= remaining) 100 else
            playerManager.getNetworkBufferFillPercent() ?: BufferStats.fillPercent(ahead, target)
        val network = p.currentMediaItem?.localConfiguration?.uri?.scheme?.lowercase() in
            setOf("http", "https", "smb", "rtsp", "ftp")
        val videoBitrate = playerManager.exoPlayer?.videoFormat?.bitrate?.takeIf { it > 0 }?.toLong()
        val stats = BufferStats(ahead, percent, if (network) playerManager.getMeasuredBandwidthBps() else null,
            videoBitrate, p.currentMediaItem?.mediaId,
            if (network) playerManager.getRecentDownloadBytesPerSecond() else null)
        if (_bufferStats.value != stats) _bufferStats.value = stats
        if (_bufferedPercentage.value != percent) _bufferedPercentage.value = percent
    }

    private var playlistRequestedAt: Long? = null
    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED
                )) {
                val state = when (player.playbackState) {
                    Player.STATE_IDLE -> "IDLE"
                    Player.STATE_BUFFERING -> "BUFFERING"
                    Player.STATE_READY -> "READY"
                    Player.STATE_ENDED -> "ENDED"
                    else -> player.playbackState.toString()
                }
                Log.i("LunaPlayback", "state=$state playWhenReady=${player.playWhenReady} " +
                    "isPlaying=${player.isPlaying} suppression=${player.playbackSuppressionReason} " +
                    "positionMs=${player.currentPosition} bufferMs=${player.totalBufferedDuration}")
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            Log.i("LunaPlayback", "playWhenReady=$playWhenReady reason=$reason")
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playerManager.resetVideoFrameSample()
            retryBudget.onPlaying(isPlaying, android.os.SystemClock.elapsedRealtime())
            _isPlaying.value = isPlaying
            captureJustPlusProgress()
            scheduleJustPlusReport()
            updateProgressUpdaterState()
        }

        // На паузе буфер продолжает загружаться: обновляем его, пока идет загрузка
        override fun onIsLoadingChanged(isLoading: Boolean) {
            updateProgressUpdaterState()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _isBuffering.value = (playbackState == Player.STATE_BUFFERING)
            updateLoadingArtwork()
            if (playbackState == Player.STATE_READY) {
                if (_fatalError.value != null) _fatalError.value = null
                recoveringMediaId = null
                _duration.value = player?.duration
                // После буферизации или старта обновляем инфо
                player?.videoFormat?.let { updateVideoInfoBadge(it) }
            }
            updateSkipSegment()
            captureJustPlusProgress(completed = playbackState == Player.STATE_ENDED)
            if (playbackState == Player.STATE_ENDED) _playbackEnded.value = true
            updateProgressUpdaterState()
            val isCurrentItemLive = player?.isCurrentMediaItemLive ?: false
            _isLive.value = isCurrentItemLive
            // Ускоренный эфир упирается в край трансляции: скорость по умолчанию к нему не применяем
            if (speedFromDefault) {
                val target = if (isCurrentItemLive) 1.0f else repository.getDefaultPlaybackSpeed()
                if (_playbackSpeed.value != target) applyPlaybackSpeed(target)
            }
            if (isCurrentItemLive) _isSessionLive.value = true
        }

        override fun onPlayerError(error: PlaybackException) {
            // Код и тип причины помогают отделить сбой декодера от сети. Без URI и заголовков.
            Log.w("LunaCodec", "playback error=${error.errorCodeName}, cause=${error.cause?.javaClass?.simpleName}")
            if (tryRecoverFromError(error)) {
                return
            }
            _loadingArtworkItemId.value = null
            captureJustPlusProgress()
            justPlusReport?.markError(error.localizedMessage ?: error.errorCodeName)
            recoveringMediaId = null
            _fatalError.value = error
            _isPlaying.value = false
        }

        override fun onMediaItemTransition(mediaItem: Media3MediaItem?, reason: Int) {
            val recoveryId = recoveringMediaId
            recoveringMediaId = null
            if (PlaybackRecovery.isSameItemReload(recoveryId, mediaItem?.mediaId,
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)) {
                // То же видео после перезагрузки плейлиста - ничего не сбрасываем.
                return
            }
            retryBudget.enter(mediaItem?.mediaId)
            if (_fatalError.value != null) _fatalError.value = null
            setActiveSkipSegment(null)
            handleMediaItemTransition(mediaItem)
            updateLoadingArtwork()
            updateSkipSegment()
            captureJustPlusProgress()
        }

        override fun onRenderedFirstFrame() {
            playlistRequestedAt?.let { requestedAt ->
                val p = player
                Log.i("LunaStartup", "video.firstFrame: playlistMs=${android.os.SystemClock.elapsedRealtime() - requestedAt} " +
                    "positionMs=${p?.currentPosition} bufferMs=${p?.totalBufferedDuration} " +
                    "state=${p?.playbackState} playWhenReady=${p?.playWhenReady} isPlaying=${p?.isPlaying}")
                playlistRequestedAt = null
            }
            // A decoded frame can arrive while the player is still BUFFERING.
            // Keep the startup screen until READY (also supports audio-only playback).
            updateLoadingArtwork()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            handleVideoSizeChanged(videoSize)
        }

        override fun onTracksChanged(tracks: Tracks) {
            updateTracksInfo(tracks)
        }

        override fun onCues(cueGroup: CueGroup) {
            _cues.value = cueGroup.cues
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            playerManager.resetVideoFrameSample()
            Log.i("LunaPlayback", "discontinuity reason=$reason oldPositionMs=${oldPosition.positionMs} " +
                "newPositionMs=${newPosition.positionMs}")
            val oldId = oldPosition.mediaItem?.mediaId
            val newId = newPosition.mediaItem?.mediaId
            if (oldId != newId || reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                justPlusReport?.leave(oldId, oldPosition.positionMs,
                    reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
            }
            captureJustPlusProgress()
            updateSkipSegment()
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                // При перемотке просто останавливаем текущий процесс детекции, если он был запущен.
                fpsDetector.stop(player)
            }
        }
    }

    init {
        playerManager = startupTrace("model.manager") { PlayerManager(application, playerListener) }

        // Подписываемся на создание нового плеера
        playerManager.onPlayerCreated = { newPlayer ->
            // Новый плеер (и пересозданный после смены настроек) идет с выбранной скоростью
            newPlayer.setPlaybackSpeed(_playbackSpeed.value ?: 1.0f)
            applySessionLanguagePreferences(newPlayer)
            _playerRecreatedEvent.postValue(newPlayer)
            // Принудительно обновляем UI состояние
            _isPlaying.postValue(newPlayer.isPlaying)
            _duration.postValue(newPlayer.duration)
        }

        playerManager.videoStatisticsEnabled = repository.isVideoStatisticsEnabled()
        playerManager.onVideoStatisticsChanged = { _videoStatistics.value = it }
        playerManager.onVideoFormatChanged = { format ->
            updateVideoInfoBadge(format)
        }

        playerManager.onMetadataAvailable = {
            // Метаданные из файла (MKV/MP4) готовы. Обновляем треки.
            handler.post {
                player?.currentTracks?.let { updateTracksInfo(it) }
            }
        }

        playerManager.onAudioOutputFormatChanged = { info ->
            _audioOutputInfo.postValue(info)
        }
        playerManager.onTunnelingChanged = { _tunnelingActive.postValue(it) }
        playerManager.onStopRequested = { _closeRequested.value = Event(Unit) }

        // Инициализируем плеер сразу
        startupTrace("model.initializePlayer") { playerManager.initializePlayer(deferMediaSession = true) }

        _aspectRatioMode.value?.ratio?.let { _videoAspectRatio.value = it }
    }

    fun publishMediaSession() = playerManager.publishMediaSession()

    private fun updateProgressUpdaterState() {
        val p = playerManager.exoPlayer ?: return
        val shouldRun = p.isPlaying || p.isLoading || p.playbackState == Player.STATE_BUFFERING

        handler.removeCallbacks(progressUpdater)
        if (shouldRun) {
            handler.post(progressUpdater)
        } else {
            // Последнее значение после остановки загрузки (на паузе буфер мог дозаполниться)
            updateBufferInfo(p)
            updateSkipSegment()
        }
    }

    private fun tryRecoverFromError(error: PlaybackException): Boolean {
        val p = player ?: return false
        val cause = error.cause
        val TAG = "LunaRecovery"
        retryBudget.enter(p.currentMediaItem?.mediaId)

        // Перехват застрявшего HLS плейлиста с общим бюджетом сетевых повторов.
        if (cause is HlsPlaylistTracker.PlaylistStuckException) {
            if (!retryBudget.tryAcquire()) {
                Log.w(TAG, "HLS stuck: retry budget exhausted")
                return false
            }
            Log.w(TAG, "HLS stuck: retry ${retryBudget.attempts}/${PlaybackRetryBudget.MAX_ATTEMPTS}, live=${p.isCurrentMediaItemLive}")
            val target = PlaybackRecovery.target(p.currentMediaItemIndex, p.currentPosition,
                p.isCurrentMediaItemLive, p.playWhenReady)
            p.seekTo(target.index, target.positionMs)
            p.playWhenReady = target.shouldPlay
            p.prepare()
            return true
        }

        // Универсальный перехват IO и сетевых ошибок (MKV/MP4/HLS)
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) {

            if (retryBudget.tryAcquire()) {
                Log.w(TAG, "IO ${error.errorCodeName}: retry ${retryBudget.attempts}/${PlaybackRetryBudget.MAX_ATTEMPTS}, live=${p.isCurrentMediaItemLive}")

                val target = PlaybackRecovery.target(p.currentMediaItemIndex, p.currentPosition,
                    p.isCurrentMediaItemLive, p.playWhenReady)

                // Собираем новый список MediaItem
                val newItems = mutableListOf<Media3MediaItem>()
                for (i in 0 until p.mediaItemCount) {
                    newItems.add(p.getMediaItemAt(i))
                }

                // Переподготавливаем плеер и возвращаем его на то же место
                recoveringMediaId = p.currentMediaItem?.mediaId
                playerManager.reloadMediaItems(newItems, target.index, target.positionMs, target.shouldPlay)
                return true
            }
            Log.w(TAG, "IO ${error.errorCodeName}: retry budget exhausted")
        }

        // Попытка восстановления: Неверно определенный контейнер (скрытый HLS/DASH)
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) {
            val currentItem = p.currentMediaItem
            val originalUri = currentItem?.localConfiguration?.uri

            if (originalUri != null) {
                // Тип от сервера (Content-Type, расширение после редиректов). Если сервер его не сообщил,
                // а файл не похож на обычное видео, один раз пробуем HLS (ссылки балансеров без .m3u8)
                val resolvedMimeType = playerManager.getResolvedMimeType(originalUri)
                    ?: MimeTypes.APPLICATION_M3U8.takeIf {
                        StreamTypeLogic.shouldTryHls(originalUri.path) && hlsFallbackTried.add(currentItem.mediaId)
                    }

                if (resolvedMimeType != null && currentItem.localConfiguration?.mimeType != resolvedMimeType) {

                    // ВАЖНО: Чтобы ExoPlayer гарантированно пересоздал MediaSource (например, сменил
                    // ProgressiveMediaSource на HlsMediaSource), нам нужно пересобрать весь плейлист.
                    // Метод replaceMediaItem может не сработать, если URI остался прежним.

                    val currentIndex = p.currentMediaItemIndex
                    val currentPos = p.currentPosition

                    // Собираем новый список MediaItem
                    val newItems = mutableListOf<Media3MediaItem>()
                    for (i in 0 until p.mediaItemCount) {
                        val item = p.getMediaItemAt(i)
                        if (i == currentIndex) {
                            // Подменяем MimeType только у проблемного элемента
                            newItems.add(
                                item.buildUpon()
                                    .setMimeType(resolvedMimeType)
                                    .build()
                            )
                        } else {
                            newItems.add(item)
                        }
                    }

                    // Полностью перезагружаем плейлист в плеер
                    recoveringMediaId = p.currentMediaItem?.mediaId
                    playerManager.reloadMediaItems(newItems, currentIndex, currentPos, p.playWhenReady)

                    return true // Успешно перехватили и исправили
                }
            }
        }

        if (error !is ExoPlaybackException || error.type != ExoPlaybackException.TYPE_RENDERER) {
            return false
        }

        val rendererIndex = error.rendererIndex
        if (rendererIndex == C.INDEX_UNSET) return false

        player?.let { p ->
            val trackType = p.getRendererType(rendererIndex)

            when (trackType) {
                C.TRACK_TYPE_VIDEO -> {
                    _videoDisabledError.postValue(error)
                    _toastMessage.postValue(getString(R.string.error_video_decoder))

                    // Отключаем проблемный трек
                    val parameters = p.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(trackType, true)
                        .build()
                    p.trackSelectionParameters = parameters

                }
                C.TRACK_TYPE_AUDIO -> {
                    val hint = if (audioOptions.size > 2) getString(R.string.error_audio_disabled_hint, "${error.errorCodeName}: ${error.message}")
                    else getString(R.string.error_audio_disabled, "${error.errorCodeName}: ${error.message}")
                    _toastMessage.postValue(hint)
                    selectTrackByIndex(C.TRACK_TYPE_AUDIO, 0) // Выкл
                }
                else -> {
                    return false
                }
            }

            // Перезапускаем воспроизведение
            p.seekTo(p.currentMediaItemIndex, p.currentPosition)
            p.prepare()
            p.play()
        }
        return true
    }

    private fun handleMediaItemTransition(mediaItem: Media3MediaItem?) {
        videoBadgeParts = null
        _videoResolution.value = ""
        afrAppliedForCurrentItem = false
        fpsDetector.stop(player)
        fpsDetector.reset() // Сброс для нового видео

        // Сбрасываем отложенные ID дорожек при переходе на новое видео
        pendingAudioId = null
        pendingSubtitleId = null
        variantRestore?.takeIf { it.id == mediaItem?.mediaId }?.let {
            pendingAudioId = it.audioId
            pendingSubtitleId = it.subtitleId
            variantRestore = null
        }
        audioChosenByUser = false
        audioChoicePendingStat = false
        audioTrackResolved = false
        subtitleResolved = false
        videoSettingsChecked = false

        player?.let { p ->
            val title = mediaItem?.mediaMetadata?.title?.toString()
            currentUri = mediaItem?.localConfiguration?.uri?.toString()
            _videoTitle.value = title ?: mediaItem?.localConfiguration?.uri?.lastPathSegment

            _hasPrevious.value = p.hasPreviousMediaItem()
            _hasNext.value = p.hasNextMediaItem()
            _playlistSize.value = p.mediaItemCount
            _currentWindowIndex.value = p.currentMediaItemIndex
            _currentQualityName.value = getPlayingItem()?.let(JustPlusVariantLogic::currentQuality)?.label ?: "Auto"

            // Сбрасываем ошибку видео при ЛЮБОМ переходе
            _videoDisabledError.value = null

            // ВАЖНО: Принудительно включаем видео обратно, если оно было отключено из-за ошибки
            // Это нужно делать здесь, так как автоматический переход на следующий трек
            // не вызывает playPlaylistItem, но вызывает этот колбэк.
            val builder = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
            // A text override/disabled flag belongs to the old item. Restore the
            // new item's saved or remembered choice only after its tracks arrive.
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            if (!repository.isSubtitleMemoryEnabled()) viewerSubtitlePick = null
            if (justPlusPlaylist != null) {
                builder.clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            }
            val params = builder.build()
            p.trackSelectionParameters = params

            if (_isM3uPlaylist.value == true && currentUri != null) {
                repository.setLastPlayedChannelUri(currentUri)
            }
            // Новая серия сразу заменяет запись истории источника
            updateWatchHistory()

            // Инфопанель при смене элемента: по настройке или в эфирном режиме
            if (p.mediaItemCount > 1 && (repository.isShowInfoOnTrackChange() || isOverallLiveMode())) {
                _showInfoPanelEvent.value = Event(Unit)
            }

            if (justPlusPlaylist != null) {
                // В сессионном режиме не читаем локальный прогресс и выбор дорожек по URI.
                videoSettingsChecked = true
                isFirstItemLoaded = true
                return@let
            }
            val uri = currentUri
            val itemId = mediaItem?.mediaId
            if (uri != null) {
                viewModelScope.launch {
                    val saved = repository.getVideoSettings(uri)
                    if (justPlusPlaylist != null || player?.currentMediaItem?.mediaId != itemId) return@launch
                    if (saved != null) {
                        // Сохраняем ID из базы как отложенные
                        pendingAudioId = saved.audioTrackId
                        if (!subtitleResolved) pendingSubtitleId = saved.subtitleTrackId

                    }
                    videoSettingsChecked = true
                    // Дорожки могли прийти раньше настроек: применяем автовключение субтитров сейчас
                    if (!subtitleResolved) {
                        player?.let { updateTracksInfo(it.currentTracks) }
                    }
                    if (!isFirstItemLoaded) {
                        handleResumeLogic(saved)
                    }
                    // Помечаем, что первое видео обработавано.
                    isFirstItemLoaded = true
                }
            } else {
                videoSettingsChecked = true
            }
        }
    }

    /**
     * Продолжение просмотра для первого элемента.
     * Позиция из внешнего приложения (интент) приоритетнее сохраненной в плеере: при режиме
     * "Применять сразу" плеер уже стартовал с нее, при режиме "Спрашивать" - показываем диалог.
     * Сохраненная позиция используется, только если приложение позицию не передало.
     */
    private fun handleResumeLogic(settings: VideoSettings?) {
        if (player?.isCurrentMediaItemLive == true) {
            pendingExternalPosition = null
            return
        }

        val playingId = player?.currentMediaItem?.mediaId
        val external = pendingExternalPosition?.takeIf { it.first == playingId }?.second
        pendingExternalPosition = null

        val knownDuration = player?.duration?.takeIf { it > 0 && it != C.TIME_UNSET }
        if (external != null) {
            val duration = settings?.duration?.takeIf { it > 0 } ?: knownDuration ?: 0L
            if (isResumePositionMeaningful(external, duration)) {
                player?.pause()
                _showResumeDialogEvent.postValue(Pair(external, duration))
            }
            return
        }

        val currentIndex = player?.currentMediaItemIndex ?: -1
        val intentPos = if (currentIndex != -1) {
            _currentPlaylist.value?.getOrNull(currentIndex)?.startPositionMs ?: 0L
        } else 0L
        val resumeMode = repository.getResumeMode()
        // Если в интенте была позиция (не 0), игнорируем БД
        if (settings == null || intentPos > 0 || resumeMode == SettingsRepository.RESUME_NEVER) return

        val savedPos = settings.lastPosition
        val totalDur = settings.duration
        if (!isResumePositionMeaningful(savedPos, totalDur)) return

        // Применяем режим
        when (resumeMode) {
            SettingsRepository.RESUME_ALWAYS -> {
                seekTo(savedPos)
            }
            SettingsRepository.RESUME_ASK -> {
                player?.pause()
                _showResumeDialogEvent.postValue(Pair(savedPos, totalDur))
            }
        }
    }

    // Правило 95% или менее 5 секунд прогресса - начинаем с 0
    private fun isResumePositionMeaningful(position: Long, duration: Long): Boolean {
        if (position < 5000L) return false
        if (duration > 0 && position.toFloat() / duration.toFloat() > 0.95f) return false
        return true
    }

    fun resumePlayback(position: Long) {
        seekTo(position)
        player?.play()
        _showResumeDialogEvent.value = null
        updateSkipSegment()
    }

    fun cancelResume() {
        player?.play()
        _showResumeDialogEvent.value = null
        updateSkipSegment()
    }

    private fun updateVideoInfoBadge(format: Format) {
        // Используем сохраненный FPS, если он есть
        var fps = fpsDetector.detectedFrameRate ?: format.frameRate

        if (fps <= 0f) {
            fps = tryGetFpsFromDeepSources()
        }

        val parts = MediaFormatHelper.videoBadgeParts(format, fps)
        if (videoBadgeParts != parts) {
            videoBadgeParts = parts
            _videoResolution.postValue(parts.shortLabel())
        }

        // ЛОГИКА ТРИГГЕРА AFR
        if (!afrAppliedForCurrentItem) {
            if (fps > 0f) {
                afrAppliedForCurrentItem = true
                val finalFormat = format.buildUpon().setFrameRate(fps).build()
                _afrTriggerEvent.postValue(finalFormat)
            } else {
                player?.let { p ->
                    fpsDetector.start(
                        player = p,
                        handler = handler,
                        onSuccess = { detectedFps, currentFormat ->
                            val updatedFormat = currentFormat.buildUpon().setFrameRate(detectedFps).build()
                            updateVideoInfoBadge(updatedFormat)
                        },
                        onVfrDetected = {
                            afrAppliedForCurrentItem = true
                        }
                    )
                }
            }
        }
    }

    private fun tryGetFpsFromDeepSources(): Float {
        val p = player ?: return -1f
        val manifest = p.currentManifest
        if (manifest is HlsManifest) {
            manifest.multivariantPlaylist.variants.forEach { variant ->
                if (variant.format.id == p.videoFormat?.id ||
                    (variant.format.width == p.videoFormat?.width && variant.format.height == p.videoFormat?.height)) {
                    if (variant.format.frameRate > 0) return variant.format.frameRate
                }
            }
        }
        if (manifest is DashManifest && manifest.periodCount > 0) {
            val period = manifest.getPeriod(0)
            period.adaptationSets.forEach { set ->
                if (set.type == C.TRACK_TYPE_VIDEO) {
                    set.representations.forEach { rep ->
                        if (rep.format.frameRate > 0) return rep.format.frameRate
                    }
                }
            }
        }
        val tracks = p.currentTracks
        tracks.groups.forEach { group ->
            if (group.type == C.TRACK_TYPE_VIDEO) {
                for (i in 0 until group.length) {
                    val f = group.getTrackFormat(i)
                    if (f.frameRate > 0) return f.frameRate
                }
            }
        }
        return -1f
    }

    private fun handleVideoSizeChanged(videoSize: VideoSize) {
        lastVideoSize = videoSize
        if (videoSize.height > 0) {
            val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
            naturalAspectRatio = ratio
            _videoAspectRatio.postValue(_aspectRatioMode.value?.ratio ?: ratio)
        }

    }

    private fun updateTracksInfo(tracks: Tracks) {
        val metadata = playerManager.getTrackMetadata()

        val sessionItem = getPlayingItem()?.takeIf { justPlusPlaylist != null }
        if (sessionItem != null) {
            val (audio, audioIdx) = TrackLogic.extractAudioTracks(tracks, metadata)
            val (subs, subIdx) = TrackLogic.extractSubtitleTracks(tracks, metadata)
            audioOptions = audio
            subtitleOptions = subs
            currentAudioIndex = chooseSessionTrack(sessionItem, audio, audioIdx, false)
            _currentAudioTrack.postValue(audio.getOrNull(currentAudioIndex))
            currentSubtitleIndex = chooseSessionTrack(sessionItem, subs, subIdx, true)
            pendingSubtitleLabel?.let { label ->
                val found = subs.indexOfLast { it.format?.label == label && it.format?.language == "ext" }
                if (found >= 0) {
                    pendingSubtitleLabel = null
                    selectTrackByIndex(C.TRACK_TYPE_TEXT, found, fromUser = true)
                    currentSubtitleIndex = found
                }
            }
            _currentSubtitleTrack.postValue(subs.getOrNull(currentSubtitleIndex))
            captureSessionTracks(sessionItem, tracks)
        } else {
        // 1. Аудио
        val (audio, audioIdx) = TrackLogic.extractAudioTracks(tracks, metadata)
        audioOptions = audio
        // Пытаемся применить отложенную аудиодорожку
        var finalAudioIdx = audioIdx
        pendingAudioId?.let { id ->
            val foundIdx = if (id == "disabled") 0 else audioOptions.indexOfFirst { it.format?.id == id }
            if (foundIdx != -1) {
                finalAudioIdx = foundIdx
                selectTrackByIndex(C.TRACK_TYPE_AUDIO, foundIdx)
                audioTrackResolved = true
            }
        }
        // Иначе ищем дорожку, выбранную в этом плейлисте, а затем (экспериментально) среди наиболее используемых.
        // Пока не нашли, пробуем при каждом обновлении: названия из метаданных файла приходят позже
        if (!audioTrackResolved && !audioChosenByUser) {
            findRememberedAudioTrackIndex()?.let { idx ->
                audioTrackResolved = true
                if (idx != finalAudioIdx) {
                    finalAudioIdx = idx
                    selectTrackByIndex(C.TRACK_TYPE_AUDIO, idx)
                }
            }
        }
        currentAudioIndex = finalAudioIdx
        _currentAudioTrack.postValue(audioOptions.getOrNull(currentAudioIndex))

        // 2. Субтитры
        val (subs, subIdx) = TrackLogic.extractSubtitleTracks(tracks, metadata)
        subtitleOptions = subs
        // Пытаемся применить отложенные субтитры
        var finalSubIdx = subIdx
        pendingSubtitleLabel?.let { label ->
            // Только что добавленные субтитры: последняя внешняя дорожка с этим названием
            val foundIdx = subtitleOptions.indexOfLast { it.format?.language == "ext" && it.format?.label == label }
            if (foundIdx != -1) {
                pendingSubtitleLabel = null
                pendingSubtitleId = null
                subtitleResolved = true
                finalSubIdx = foundIdx
                selectTrackByIndex(C.TRACK_TYPE_TEXT, foundIdx)
            }
        }
        pendingSubtitleId?.let { id ->
            // Специальная обработка для "Выкл"
            if (id == "disabled") {
                finalSubIdx = 0
                subtitleResolved = true
                selectTrackByIndex(C.TRACK_TYPE_TEXT, 0)
            } else {
                val foundIdx = subtitleOptions.indexOfFirst { it.format?.id == id }
                if (foundIdx != -1) {
                    finalSubIdx = foundIdx
                    subtitleResolved = true
                    selectTrackByIndex(C.TRACK_TYPE_TEXT, foundIdx)
                }
            }
        }
        // A missing saved ID should not prevent fallback once text tracks are available.
        if (videoSettingsChecked && subtitleOptions.any { !it.isOff }) pendingSubtitleId = null
        // Автовключение субтитров по настройке: один раз на видео, если субтитры не сохранены для него.
        // Ждем появления дорожек субтитров: в HLS они могут прийти позже видео и звука
        if (!subtitleResolved && videoSettingsChecked && pendingSubtitleId == null && pendingSubtitleLabel == null &&
            subtitleOptions.any { !it.isOff }
        ) {
            subtitleResolved = true
            val remembered = viewerSubtitlePick.takeIf { repository.isSubtitleMemoryEnabled() }
                ?.let { JustPlusTrackLogic.resolvePick(it, sessionTracks(subtitleOptions, true), true) }
            val audioLang = audioOptions.getOrNull(finalAudioIdx)?.format?.language
            val next = remembered ?: TrackLogic.autoSubtitleIndex(subtitleOptions,
                repository.getSubtitleAutoMode(), preferredSubtitleLanguages(), audioLang,
                repository.isStrictSubtitleLanguageEnabled(), finalSubIdx)
            if (next != null && (next != finalSubIdx ||
                    (subtitleOptions.getOrNull(next)?.isOff == true &&
                        player?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) != true))) {
                finalSubIdx = next
                selectTrackByIndex(C.TRACK_TYPE_TEXT, next)
            }
        }
        currentSubtitleIndex = finalSubIdx
        _currentSubtitleTrack.postValue(subtitleOptions.getOrNull(currentSubtitleIndex))

        // Очищаем отложенные ID, так как мы их уже применили (или не нашли).
        // Пустой список дорожек приходит при перезагрузке источника - ждем настоящий
        if (!tracks.isEmpty) {
            pendingAudioId = null
            if (subtitleResolved) pendingSubtitleId = null
        }

        }

        // 3. Видео (Quality)
        val item = getPlayingItem()
        val externalQualities = item?.let(JustPlusVariantLogic::sortedQualities).orEmpty()
        val videoOptions = if (externalQualities.isNotEmpty()) {
            externalQualities.map { quality ->
                VideoQualityOption(quality.label, 0, JustPlusVariantLogic.resolution(quality.label) ?: 0,
                    0, null, -1, externalLabel = quality.label)
            }
        } else TrackLogic.extractVideoTracks(tracks)
        _videoQualityOptions.postValue(videoOptions)
        // Пустой список приходит при перезагрузке источника - кнопки не прячем, чтобы не мигали
        if (!tracks.isEmpty) {
            _trackCounts.postValue(
                TrackCounts(
                    video = videoOptions.count { !it.isAuto },
                    audio = maxOf(audioOptions.count { !it.isOff }, item?.justPlus?.voices?.size ?: 0),
                    subtitles = subtitleOptions.count { !it.isOff }
                )
            )
        }

    }

    // --- Player Controls ---
    fun seekForward() = playerManager.seekForward()
    fun seekBack() = playerManager.seekBack()
    fun seekTo(pos: Long) {
        player?.seekTo(pos)
        _currentPosition.value = pos
    }
    fun togglePlayPause() {
        // Явная команда пользователя после фатальной ошибки начинает новый цикл попыток.
        if (_fatalError.value != null && player?.playbackState == Player.STATE_IDLE) {
            retryBudget.reset()
            recoveringMediaId = null
            _fatalError.value = null
        }
        playerManager.togglePlayPause()
    }
    fun nextTrack() { if (player?.hasNextMediaItem() == true) player!!.seekToNextMediaItem() }
    fun prevTrack() { if (player?.hasPreviousMediaItem() == true) player!!.seekToPreviousMediaItem() }

    fun setPlaybackSpeed(speed: Float) {
        speedFromDefault = false
        applyPlaybackSpeed(speed)
    }

    private fun applyPlaybackSpeed(speed: Float) {
        _playbackSpeed.value = speed
        player?.setPlaybackSpeed(speed)
    }

    /** Своя скорость с ползунка: запоминаем и сразу применяем. */
    fun setCustomPlaybackSpeed(speed: Float) {
        val normalized = PlaybackSpeed.normalize(speed)
        repository.setCustomPlaybackSpeed(normalized)
        setPlaybackSpeed(normalized)
    }

    fun getCustomPlaybackSpeed(): Float = repository.getCustomPlaybackSpeed()

    /** Скорость по умолчанию (долгое нажатие в меню скорости). */
    fun setDefaultPlaybackSpeed(speed: Float) = repository.setDefaultPlaybackSpeed(speed)

    fun setResizeMode(mode: ResizeMode) {
        _resizeMode.value = mode
        // Если включено запоминание - сохраняем
        if (repository.isRememberZoomEnabled()) {
            repository.setGlobalResizeMode(mode.ordinal)
        }
    }

    fun setZoomScale(percent: Int) {
        val newScale = percent.coerceIn(100, 200) // Ограничиваем от 100% до 200%
        repository.setZoomScalePercent(newScale)
        _zoomScale.value = newScale
        _resizeMode.value = ResizeMode.SCALE
        // Если включено запоминание - сохраняем режим SCALE
        if (repository.isRememberZoomEnabled()) {
            repository.setGlobalResizeMode(ResizeMode.SCALE.ordinal)
        }
    }

    /**
     * Загружает медиа из интента/настроек. Одна ссылка на .m3u/.m3u8 проверяется на плейлист M3U
     * (без повторного запроса для HLS), остальное загружается как раньше, сразу.
     */
    fun loadJustPlusPlaylist(playlist: JustPlusPlaylist) {
        playlistRequestedAt = android.os.SystemClock.elapsedRealtime()
        loadMediaJob?.cancel()
        finishPreviousJustPlus()
        justPlusPlaylist = playlist
        resetSessionTrackChoices()
        justPlusReport = JustPlusReportSession(playlist)
        preferredExternalQuality = null
        variantRestore = null
        setHistorySource(null)
        // Внешний плейлист не разворачиваем как M3U: его индексы принадлежат LAMPA.
        val preferred by lazy { preferredVoiceLanguages() }
        habitualVoiceMemoryGeneration = repository.audioMemoryGeneration
        val resolved = startupTrace("intent.resolveVoices") {
            val memory by lazy { repository.titleDubMemory.voiceSnapshot() }
            playlist.items.map { item ->
                // Explicit caller selection and single-voice items need no preference lookup.
                val voices = item.justPlus?.voices.orEmpty()
                if (voices.size < 2 || voices.any { it.selected }) return@map item
                val (choice, habitual) = JustPlusVariantLogic.initialVoice(item, memory.get(item.justPlus),
                    preferred, memory::habits)
                if (habitual) habitualVoiceItems.add(choice.uuid)
                choice
            }
        }
        startupTrace("intent.loadPlaylist") { loadPlaylist(resolved, playlist.startIndex) }
        scheduleJustPlusReport()
    }

    private fun preferredVoiceLanguages(): List<String> {
        val raw = when (val pref = repository.getPreferredAudioLang()) {
            SettingsRepository.TRACK_DEFAULT -> emptyList()
            SettingsRepository.TRACK_DEVICE -> {
                val locales = LocaleListCompat.getAdjustedDefault()
                (0 until locales.size()).mapNotNull { locales.get(it)?.language }
            }
            else -> listOf(pref)
        }
        return raw.mapNotNull(JustPlusTrackLogic::normalizeLanguage).distinct()
    }

    private fun sessionResumeMode(): Int = when (justPlusPlaylist?.askResume) {
        true -> SettingsRepository.RESUME_ASK
        false -> SettingsRepository.RESUME_ALWAYS
        null -> repository.getResumeMode()
    }

    fun loadMedia(items: List<MediaItem>, startIndex: Int, forceM3uProbe: Boolean = false) {
        playlistRequestedAt = android.os.SystemClock.elapsedRealtime()
        loadMediaJob?.cancel()
        finishPreviousJustPlus()
        justPlusPlaylist = null
        resetSessionTrackChoices()
        playerManager.updateTrackSelectionParameters()
        preferredExternalQuality = null
        variantRestore = null
        if (items.size != 1 || (!forceM3uProbe && !playerManager.isM3uCandidate(items))) {
            loadPlaylist(items, startIndex)
            return
        }
        loadMediaJob = viewModelScope.launch {
            val expanded = playerManager.expandM3u(items, forceM3uProbe)
            if (expanded != null) {
                // Последний канал восстанавливаем только по точному URI
                val lastUri = repository.getLastPlayedChannelUri()
                val lastIndex = if (lastUri != null) expanded.indexOfFirst { it.uri.toString() == lastUri } else -1
                loadPlaylist(expanded, lastIndex.coerceAtLeast(0), isM3u = true)
            } else {
                loadPlaylist(items, startIndex)
            }
        }
    }

    fun loadPlaylist(items: List<MediaItem>, startIndex: Int, isM3u: Boolean = false) {
        val indexedItems = PlaylistNavigationLogic.indexItems(items)
        hlsFallbackTried.clear()
        retryBudget.reset()
        recoveringMediaId = null
        _fatalError.value = null
        _playbackEnded.value = false
        preparedArtworkId = null
        _loadingArtworkItemId.value = null
        segmentSkipState.reset()
        resetOnlineSegments()
        resetFileChapters()
        clearSkipUndo()
        updateSegmentMarkers(emptyList())
        setActiveSkipSegment(null)
        _showResumeDialogEvent.value = null
        _currentPlaylist.value = indexedItems
        _isM3uPlaylist.value = isM3u
        _isSessionLive.value = false
        stopZap()

        _playlistUiState.value = PlaylistNavigationLogic.initialState(indexedItems, startIndex)

        resumePlayWhenReady = true // Новый плейлист всегда стартует
        val startItem = indexedItems.getOrNull(startIndex)
        var startPos = startItem?.startPositionMs ?: 0L
        pendingExternalPosition = null
        sessionAudioSignature = null // Новый плейлист - выбор дорожки начинается заново
        isFirstItemLoaded = false // Продолжение просмотра - для первого элемента нового плейлиста
        val session = justPlusPlaylist
        if (session != null) startPos = sessionStartPosition(startItem, sessionResumeMode())
        val sessionAsk = session != null && sessionResumeMode() == SettingsRepository.RESUME_ASK && startPos >= 30_000L
        val sessionPosition = startPos
        if (session != null) {
            if (sessionResumeMode() != SettingsRepository.RESUME_ALWAYS) startPos = 0L
        } else if (startItem != null && startPos > 0 &&
            repository.getExternalPositionMode() == SettingsRepository.EXTERNAL_POSITION_ASK
        ) {
            // Позицию из приложения не применяем сразу, а предлагаем в диалоге продолжения
            pendingExternalPosition = startItem.uuid to startPos
            startPos = 0L
        }
        player?.let { p ->
            if (session != null) {
                playerManager.updateTrackSelectionParameters()
                applySessionLanguagePreferences(p)
            }
        }
        playerManager.loadPlaylist(indexedItems, startIndex, startPos)
        if (sessionAsk) {
            resumePlayWhenReady = false
            player?.pause()
            _showResumeDialogEvent.value = Pair(sessionPosition, 0L)
        }
        if (session == null) viewModelScope.launch { repository.cleanupOldSettings() }
    }

    /** Показывает в плейлисте элементы группы (null = все). */
    fun selectGroup(groupName: String?) {
        val state = _playlistUiState.value ?: return
        val all = _currentPlaylist.value ?: return
        _playlistUiState.value = PlaylistNavigationLogic.selectGroup(state, all, groupName)
    }

    /** Переключает группу в плейлисте (вместе с пунктом "Все"). */
    fun cycleGroup(direction: Int) {
        val state = _playlistUiState.value ?: return
        if (state.availableGroups.isEmpty()) return
        selectGroup(PlaylistNavigationLogic.cycleGroup(state, direction))
    }

    /** Возвращает в плейлисте группу текущего элемента (если группу сменили, но ничего не выбрали). */
    fun revertToPlayingGroup() {
        val state = _playlistUiState.value ?: return
        if (state.availableGroups.isEmpty()) return
        val playingItem = getPlayingItem()
        selectGroup(playingItem?.group)
    }

    /**
     * Эфирный режим: включен в настройках, в плейлисте больше одного элемента
     * и в нем уже играл live-поток (M3U с эфиром или любой плейлист с эфиром).
     */
    fun isOverallLiveMode(): Boolean {
        if (!repository.isLiveModeEnabled()) return false
        if ((_currentPlaylist.value?.size ?: 0) <= 1) return false
        return _isSessionLive.value == true
    }

    /** Элемент относительно текущего в пределах выбранной группы (по кругу). */
    fun getRelativePlaylistItem(offset: Int): MediaItem? {
        val items = _playlistUiState.value?.items ?: return null
        return PlaylistNavigationLogic.relativeItem(items, player?.currentMediaItem?.mediaId, offset)
    }

    /**
     * Переключение каналов Влево/Вправо: показываем выбранный канал и включаем его
     * после паузы в нажатиях (можно пролистать несколько каналов).
     */
    fun zapChannel(direction: Int) {
        val items = _playlistUiState.value?.items ?: return
        val fromId = _zapPreviewItem.value?.uuid ?: player?.currentMediaItem?.mediaId
        val target = PlaylistNavigationLogic.zapTarget(items, fromId, direction) ?: return
        _zapPreviewItem.value = target

        zapJob?.cancel()
        zapJob = viewModelScope.launch {
            kotlinx.coroutines.delay(1500)
            _zapPreviewItem.value = null
            playPlaylistItem(target.absoluteIndex)
        }
    }

    /** Переключает на выбранный канал сразу. @return false, если канал не выбирали. */
    fun confirmZap(): Boolean {
        val target = _zapPreviewItem.value ?: return false
        zapJob?.cancel()
        zapJob = null
        _zapPreviewItem.value = null
        playPlaylistItem(target.absoluteIndex)
        return true
    }

    fun stopZap() {
        zapJob?.cancel()
        zapJob = null
        if (_zapPreviewItem.value != null) _zapPreviewItem.value = null
    }

    fun getPlayingItem(): MediaItem? {
        val p = player ?: return null
        val playingId = p.currentMediaItem?.mediaId ?: return null
        val items = _currentPlaylist.value ?: return null
        return PlaylistNavigationLogic.playingItem(items, playingId, p.currentMediaItemIndex)
    }

    // --- Settings Logic ---

    // Источник видео со стартового экрана: по нему обновляется история "Продолжить просмотр"
    private var historySource: HistorySource? = null

    fun setHistorySource(source: HistorySource?) {
        historySource = source
    }

    /**
     * Запись истории для источника: текущее видео и позиция. Серия в той же папке заменяет запись источника,
     * а не добавляет новую.
     */
    private fun updateWatchHistory() {
        val source = historySource ?: return
        val p = player ?: return
        val item = getPlayingItem() ?: return
        val isLive = p.isCurrentMediaItemLive
        val duration = p.duration.takeIf { it > 0 && it != C.TIME_UNSET && !isLive } ?: 0L
        repository.recordWatchHistory(
            HistoryEntry(
                kind = source.kind,
                source = source.source,
                sourceName = source.name,
                title = item.title ?: item.uri.lastPathSegment.orEmpty(),
                uri = item.uri.toString(),
                positionMs = if (isLive) 0L else p.currentPosition.coerceAtLeast(0L),
                durationMs = duration,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun saveCurrentSettings() {
        val uri = currentUri ?: return
        val p = player ?: return
        updateWatchHistory()

        val positionToSave = if (p.isCurrentMediaItemLive) 0L else p.currentPosition
        // Получаем ID текущих дорожек
        val audioId = _currentAudioTrack.value?.format?.id
        val subId = if (_currentSubtitleTrack.value?.isOff == true) "disabled"
        else _currentSubtitleTrack.value?.format?.id

        val settings = VideoSettings(
            uri, System.currentTimeMillis(),
            lastPosition = positionToSave,
            duration = p.duration.coerceAtLeast(0L),
            audioTrackId = audioId,
            subtitleTrackId = subId
        )
        if (justPlusPlaylist == null) viewModelScope.launch { repository.saveVideoSettings(settings) }

        // Выбранную вручную дорожку учитываем в статистике для других видео: один раз на видео
        // и итоговый выбор, а не каждую дорожку при переборе в OSD
        if (audioChoicePendingStat && pendingAudioMemoryGeneration == repository.audioMemoryGeneration &&
            repository.getAudioTrackMemoryMode() == SettingsRepository.AUDIO_MEMORY_ALL) {
            _currentAudioTrack.value?.let { option ->
                TrackLogic.audioTrackSignature(option)?.let { signature ->
                    repository.recordAudioTrackChoice(signature, TrackLogic.buildTrackLabel(option, getApplication<Application>()))
                }
            }
            audioChoicePendingStat = false
        }

    }

    // --- Menu Generation ---

    fun getPlaybackSpeedMenuItems(context: Context): List<MenuItem> =
        PlaybackMenuLogic.speedItems(
            context, _playbackSpeed.value ?: 1.0f,
            repository.getDefaultPlaybackSpeed(), repository.getCustomPlaybackSpeed()
        )

    private fun getResizeModeIconResId(mode: ResizeMode?): Int? {
        return when (mode) {
            ResizeMode.FIT -> R.drawable.ic_fit_screen
            ResizeMode.ZOOM -> R.drawable.ic_fit_zoom
            ResizeMode.SCALE -> R.drawable.ic_fit_scale
            ResizeMode.FILL -> R.drawable.ic_fullscreen
            else -> null
        }
    }

    fun getResizeModeMenuItems(context: Context): List<MenuItem> {
        val currentMode = _resizeMode.value ?: ResizeMode.FIT
        val currentZoom = _zoomScale.value ?: 115

        return ResizeMode.entries.map { mode ->
            val titleResId = when (mode) {
                ResizeMode.FIT -> R.string.resize_mode_fit
                ResizeMode.ZOOM -> R.string.resize_mode_zoom
                ResizeMode.SCALE -> R.string.resize_mode_scale
                ResizeMode.FILL -> R.string.resize_mode_fill
            }
            val iconResId = getResizeModeIconResId(mode)

            val description = when (mode) {
                ResizeMode.FIT -> context.getString(R.string.resize_mode_fit_desc)
                ResizeMode.ZOOM -> context.getString(R.string.resize_mode_zoom_desc)
                ResizeMode.SCALE -> context.getString(R.string.playback_zoom_percent, currentZoom)
                ResizeMode.FILL -> context.getString(R.string.resize_mode_fill_desc)
            }

            MenuItem(
                id = mode.name,
                title = context.getString(titleResId),
                description = description,
                iconRes = iconResId,
                isSelected = mode == currentMode
            )
        }
    }

    fun setAspectRatioMode(mode: AspectRatioMode) {
        _aspectRatioMode.value = mode
        _videoAspectRatio.value = mode.ratio ?: naturalAspectRatio
    }

    private fun getAspectRatioLabel(context: Context, mode: AspectRatioMode): String =
        mode.label ?: context.getString(R.string.aspect_ratio_auto)

    fun getAspectRatioMenuItems(context: Context): List<MenuItem> {
        val current = _aspectRatioMode.value ?: AspectRatioMode.AUTO
        return AspectRatioMode.entries.map { mode ->
            MenuItem(
                id = mode.name,
                title = getAspectRatioLabel(context, mode),
                isSelected = mode == current
            )
        }
    }

    fun getMainMenuItems(context: Context): List<MenuItem> {
        val audio = getPlayingItem()?.justPlus?.voiceLabel
            ?: currentAudioTrack.value?.let { TrackLogic.buildTrackLabel(it, context) }.orEmpty()
        val subtitle = currentSubtitleTrack.value?.let { TrackLogic.buildTrackLabel(it, context) }.orEmpty()
        return PlaybackMenuLogic.mainItems(
            context, audio, subtitle, audioMenuCount(), (subtitleOptions.size - 1).coerceAtLeast(0),
            _playbackSpeed.value ?: 1f, repository.getSegmentSkipMode(),
            repository.isDynamicRangeCompressionEnabled()
        )
    }

    fun getSegmentModeItems(context: Context): List<MenuItem> =
        PlaybackMenuLogic.segmentModeItems(context, repository.getSegmentSkipMode())

    fun setQuickSegmentMode(mode: Int) {
        repository.setSegmentSkipMode(mode)
        updateSkipSegment()
    }

    fun getSoundMenuItems(context: Context): List<MenuItem> =
        PlaybackMenuLogic.soundItems(context, repository.isDynamicRangeCompressionEnabled())

    fun setSoundLeveling(enabled: Boolean) {
        if (repository.isDynamicRangeCompressionEnabled() == enabled) return
        repository.setDynamicRangeCompressionEnabled(enabled)
        // Используем существующее пересоздание с сохранением позиции и playWhenReady.
        checkSettingsAndRestart()
    }

    /**
     * Метод для выбора элемента плейлиста из UI.
     * Гарантирует сброс ошибок и включение видео.
     */
    fun playPlaylistItem(index: Int) {
        player?.let { p ->
            if (index !in 0 until p.mediaItemCount) return
            if (_fatalError.value != null) {
                retryBudget.reset()
                recoveringMediaId = null
                _fatalError.value = null
            }
            val isVideoError = _videoDisabledError.value != null
            // Сбрасываем ошибку в UI немедленно
            _videoDisabledError.value = null

            // Включаем видео обратно (на случай, если оно было отключено из-за ошибки)
            val params = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                .build()
            p.trackSelectionParameters = params

            if (p.currentMediaItemIndex == index) {
                // Если мы уже на этом треке и была ошибка перезапускаем его
                if (isVideoError) p.seekTo(index, C.TIME_UNSET) // C.TIME_UNSET для Live означает "край"
            } else {
                // Переключение на другой трек
                val item = _currentPlaylist.value?.getOrNull(index)
                if (justPlusPlaylist != null && item != null) {
                    val mode = sessionResumeMode()
                    val position = sessionStartPosition(item, mode)
                    val ask = mode == SettingsRepository.RESUME_ASK && position >= 30_000L
                    p.seekTo(index, if (mode == SettingsRepository.RESUME_ALWAYS) position else 0L)
                    p.prepare()
                    if (ask) {
                        resumePlayWhenReady = false
                        p.pause()
                        _showResumeDialogEvent.value = Pair(position, 0L)
                    } else p.play()
                    return@let
                }
                p.seekToDefaultPosition(index)
            }
            p.prepare() // На всякий случай
            p.play()
        }
    }

    /** Соседнее видео плейлиста (как у кнопок Пред/След плеера) для карточки в шторке свайпа. */
    fun getAdjacentPlaylistItem(next: Boolean): MediaItem? {
        val p = player ?: return null
        val index = when {
            next && p.hasNextMediaItem() -> p.nextMediaItemIndex
            !next && p.hasPreviousMediaItem() -> p.previousMediaItemIndex
            else -> return null
        }
        val mediaId = p.getMediaItemAt(index).mediaId
        return _currentPlaylist.value?.find { it.uuid == mediaId }
    }

    fun getNextTrackTitle(): String? {
        val p = player ?: return null
        if (p.hasNextMediaItem()) {
            val nextIndex = p.nextMediaItemIndex
            val item = p.getMediaItemAt(nextIndex)
            return item.mediaMetadata.title?.toString() ?: "Video ${nextIndex + 1}"
        }
        return null
    }

    fun getPrevTrackTitle(): String? {
        val p = player ?: return null
        if (p.hasPreviousMediaItem()) {
            val prevIndex = p.previousMediaItemIndex
            val item = p.getMediaItemAt(prevIndex)
            return item.mediaMetadata.title?.toString() ?: "Video ${prevIndex + 1}"
        }
        return null
    }

    fun audioMenuCount(): Int =
        TrackMenuLogic.audioCount(audioOptions, getPlayingItem()?.justPlus?.voices.orEmpty())

    fun getAudioTrackMenuItems(context: Context): List<MenuItem> {
        val item = getPlayingItem()?.justPlus
        return TrackMenuLogic.audioItems(context, audioOptions, currentAudioIndex, item?.voices.orEmpty(), item?.voiceLabel)
    }

    fun selectAudioMenuItem(id: String) {
        if (!id.startsWith("voice:")) {
            id.toIntOrNull()?.let { selectTrackByIndex(C.TRACK_TYPE_AUDIO, it, fromUser = true) }
            return
        }
        val item = getPlayingItem() ?: return
        val voice = id.removePrefix("voice:").toIntOrNull()?.let { item.justPlus?.voices?.getOrNull(it) } ?: return
        if (justPlusPlaylist != null) repository.titleDubMemory.rememberVoice(item.justPlus, voice.label)
        habitualVoiceItems.remove(item.uuid)
        if (voice.label == item.justPlus?.voiceLabel) return
        val quality = preferredExternalQuality ?: JustPlusVariantLogic.currentQuality(item)?.label
        switchExternalVariant(voiceChanged = true) { entry, current ->
            JustPlusVariantLogic.voice(entry, voice.label, quality, matchLabel = !current)
        }
    }

    // Все варианты принадлежат тому же элементу: сохраняем UUID, индекс, позицию и паузу.
    private fun switchExternalVariant(voiceChanged: Boolean, transform: (MediaItem, Boolean) -> MediaItem) {
        val p = player ?: return
        val items = _currentPlaylist.value ?: return
        val current = getPlayingItem() ?: return
        if (justPlusPlaylist == null) return
        val updated = items.map { transform(it, it.uuid == current.uuid) }
        val next = updated.firstOrNull { it.uuid == current.uuid } ?: return
        if (updated == items) return
        val index = p.currentMediaItemIndex
        val position = p.currentPosition.coerceAtLeast(0L)
        val shouldPlay = p.playWhenReady
        captureJustPlusProgress()
        val audio = if (voiceChanged) null else
            if (_currentAudioTrack.value?.isOff == true) "disabled" else _currentAudioTrack.value?.format?.id
        val subtitle = if (current.subtitles != next.subtitles) null else
            if (_currentSubtitleTrack.value?.isOff == true) "disabled" else _currentSubtitleTrack.value?.format?.id
        if (voiceChanged) {
            sessionAudioSignature = null
            viewerAudioPick = null
            updated.zip(items).forEach { (changed, original) ->
                if (changed.justPlus?.voiceLabel != original.justPlus?.voiceLabel) {
                    sessionAudioChoices.remove(changed.uuid)
                    habitualVoiceItems.remove(changed.uuid)
                    if (changed.subtitles != original.subtitles) sessionSubtitleChoices.remove(changed.uuid)
                }
            }
        }
        variantRestore = VariantRestore(current.uuid, audio, subtitle)
        _currentPlaylist.value = updated
        _playlistUiState.value?.let { state ->
            val byId = updated.associateBy { it.uuid }
            _playlistUiState.value = state.copy(items = state.items.map { byId[it.uuid] ?: it })
        }
        _currentQualityName.value = JustPlusVariantLogic.currentQuality(next)?.label ?: "Auto"
        // Источник сменился: старые overrides содержат TrackGroup другого файла.
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        playerManager.reloadPlaylistItems(updated, index, position, shouldPlay, resetTrackMetadata = true)
        // Media3 может не вызвать transition при замене источника с прежним mediaId.
        variantRestore?.takeIf { it.id == current.uuid }?.let {
            pendingAudioId = it.audioId
            pendingSubtitleId = it.subtitleId
            audioTrackResolved = false
            subtitleResolved = false
            audioChosenByUser = false
            currentUri = next.uri.toString()
            variantRestore = null
        }
        captureJustPlusProgress()
    }

    fun getSubtitleMenuItems(context: Context): List<MenuItem> =
        TrackMenuLogic.subtitleItems(context, subtitleOptions, currentSubtitleIndex)

    /**
     * Добавляет внешние субтитры к текущему видео и включает их.
     * Плейлист перезагружается с той же позиции (дорожки субтитров задаются при подготовке источника).
     */
    fun addExternalSubtitle(uri: Uri, fileName: String?) {
        val p = player ?: return
        val playlist = _currentPlaylist.value ?: return
        val playingId = p.currentMediaItem?.mediaId ?: return
        val index = playlist.indexOfFirst { it.uuid == playingId }
        if (index == -1) return

        val name = fileName ?: uri.lastPathSegment ?: "Subtitles"
        val mimeType = MediaFormatHelper.getSubtitleMimeTypeByName(name)
        if (mimeType == null || mimeType == MimeTypes.TEXT_UNKNOWN) {
            _toastMessage.value = getString(R.string.subtitle_unsupported)
            return
        }

        val item = playlist[index]
        val updated = item.copy(subtitles = item.subtitles + SubtitleItem(uri, name, name, mimeType))
        val newPlaylist = playlist.toMutableList().apply { set(index, updated) }
        _currentPlaylist.value = newPlaylist
        _playlistUiState.value?.let { state ->
            _playlistUiState.value = state.copy(items = state.items.map { if (it.uuid == updated.uuid) updated else it })
        }

        // После перезагрузки оставляем текущую аудиодорожку и включаем новые субтитры
        pendingAudioId = _currentAudioTrack.value?.format?.id
        pendingSubtitleLabel = name
        // То же видео перезагружается: настройки и счетчики не сбрасываем
        recoveringMediaId = p.currentMediaItem?.mediaId
        playerManager.reloadPlaylistItems(newPlaylist, p.currentMediaItemIndex, p.currentPosition, p.playWhenReady)
    }

    private fun findRememberedAudioTrackIndex(): Int? {
        val mode = repository.getAudioTrackMemoryMode()
        if (mode == SettingsRepository.AUDIO_MEMORY_OFF) return null
        val candidates = buildList {
            sessionAudioSignature?.let { add(it) }
            if (mode == SettingsRepository.AUDIO_MEMORY_ALL) {
                addAll(repository.getAudioTrackStats().map { it.signature })
            }
        }
        return TrackMenuLogic.rememberedAudioIndex(audioOptions, candidates)
    }

    private fun preferredSubtitleLanguages(): List<String> =
        when (val pref = repository.getPreferredSubLang()) {
            SettingsRepository.TRACK_DEFAULT -> emptyList()
            SettingsRepository.TRACK_DEVICE -> {
                val locales = LocaleListCompat.getAdjustedDefault()
                (0 until locales.size()).mapNotNull { locales.get(it)?.language }
            }
            else -> listOf(pref)
        }

    /** @param fromUser выбор из меню/OSD (запоминается для других видео) */
    fun selectTrackByIndex(trackType: Int, index: Int, fromUser: Boolean = false) {
        val options = if (trackType == C.TRACK_TYPE_AUDIO) audioOptions else subtitleOptions

        if (index in options.indices) {
            val option = options[index]
            if (fromUser && justPlusPlaylist != null) {
                if (trackType == C.TRACK_TYPE_AUDIO && option.isOff) return
                rememberSessionTrack(trackType, index)
            }

            if (trackType == C.TRACK_TYPE_AUDIO) {
                if (fromUser) {
                    audioChosenByUser = true
                    audioChoicePendingStat = true
                    pendingAudioMemoryGeneration = repository.audioMemoryGeneration
                    audioTrackResolved = true
                    sessionAudioSignature = TrackLogic.audioTrackSignature(option)
                }
                currentAudioIndex = index
                _currentAudioTrack.value = option
            } else {
                if (fromUser) {
                    subtitleResolved = true
                    pendingSubtitleId = null
                    if (justPlusPlaylist == null) {
                        // Imported local subtitle files are specific to their video.
                        viewerSubtitlePick = if (repository.isSubtitleMemoryEnabled() && option.format?.language != "ext") {
                            val tracks = sessionTracks(subtitleOptions, true)
                            JustPlusTrackLogic.pick(tracks.firstOrNull { it.menuIndex == index }, tracks)
                        } else null
                    }
                }
                currentSubtitleIndex = index
                _currentSubtitleTrack.value = option
            }

            // Общая логика применения
            player?.let { p ->
                val builder = p.trackSelectionParameters.buildUpon()
                if (option.isOff) {
                    builder.setTrackTypeDisabled(trackType, true)
                } else {
                    builder.setTrackTypeDisabled(trackType, false)
                    option.group?.let {
                        builder.setOverrideForType(
                            TrackSelectionOverride(
                                it.mediaTrackGroup,
                                option.trackIndex
                            )
                        )
                    }
                }
                p.trackSelectionParameters = builder.build()
            }
        }
    }

    fun setVideoQuality(option: VideoQualityOption) {
        option.externalLabel?.let { label ->
            preferredExternalQuality = label
            switchExternalVariant(voiceChanged = false) { item, current ->
                JustPlusVariantLogic.quality(item, label, matchResolution = !current)
            }
            return
        }
        player?.let { p ->
            val builder = p.trackSelectionParameters.buildUpon()
            if (option.isAuto) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            } else {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                option.group?.let {
                    builder.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, option.trackIndex))
                }
            }
            p.trackSelectionParameters = builder.build()
            _currentQualityName.value = option.name
        }
    }

    // --- Hot Restart Logic ---

    fun checkSettingsAndRestart() {
        val defaultResize = repository.getDefaultResizeMode()
        if (lastDefaultResizeMode != defaultResize) {
            lastDefaultResizeMode = defaultResize
            _resizeMode.value = repository.getInitialResizeMode()
        }
        val defaultAspect = repository.getDefaultAspectRatioMode()
        if (lastDefaultAspectRatio != defaultAspect) {
            lastDefaultAspectRatio = defaultAspect
            setAspectRatioMode(defaultAspect)
        }
        val scale = repository.getZoomScalePercent()
        if (_zoomScale.value != scale) _zoomScale.value = scale
        playerManager.videoStatisticsEnabled = repository.isVideoStatisticsEnabled()

        val currentHash = repository.getHardSettingsSignature()

        if (currentHash != lastSettingsHash) {
            restartPlayer()
            lastSettingsHash = currentHash
        } else {
            playerManager.applyLiveSettings()
        }
    }

    fun restartPlayer() {
        // Сохраняем текущее состояние перед пересозданием
        playerManager.releasePlayer(isFinalRelease = false, saveState = true)
        playerManager.initializePlayer()
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    override fun onCleared() {
        finishPreviousJustPlus()
        super.onCleared()
        handler.removeCallbacks(progressUpdater)
        resetOnlineSegments()
        resetFileChapters()
        clearSkipUndo()
        startupTrace("model.releasePlayer") { playerManager.releasePlayer(isFinalRelease = true, saveState = false) }
    }
}
