package com.lunaplayer.player

import android.annotation.SuppressLint
import com.lunaplayer.utils.startupTrace
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Handler
import android.util.Log
import android.view.Display
import android.view.accessibility.CaptioningManager
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.decoder.av1.Dav1dLibrary
import androidx.media3.decoder.av1.Libdav1dVideoRenderer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.session.MediaSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import com.lunaplayer.App.Companion.USER_AGENT
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.AudioMixerLogic
import com.lunaplayer.logic.M3uParser
import com.lunaplayer.logic.StreamTypeLogic
import com.lunaplayer.logic.UnifiedMetadataReader
import com.lunaplayer.model.MediaItem
import com.lunaplayer.utils.MediaFormatHelper
import java.io.InputStream
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import androidx.media3.common.MediaItem as Media3MediaItem

private const val MAX_PROBE_BYTES = 32 * 1024 * 1024 // Ограничение размера проверяемого плейлиста

// Счетчик для уникальных ID MediaSession (общий для всех экземпляров PlayerManager в процессе)
private val sessionCounter = AtomicInteger()

class PlayerManager(
    context: Context,
    listener: Player.Listener
) {
    private var playerListener: Player.Listener? = listener
    private val appContext = context.applicationContext
    private val settingsRepo = SettingsRepository.getInstance(appContext)

    init {
        // Учетные данные сетевых папок SMB берутся из настроек
        SmbConnections.init(appContext)
    }

    var exoPlayer: ExoPlayer? = null
        private set

    private var mediaSession: MediaSession? = null

    // Для расчета заполненности буфера, заданного в МБ
    private var bufferAllocator: DefaultAllocator? = null
    private var networkBufferBytes: Int = C.LENGTH_UNSET
    private var preloadNextEpisode = false
    private var episodePreloadEnabled = false
    private var measuredBandwidthBps: Long? = null
    private var bandwidthSampleTimeMs = 0L
    private val downloadRate = DownloadRateSampler()
    private var startupNetworkAt: Long? = null
    private var startupNetworkEvents = 0

    private fun beginStartupNetworkTrace() {
        startupNetworkAt = android.os.SystemClock.elapsedRealtime()
        startupNetworkEvents = 0
    }

    private fun traceStartupLoad(
        phase: String,
        eventTime: AnalyticsListener.EventTime,
        info: androidx.media3.exoplayer.source.LoadEventInfo,
        data: androidx.media3.exoplayer.source.MediaLoadData
    ) {
        val start = startupNetworkAt ?: return
        val sinceStart = info.elapsedRealtimeMs - start
        if (sinceStart !in 0L..15_000L || startupNetworkEvents >= 40) return
        if (data.dataType != C.DATA_TYPE_MEDIA && data.dataType != C.DATA_TYPE_MANIFEST) return
        startupNetworkEvents++
        // No URLs, request headers, titles or credentials in diagnostics.
        Log.i("LunaNetwork", "startup $phase atMs=$sinceStart task=${info.loadTaskId} " +
            "window=${eventTime.windowIndex} type=${data.dataType} track=${data.trackType} " +
            "durationMs=${info.loadDurationMs} bytes=${info.bytesLoaded} " +
            "mediaStartMs=${data.mediaStartTimeMs} mediaEndMs=${data.mediaEndTimeMs} " +
            "bitrate=${data.trackFormat?.bitrate} size=${data.trackFormat?.width}x${data.trackFormat?.height} " +
            "selectionReason=${data.trackSelectionReason}")
    }
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var iecSink: IecCarrierSink? = null

    // Состояние для восстановления
    private var currentWindowIndex = 0
    private var currentPosition = 0L
    private var currentMediaItems: List<Media3MediaItem> = emptyList()
    // Заголовки (Referer, Cookie, User-Agent и т.п.) каждого видео по mediaId: у элементов плейлиста они свои
    private var headersByMediaId: Map<String, Map<String, String>> = emptyMap()
    private var playWhenReady = true

    // Пишется из IO-потока парсера, читается из потоков загрузки и главного потока
    private val trackInfoByMediaId = ConcurrentHashMap<String, Map<Int, UnifiedMetadataReader.TrackInfo>>()
    var onMetadataAvailable: (() -> Unit)? = null
    var onPlayerCreated: ((ExoPlayer) -> Unit)? = null
    var onVideoFormatChanged: ((Format) -> Unit)? = null
    private val videoFrameMonitor = VideoFrameMonitor()
    private var videoDecoderName: String? = null

    internal data class VideoStatistics(
        val decoder: String?, val sourceFps: Float?, val renderedFps: Double,
        val droppedFrames: Int, val elapsedMs: Long, val bitrate: Int?,
        val width: Int, val height: Int, val codec: String?, val colorFormat: String?,
        val tunneling: Boolean?
    )
    private var tunnelingForStatistics: Boolean? = null
    internal var onVideoStatisticsChanged: ((VideoStatistics?) -> Unit)? = null
    private var lastVideoStatistics: VideoStatistics? = null
    internal var videoStatisticsEnabled = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) publishVideoStatistics(null)
        }

    private fun publishVideoStatistics(stats: VideoStatistics?) {
        if (lastVideoStatistics == null && stats == null) return
        lastVideoStatistics = stats
        onVideoStatisticsChanged?.invoke(stats)
    }
    private var nextVideoSampleMs = 0L
    private var lastVideoSamplePositionMs: Long? = null
    var onAudioOutputFormatChanged: ((String) -> Unit)? = null
    // Туннельный режим реально включился (декодеры и аудиовыход его поддержали)
    var onTunnelingChanged: ((Boolean) -> Unit)? = null
    // "Стоп" извне (карточка "Сейчас играет" на Android TV, пульт, ассистент): закрываем плеер, а не замираем на кадре
    var onStopRequested: (() -> Unit)? = null

    /**
     * Звук идет на HDMI битстримом. Такой выход в системе один: плеер в фоне держит его,
     * и следующий экземпляр плеера получает ошибку инициализации AudioTrack.
     */
    @Volatile
    var isDirectAudioOutput = false
        private set

    private val resolvedMediaTypes = ConcurrentHashMap<String, String>()

    private val trustAllCerts = arrayOf<TrustManager>(@SuppressLint("CustomX509TrustManager")
    object : X509TrustManager {
        @SuppressLint("TrustAllX509TrustManager")
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        @SuppressLint("TrustAllX509TrustManager")
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    })

    private fun socketFactory(): SSLSocketFactory {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, trustAllCerts, SecureRandom())
        return sslContext.socketFactory
    }

    // Creating MediaSources does not need TLS or a connection pool. Initialize the
    // same client once, when a loader/probe actually asks for an HTTP call.
    private val httpCalls = DeferredHttpCallFactory {
        startupTrace("network.httpClient") {
            OkHttpClient.Builder()
                .connectTimeout(60, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                // Разрешаем самоподписанные сертификаты (для пользовательских серверов с видео)
                .sslSocketFactory(socketFactory(), trustAllCerts[0] as X509TrustManager)
                .hostnameVerifier { _, _ -> true }
                // Запишим правильный MimeType от сервера, чтобы перезапустить видео при ошибке контейнера
                // Используем Application Interceptor, чтобы поймать оригинальный URL
                .addInterceptor { chain ->
                    val request = chain.request()
                    val originalUrl = request.url.toString()
        
                    // Выполняем запрос (включая все редиректы)
                    val response = chain.proceed(request)
        
                    // Получаем заголовки и финальный URL (после редиректов)
                    val contentType = response.header("Content-Type")
                    val finalUrl = response.request.url.toString()
        
                    val exoMimeType = StreamTypeLogic.fromResponse(contentType, finalUrl.toUri().path)
        
                    // Сохраняем найденный тип
                    if (exoMimeType != null) {
                        resolvedMediaTypes[originalUrl] = exoMimeType
                    }
        
                    response
                }
                .build()
        }
    }

    // Фабрика для HTTP (сеть). User-Agent не задаем: OkHttpDataSource добавляет его вторым заголовком
    // поверх User-Agent источника, и часть серверов отвечает 403. Он приходит в заголовках видео (requestHeaders)
    private val baseHttpFactory = OkHttpDataSource.Factory(httpCalls)

    // Универсальная фабрика, которая умеет работать с content://, file:// и http://
    // Мы передаем baseHttpFactory как источник для сетевых запросов.
    private val defaultDataSourceFactory = DefaultDataSource.Factory(appContext, baseHttpFactory)

    // Ответы, уже скачанные при проверке ссылки на M3U: плеер получает их без повторного запроса
    private val prefetchStore = PrefetchStore()
    // smb:// (сетевые папки стартового экрана) читает SmbDataSource, остальное - универсальная фабрика
    private val prefetchingDataSourceFactory =
        PrefetchingDataSource.Factory(SmbRoutingDataSource.Factory(defaultDataSourceFactory), prefetchStore)

    // Типы, определенные при проверке ссылки (переживают очистку resolvedMediaTypes в loadPlaylist)
    private val probedMediaTypes = ConcurrentHashMap<String, String>()

    /** Заголовки запросов видео: свои заголовки источника и наш User-Agent, если источник его не задал. */
    private fun requestHeaders(headers: Map<String, String>): Map<String, String> =
        if (headers.keys.any { it.equals("User-Agent", ignoreCase = true) }) headers
        else headers + ("User-Agent" to USER_AGENT)

    /**
     * Фабрика источников одного видео. Заголовки добавляются в каждый запрос этого видео
     * (плейлист HLS, сегменты, субтитры, чтение метаданных), а не переключаются глобально
     * при смене элемента: следующий элемент плеер начинает грузить раньше, чем приходит onMediaItemTransition.
     */
    private fun createParsingDataSourceFactory(headers: Map<String, String> = emptyMap(), mediaId: String? = null): ParsingDataSourceFactory {
        val itemHeaders = requestHeaders(headers)
        return ParsingDataSourceFactory(
            upstreamFactory = ResolvingDataSource.Factory(prefetchingDataSourceFactory) { dataSpec ->
                dataSpec.withAdditionalHeaders(itemHeaders)
            },
            onMetadataParsed = { metadataMap ->
                if (mediaId != null) trackInfoByMediaId[mediaId] = metadataMap
                onMetadataAvailable?.invoke()
            },
            isMetadataParsed = { mediaId != null && !trackInfoByMediaId[mediaId].isNullOrEmpty() }
        )
    }

    private val tsExtractorFlags = DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS or
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or
            DefaultTsPayloadReaderFactory.FLAG_IGNORE_SPLICE_INFO_STREAM

    private val defaultExtractorsFactory = DefaultExtractorsFactory()
        .setTsExtractorFlags(tsExtractorFlags)
        .setTsExtractorTimestampSearchBytes(5000 * TsExtractor.TS_PACKET_SIZE)
        .setMp4ExtractorFlags(
            Mp4Extractor.FLAG_READ_WITHIN_GOP_SAMPLE_DEPENDENCIES or
                    Mp4Extractor.FLAG_READ_WITHIN_GOP_SAMPLE_DEPENDENCIES_H265
        )
        // Включаем поиск метаданных в начале каждого чанка для MKV
        .setMatroskaExtractorFlags(0)
        .setConstantBitrateSeekingEnabled(true)

    // Dolby Vision Profile 7 -> 8.1: режим выбирается в initializePlayer(), MKV/MP4 оборачиваются при создании
    @Volatile
    private var dvConversionMode = DvConversionMode.DISABLED

    // Опция "HDR10+" выключена: вырезаем динамические метаданные HDR10+ из видео (играет как HDR10)
    @Volatile
    private var stripHdr10Plus = false

    private val extractorsFactory = object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> =
            wrapHdr10Plus(wrapDovi(defaultExtractorsFactory.createExtractors()))

        override fun createExtractors(uri: android.net.Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            wrapHdr10Plus(wrapDovi(defaultExtractorsFactory.createExtractors(uri, responseHeaders)))

        // Настройки субтитров и GOP передаем в исходную фабрику, иначе DefaultMediaSourceFactory их потеряет
        override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean): ExtractorsFactory =
            apply { defaultExtractorsFactory.experimentalSetTextTrackTranscodingEnabled(enabled) }

        override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory =
            apply { defaultExtractorsFactory.setSubtitleParserFactory(subtitleParserFactory) }

        override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecFlags: Int): ExtractorsFactory =
            apply { defaultExtractorsFactory.experimentalSetCodecsToParseWithinGopSampleDependencies(codecFlags) }
    }

    private fun wrapDovi(extractors: Array<Extractor>): Array<Extractor> {
        val mode = dvConversionMode
        if (mode == DvConversionMode.DISABLED) return extractors
        return Array(extractors.size) { i ->
            when (extractors[i].underlyingImplementation) {
                is MatroskaExtractor, is Mp4Extractor, is FragmentedMp4Extractor -> DoviExtractorWrapper(extractors[i], mode)
                else -> extractors[i]
            }
        }
    }

    private fun wrapHdr10Plus(extractors: Array<Extractor>): Array<Extractor> {
        if (!stripHdr10Plus) return extractors
        return Array(extractors.size) { i ->
            when (extractors[i].underlyingImplementation) {
                is MatroskaExtractor, is Mp4Extractor, is FragmentedMp4Extractor, is TsExtractor ->
                    Hdr10PlusExtractorWrapper(extractors[i])
                else -> extractors[i]
            }
        }
    }

    private val loadErrorHandlingPolicy = object : DefaultLoadErrorHandlingPolicy() {
        override fun getMinimumLoadableRetryCount(dataType: Int): Int = 5
    }

    fun initializePlayer(deferMediaSession: Boolean = false) {
        if (exoPlayer != null) {
            releasePlayer(isFinalRelease = false, saveState = true)
        }

        // === Кастомный MediaCodecSelector для Dolby Vision Fallback ===
        val dvMode = settingsRepo.getDvMode()
        val dvSupported by lazy { isDolbyVisionSupported() }
        // Конвертация нужна только при DV экране и декодере, иначе режим ведет себя как "Авто"
        val dvConvert = dvMode == SettingsRepository.DV_MODE_CONVERT && dvSupported && DoviBridge.isAvailable()
        dvConversionMode = if (dvConvert) DvConversionMode.DV81 else DvConversionMode.DISABLED
        Log.i("PlayerManager", "DV mode=$dvMode, P7->8.1 conversion=$dvConvert")
        stripHdr10Plus = !settingsRepo.isHdr10PlusEnabled()
        val mapDvToHevc = when (dvMode) {
            SettingsRepository.DV_MODE_ALWAYS -> true
            SettingsRepository.DV_MODE_AUTO, SettingsRepository.DV_MODE_CONVERT -> !dvSupported
            else -> false
        }
        val mediaCodecSelector = if (mapDvToHevc) {
            MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                var finalMimeType = mimeType

                // Если плеер запрашивает декодер для Dolby Vision...
                if (MimeTypes.VIDEO_DOLBY_VISION == mimeType) {
                    // ...мы "обманываем" его и говорим системе искать декодер для HEVC.
                    Log.i("PlayerManager", "DV Fallback: Intercepted DV request, substituting with HEVC.")
                    finalMimeType = MimeTypes.VIDEO_H265
                }

                // Запрашиваем у системы декодеры для (возможно) подмененного MIME-типа.
                try {
                    MediaCodecUtil.getDecoderInfos(
                        finalMimeType,
                        requiresSecureDecoder,
                        requiresTunnelingDecoder
                    )
                } catch (e: MediaCodecUtil.DecoderQueryException) {
                    Log.e("PlayerManager", "Failed to query decoders for $finalMimeType", e)
                    emptyList()
                }
            }
        } else {
            MediaCodecSelector.DEFAULT
        }

        val trackSelector = startupTrace("engine.trackSelector") {
            DefaultTrackSelector(appContext, PreparedHlsTrackSelection.Factory())
        }
        val parametersBuilder = trackSelector.buildUponParameters()
            .setAllowInvalidateSelectionsOnRendererCapabilitiesChange(true)
            .setTunnelingEnabled(settingsRepo.isTunnelingEnabled())
            // Разрешаем плееру игнорировать битые дорожки
            .setExceedRendererCapabilitiesIfNecessary(true)
            .setAllowMultipleAdaptiveSelections(true)

        // Audio Language
        val audioPref = settingsRepo.getPreferredAudioLang()
        when (audioPref) {
            SettingsRepository.TRACK_DEFAULT -> parametersBuilder.setPreferredAudioLanguages()
            SettingsRepository.TRACK_DEVICE -> parametersBuilder.setPreferredAudioLanguages(*getDeviceLanguages())
            else -> parametersBuilder.setPreferredAudioLanguage(audioPref)
        }

        // Subtitle Language & CaptioningManager
        val captioningManager = appContext.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager
        if (captioningManager == null || !captioningManager.isEnabled) {
            parametersBuilder.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
        }

        val subPref = settingsRepo.getPreferredSubLang()
        if (subPref == SettingsRepository.TRACK_DEVICE && captioningManager?.locale != null) {
            parametersBuilder.setPreferredTextLanguage(captioningManager.locale?.toLanguageTag())
        } else {
            when (subPref) {
                SettingsRepository.TRACK_DEFAULT -> parametersBuilder.setPreferredTextLanguages()
                SettingsRepository.TRACK_DEVICE -> parametersBuilder.setPreferredTextLanguages(*getDeviceLanguages())
                else -> parametersBuilder.setPreferredTextLanguage(subPref)
            }
        }

        trackSelector.setParameters(parametersBuilder)

        val renderersFactory = object : DefaultRenderersFactory(appContext) {
            init {
                setMediaCodecSelector(mediaCodecSelector)
            }

            override fun buildVideoRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                eventHandler: Handler,
                eventListener: VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long,
                out: ArrayList<Renderer>
            ) {
                val start = out.size
                // Media3 1.9.0 рефлексивно добавляет незавершенный ExperimentalFfmpegVideoRenderer.
                // Подключаем только реально работающие видеорендереры; аудио FFmpeg не затрагиваем.
                val mode = settingsRepo.getVideoDecoderPriority()
                super.buildVideoRenderers(
                    context, EXTENSION_RENDERER_MODE_OFF, mediaCodecSelector, enableDecoderFallback,
                    eventHandler, eventListener, allowedVideoJoiningTimeMs, out
                )
                if (mode != EXTENSION_RENDERER_MODE_OFF &&
                    runCatching { Dav1dLibrary.isAvailable() }.getOrDefault(false)) {
                    val config = Av1DecoderConfig.forMode(settingsRepo.isAv1ThroughputEnabled(),
                        Runtime.getRuntime().availableProcessors())
                    val av1 = Libdav1dVideoRenderer(
                        allowedVideoJoiningTimeMs, eventHandler, eventListener,
                        DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
                        config.threads, config.frameDelay, config.inputBuffers, config.outputBuffers, false
                    )
                    Log.i("LunaCodec", "dav1d config: threads=${config.threads}, frameDelay=${config.frameDelay}, inputBuffers=${config.inputBuffers}, outputBuffers=${config.outputBuffers}")
                    val index = if (mode == EXTENSION_RENDERER_MODE_PREFER) start else out.size
                    out.add(index, av1)
                    Log.i("LunaCodec", "AV1 extension=dav1d, priority=$mode")
                }
                if (!mapDvToHevc) return
                // При подмене DV на HEVC стандартный рендерер заменяем на тот, что не подменяет декодер
                // для профилей без совместимого слоя HEVC (профиль 5 и др.). Параметры - как в DefaultRenderersFactory
                val index = (start until out.size).firstOrNull { out[it] is MediaCodecVideoRenderer } ?: return
                out[index] = DolbyVisionVideoRenderer(
                    MediaCodecVideoRenderer.Builder(context)
                        .setCodecAdapterFactory(getCodecAdapterFactory())
                        .setMediaCodecSelector(mediaCodecSelector)
                        .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                        .setEnableDecoderFallback(enableDecoderFallback)
                        .setEventHandler(eventHandler)
                        .setEventListener(eventListener)
                        .setMaxDroppedFramesToNotify(DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
                )
            }

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink, // <-- Стандартный Sink от ExoPlayer
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>
            ) {
                // Компрессор работает только в цепочке декодированного PCM, не в IEC/битстриме.
                val levelSound = settingsRepo.isDynamicRangeCompressionEnabled() && !settingsRepo.isTunnelingEnabled()
                val baseSink = if (settingsRepo.isStereoDownmixEnabled()) {
                    // Если нужен Downmix -> создаем свой Sink с процессором

                    // Ограничиваем аудиобуффер, чтобы не упасть по памяти
                    val bufferSizeProvider = DefaultAudioSink.AudioTrackBufferSizeProvider {
                            minSize, encoding, outputMode, pcmFrameSize, sampleRate, bitrate, speed ->

                        // Получаем стандартный размер, рассчитанный ExoPlayer
                        val standardSize = DefaultAudioSink.AudioTrackBufferSizeProvider.DEFAULT
                            .getBufferSizeInBytes(
                                minSize,
                                encoding,
                                outputMode,
                                pcmFrameSize,
                                sampleRate,
                                bitrate,
                                speed
                            )

                        standardSize.coerceAtMost(256 * 1024) // 256КБ должно хватить
                    }

                    val audioOutputProvider = AudioTrackAudioOutputProvider.Builder(appContext)
                        .setAudioTrackBufferSizeProvider(bufferSizeProvider)
                        .build()
                    //~ Ограничиваем аудиобуффер, чтобы не упасть по памяти

                    val sinkBuilder = DefaultAudioSink.Builder(appContext)
                        .setEnableAudioOutputPlaybackParameters(true)
                        .setEnableFloatOutput(false) // Важно для стабильности Downmix на старых чипах
                        .setAudioOutputProvider(audioOutputProvider) // Ограничиваем аудиобуффер, чтобы не упасть по памяти

                    val mixingProcessor = ChannelMixingAudioProcessor()
                    val matrices = AudioMixerLogic.createMatrices(settingsRepo)
                    matrices.forEach { matrix ->
                        mixingProcessor.putChannelMixingMatrix(matrix)
                    }

                    val processors = mutableListOf<AudioProcessor>(mixingProcessor)
                    if (levelSound) processors.add(PcmDynamicsProcessor())
                    sinkBuilder.setAudioProcessorChain(
                        DefaultAudioSink.DefaultAudioProcessorChain(*processors.toTypedArray())
                    )

                    sinkBuilder.build()
                } else if (levelSound) {
                    // Без даунмикса сохраняем количество каналов; PCM 16 bit обрабатывается,
                    // прямой вывод кодированных форматов остаётся за AudioSink.
                    DefaultAudioSink.Builder(appContext)
                        .setEnableAudioOutputPlaybackParameters(true)
                        .setEnableFloatOutput(false)
                        .setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(PcmDynamicsProcessor()))
                        .build()
                } else {
                    // Если обработка не нужна -> используем стандартный Sink
                    audioSink
                }
                // DTS-HD MA и TrueHD через несущую IEC 61937 поверх любого из Sink: даунмикс касается только
                // декодированного PCM, а битстрим и так идет мимо процессоров
                val iec = if (settingsRepo.isHdAudioIecEnabled()) IecCarrierOutput.wrap(appContext, baseSink) else null
                iecSink = iec
                val finalSink = iec ?: baseSink

                // Приоритет встроенного FFmpeg - своя настройка аудио
                super.buildAudioRenderers(
                    context,
                    settingsRepo.getAudioDecoderPriority(),
                    mediaCodecSelector,
                    enableDecoderFallback,
                    finalSink,
                    eventHandler,
                    eventListener,
                    out
                )
            }
        }.apply {
            // Режим для остальных рендереров; видео и аудио берут свои настройки в build*Renderers
            setExtensionRendererMode(settingsRepo.getVideoDecoderPriority())
            setEnableDecoderFallback(true) // Перебор доступных MediaCodec при ошибке инициализации, не универсальный SW-декодер
        }

        // Объем буфера из настроек применяется только к сетевому видео,
        // локальные файлы и режим "Авто" буферизуются с прежними параметрами
        val networkBufferMB = settingsRepo.getTargetBufferCorrectMB()
        networkBufferBytes = if (networkBufferMB > 0) {
            (networkBufferMB * 1024 * 1024).coerceAtMost(NetworkBufferLoadControl.maxBufferBytesForHeap())
        } else {
            C.LENGTH_UNSET
        }
        val loadControl = NetworkBufferLoadControl.create(networkBufferMB)
        bufferAllocator = loadControl.bufferAllocator

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        // Apply initial parameters in the builder rather than sending several
        // changes to the newly started playback thread before prepare().
        val player = startupTrace("engine.build") { ExoPlayer.Builder(appContext, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setSkipSilenceEnabled(settingsRepo.isSkipSilenceEnabled())
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(settingsRepo.getSeekBackSeconds() * 1000L)
            .setSeekForwardIncrementMs(settingsRepo.getSeekForwardSeconds() * 1000L)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(appContext, extractorsFactory)
                    .setDataSourceFactory(createParsingDataSourceFactory())
                    .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            )
            .build() }

        // --- LoudnessEnhancer ---
        player.addListener(object : Player.Listener {
            override fun onEvents(eventPlayer: Player, events: Player.Events) {
                // Audio-only playback never produces a video frame sample.
                if (eventPlayer === exoPlayer && eventPlayer.isPlaying &&
                    !eventPlayer.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
                    enableEpisodePreloadAfterStartup(player)
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                initLoudnessEnhancer(audioSessionId)
            }

            override fun onMediaItemTransition(mediaItem: Media3MediaItem?, reason: Int) {
                // Новое видео снова может идти через несущую, даже если прошлое не подошло
                iecSink?.beginMediaItem()
                resetVideoFrameSample()
            }
        })
        if (player.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            initLoudnessEnhancer(player.audioSessionId)
        }

        playerListener?.let { player.addListener(it) }

        measuredBandwidthBps = null
        downloadRate.reset()
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                videoDecoderName = decoderName
                resetVideoFrameSample()
                Log.i("LunaCodec", "video decoder=$decoderName initMs=$initializationDurationMs")
            }

            override fun onVideoDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
                if (videoDecoderName == decoderName) {
                    videoDecoderName = null
                    resetVideoFrameSample()
                }
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                Log.i("LunaCodec", "audio decoder=$decoderName initMs=$initializationDurationMs")
            }

            override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
                val diagnostic = (videoCodecError as? android.media.MediaCodec.CodecException)?.diagnosticInfo
                Log.w("LunaCodec", "video codec error=${videoCodecError.javaClass.simpleName}, diagnostic=$diagnostic")
            }

            override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
                val diagnostic = (audioCodecError as? android.media.MediaCodec.CodecException)?.diagnosticInfo
                Log.w("LunaCodec", "audio codec error=${audioCodecError.javaClass.simpleName}, diagnostic=$diagnostic")
            }

            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                if (droppedFrames > 0) Log.w("LunaCodec", "dropped video frames=$droppedFrames elapsedMs=$elapsedMs")
            }

            override fun onLoadStarted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData
            ) {
                if (player === exoPlayer) traceStartupLoad("start", eventTime, loadEventInfo, mediaLoadData)
            }

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData
            ) {
                if (player === exoPlayer) traceStartupLoad("done", eventTime, loadEventInfo, mediaLoadData)
            }

            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean
            ) {
                // Не логируем URI, заголовки или текст исключения (в них бывают токены).
                Log.w("LunaNetwork", "load error: type=${mediaLoadData.dataType}, cause=${error.javaClass.simpleName}, bytes=${loadEventInfo.bytesLoaded}, canceled=$wasCanceled")
            }

            override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int,
                                             totalBytesLoaded: Long, bitrateEstimate: Long) {
                downloadRate.sample(android.os.SystemClock.elapsedRealtime(), totalLoadTimeMs, totalBytesLoaded)
                if (totalLoadTimeMs > 0 && totalBytesLoaded > 0 && bitrateEstimate > 0) {
                    measuredBandwidthBps = bitrateEstimate
                    bandwidthSampleTimeMs = android.os.SystemClock.elapsedRealtime()
                }
            }

            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
            ) {
                Log.i("LunaCodec", "video format=${format.sampleMimeType}, codecs=${format.codecs}, size=${format.width}x${format.height}, fps=${format.frameRate}, hdr=${MediaFormatHelper.getHdrInfo(format)}, bitrate=${format.bitrate}")
                resetVideoFrameSample()
                onVideoFormatChanged?.invoke(format)
            }

            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                config: AudioSink.AudioTrackConfig
            ) {
                // config.encoding говорит нам, в каком формате данные идут на железо.
                // Если это PCM (16-bit, Float), значит плеер декодировал звук.
                // Если это AC3, DTS и т.д., значит работает Passthrough.
                // Несущая IEC 61937 учитывается как PCM 16 бит, поэтому спрашиваем и ее
                isDirectAudioOutput = !Util.isEncodingLinearPcm(config.encoding) || iecSink?.isCarrierActive == true
                // На несущей AudioTrack видит PCM 16 бит 7.1, а на ресивер уходит TrueHD или DTS-HD как есть
                val carrierCodec = iecSink?.carrierCodecLabel
                if (carrierCodec != null) {
                    onAudioOutputFormatChanged?.invoke("$carrierCodec (IEC 61937)")
                } else {
                    val encodingName = MediaFormatHelper.getAudioCodecName(config.encoding)
                    val channelStr = MediaFormatHelper.getChannelConfigString(config.channelConfig)
                    onAudioOutputFormatChanged?.invoke("$encodingName $channelStr")
                }
                // Туннелирование касается видео (кадры идут прямо в аппаратный вывод), показывается у видео
                tunnelingForStatistics = config.tunneling
                onTunnelingChanged?.invoke(config.tunneling)
            }

            override fun onAudioTrackReleased(
                eventTime: AnalyticsListener.EventTime,
                config: AudioSink.AudioTrackConfig
            ) {
                tunnelingForStatistics = null
                isDirectAudioOutput = false
            }
        })

        this.exoPlayer = player
        player.setPauseAtEndOfMediaItems(!settingsRepo.isAutoAdvanceEnabled())
        suspendEpisodePreload(player)

        // 6. Restore State
        if (currentMediaItems.isNotEmpty()) {
            beginStartupNetworkTrace()
            val sources = buildMediaSources(currentMediaItems)
            player.setMediaSources(sources, currentWindowIndex, currentPosition)
            player.playWhenReady = playWhenReady
            player.prepare()
        }

        if (!deferMediaSession) publishMediaSession()
        onPlayerCreated?.invoke(player)
    }

    /** Publish Android's transport controls once the startup view has had a chance to draw. */
    fun publishMediaSession() {
        val player = exoPlayer ?: return
        if (mediaSession != null) return
        // --- MediaSession ---
        if (player.canAdvertiseSession()) {
            try {
                // ID уникален в процессе: при открытии файла из другого приложения новый экран плеера создает
                // сессию раньше, чем старый освободит свою, и одинаковый ID ("") дал бы IllegalStateException
                val sessionPlayer = object : ForwardingPlayer(player) {
                    override fun stop() {
                        onStopRequested?.invoke() ?: super.stop()
                    }
                }
                mediaSession = startupTrace("engine.mediaSession") {
                    MediaSession.Builder(appContext, sessionPlayer)
                        .setId("luna-player-${sessionCounter.incrementAndGet()}")
                        .build()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /**
     * Dolby Vision можно выводить как есть: есть системный DV декодер и экран сообщает о поддержке DV.
     * Иначе (режим "Авто") видео играет базовым слоем HEVC.
     */
    @Suppress("DEPRECATION")
    private fun isDolbyVisionSupported(): Boolean {
        // A non-DV display cannot use native DV even if a decoder exists.
        // Avoid enumerating codecs just to obtain a negative capability result.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val display = (appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
            ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
        val hdrTypes = display.hdrCapabilities?.supportedHdrTypes?.toMutableSet() ?: mutableSetOf()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            hdrTypes.addAll(display.mode.supportedHdrTypes.toList())
        }
        if (Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION !in hdrTypes) {
            Log.i("PlayerManager", "Dolby Vision: display=false, decoder query skipped")
            return false
        }
        val hasDecoder = try {
            MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false).isNotEmpty()
        } catch (e: MediaCodecUtil.DecoderQueryException) {
            false
        }
        Log.i("PlayerManager", "Dolby Vision: decoder=$hasDecoder, display=true")
        return hasDecoder
    }

    private fun buildMediaSources(exoItems: List<Media3MediaItem>): List<MediaSource> {
        // Метаданные и заголовки принадлежат конкретному элементу, включая предзагрузку.
        return exoItems.map { exoItem ->
            val headers = headersByMediaId[exoItem.mediaId].orEmpty()
            val local = exoItem.localConfiguration
            val uri = local?.uri
            val mimeType = resolvedTypeFor(uri?.toString().orEmpty())
                ?: local?.mimeType
                ?: uri?.let(MediaFormatHelper::getVideoMimeType)
            val isHls = mimeType == MimeTypes.APPLICATION_M3U8

            if (isHls) {
                HlsMediaSource.Factory(createParsingDataSourceFactory(headers, exoItem.mediaId))
                    // Extractor factories are mutable; don't share one between playlist items.
                    .setExtractorFactory(DefaultHlsExtractorFactory(tsExtractorFlags, false))
                    .setAllowChunklessPreparation(true)
                    .setPlaylistParserFactory(HlsStartupPlaylistParserFactory())
                    .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                    .createMediaSource(exoItem)
            } else {
                DefaultMediaSourceFactory(appContext, extractorsFactory)
                    .setDataSourceFactory(createParsingDataSourceFactory(headers, exoItem.mediaId))
                    .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                    .createMediaSource(exoItem)
            }
        }
    }

    private fun initLoudnessEnhancer(audioSessionId: Int) {
        try {
            loudnessEnhancer?.release()
            val boost = settingsRepo.getLoudnessBoost()
            if (boost > 0) {
                loudnessEnhancer = LoudnessEnhancer(audioSessionId)
                loudnessEnhancer?.setTargetGain(boost)
                loudnessEnhancer?.enabled = true
            } else {
                loudnessEnhancer = null
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Применяет настройки, которые не требуют пересоздания плеера.
     */
    fun applyLiveSettings() {
        val player = exoPlayer ?: return
        player.setPauseAtEndOfMediaItems(!settingsRepo.isAutoAdvanceEnabled())
        if (!settingsRepo.isEpisodePreloadEnabled() && episodePreloadEnabled) {
            suspendEpisodePreload(player)
        }
        updateTrackSelectionParameters()
        player.skipSilenceEnabled = settingsRepo.isSkipSilenceEnabled()
        if (player.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            initLoudnessEnhancer(player.audioSessionId)
        }
    }

    fun updateTrackSelectionParameters() {
        val player = exoPlayer ?: return
        val audioPref = settingsRepo.getPreferredAudioLang()
        val subPref = settingsRepo.getPreferredSubLang()

        val builder = player.trackSelectionParameters.buildUpon()

        when (audioPref) {
            SettingsRepository.TRACK_DEFAULT -> builder.setPreferredAudioLanguages()
            SettingsRepository.TRACK_DEVICE -> builder.setPreferredAudioLanguages(*getDeviceLanguages())
            else -> builder.setPreferredAudioLanguage(audioPref)
        }

        when (subPref) {
            SettingsRepository.TRACK_DEFAULT -> builder.setPreferredTextLanguages()
            SettingsRepository.TRACK_DEVICE -> builder.setPreferredTextLanguages(*getDeviceLanguages())
            else -> builder.setPreferredTextLanguage(subPref)
        }

        player.trackSelectionParameters = builder.build()
    }

    private fun getDeviceLanguages(): Array<String> {
        val locales = LocaleListCompat.getAdjustedDefault()
        val languages = mutableListOf<String>()
        for (i in 0 until locales.size()) {
            locales.get(i)?.language?.let { languages.add(it) }
        }
        return languages.toTypedArray()
    }

    fun getResolvedMimeType(uri: android.net.Uri): String? = resolvedTypeFor(uri.toString())

    // Тип запоминается по URL из OkHttp: он может быть перекодирован (кириллица, пробелы, "|")
    private fun resolvedTypeFor(url: String): String? =
        StreamTypeLogic.resolvedType(resolvedMediaTypes, url) { it.toHttpUrlOrNull()?.toString() }

    /**
     * Если передана одна ссылка на .m3u/.m3u8, проверяет, не плейлист ли это (IPTV/список файлов).
     *
     * Ссылка скачивается один раз. Плейлист M3U разбирается в список элементов. HLS (любой тег #EXT-X-)
     * и прочее остаются как есть, а уже скачанный ответ отдается плееру без повторного запроса.
     *
     * @return список элементов M3U или null, если это не M3U плейлист.
     */
    suspend fun expandM3u(items: List<MediaItem>, force: Boolean = false): List<MediaItem>? = withContext(Dispatchers.IO) {
        prefetchStore.clear()
        val item = items.singleOrNull() ?: return@withContext null
        if (!force && !isM3uCandidate(item.uri)) return@withContext null

        try {
            val scheme = item.uri.scheme?.lowercase()
            val content = if (scheme == "http" || scheme == "https") {
                fetchForProbe(item)
            } else {
                appContext.contentResolver.openInputStream(item.uri)?.use { input ->
                    readLimited(input)?.toString(Charsets.UTF_8)
                }
            } ?: return@withContext null

            if (M3uParser.isPlaylist(content)) {
                M3uParser.parse(content, item.uri, item.headers).ifEmpty { null }
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w("PlayerManager", "M3U probe failed: ${e.message}")
            null
        }
    }

    /** Одна ссылка на .m3u/.m3u8 - ее нужно проверить на плейлист M3U. */
    fun isM3uCandidate(items: List<MediaItem>): Boolean {
        val item = items.singleOrNull() ?: return false
        return isM3uCandidate(item.uri)
    }

    private fun isM3uCandidate(uri: android.net.Uri): Boolean {
        val path = uri.path?.lowercase() ?: return false
        return path.endsWith(".m3u") || path.endsWith(".m3u8")
    }

    /**
     * Скачивает ссылку для проверки. Если это не плейлист M3U, сохраняет ответ для плеера.
     * @return текст ответа или null (не текст / ошибка / слишком большой).
     */
    private fun fetchForProbe(item: MediaItem): String? {
        val uriString = item.uri.toString()
        val requestBuilder = Request.Builder().url(uriString)
        item.headers.forEach { (k, v) -> requestBuilder.header(k, v) }
        if (item.headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            requestBuilder.header("User-Agent", USER_AGENT)
        }

        httpCalls.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) return null
            // Видео/аудио по ссылке .m3u - не плейлист, плеер откроет его сам (audio/x-mpegurl - плейлист)
            if (M3uParser.isMediaContentType(response.header("Content-Type"))) return null
            val contentLength = response.body.contentLength()
            if (contentLength > MAX_PROBE_BYTES) return null

            val data = readLimited(response.body.byteStream()) ?: return null
            val text = data.toString(Charsets.UTF_8)

            if (!M3uParser.isPlaylist(text)) {
                // HLS и прочее: отдаем плееру уже скачанный ответ
                prefetchStore.put(
                    uriString,
                    PrefetchedResponse(data, response.request.url.toString().toUri(), response.headers.toMultimap())
                )
                if (text.contains("#EXT-X-")) {
                    probedMediaTypes[uriString] = MimeTypes.APPLICATION_M3U8
                }
            }
            return text
        }
    }

    private fun readLimited(input: InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            total += count
            if (total > MAX_PROBE_BYTES) return null
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    // Immutable configuration is identical for every playlist entry.
    private val sharedLiveConfig by lazy(LazyThreadSafetyMode.NONE) {
        // Даем плееру больше времени на "переваривание" битых кадров,
        // отодвигая точку воспроизведения дальше от края трансляции.
        Media3MediaItem.LiveConfiguration.Builder()
            .setTargetOffsetMs(15000) // увеличили до 15 сек
            .setMaxOffsetMs(30000)    // Максимальное отставание
            .setMaxPlaybackSpeed(1.05f) // Разрешаем ускоряться до 1.05x чтобы догнать поток
            .build()
    }

    private fun buildExoItem(item: MediaItem): Media3MediaItem {
        val subConfigs = item.subtitles.mapIndexed { index, sub ->
            Media3MediaItem.SubtitleConfiguration.Builder(sub.uri)
                .apply { if (item.justPlus != null) setId("jp-sub-$index") }
                .setMimeType(sub.mimeType)
                .setLanguage(sub.language ?: "ext")
                .setLabel(sub.name ?: sub.filename)
                .setSelectionFlags(if (sub.selected != false) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtworkUri(item.posterUri)
            .build()

        return Media3MediaItem.Builder()
            .setMediaId(item.uuid)
            .setUri(item.uri)
//            .setMimeType(mimeType)
            .setMediaMetadata(metadata)
            .setSubtitleConfigurations(subConfigs)
            .setLiveConfiguration(sharedLiveConfig)
            .build()
    }

    /**
     * Перезагружает плейлист с измененными элементами (например, добавлены субтитры) с той же позиции.
     */
    fun reloadPlaylistItems(items: List<MediaItem>, index: Int, positionMs: Long,
                            shouldPlay: Boolean = true, resetTrackMetadata: Boolean = false) {
        if (resetTrackMetadata) items.getOrNull(index)?.uuid?.let { trackInfoByMediaId.remove(it) }
        headersByMediaId = items.associate { it.uuid to it.headers }
        reloadMediaItems(items.map { buildExoItem(it) }, index, positionMs, shouldPlay)
    }

    fun loadPlaylist(items: List<MediaItem>, startIndex: Int, startPosMs: Long = 0) {
        beginStartupNetworkTrace()
        downloadRate.reset()
        trackInfoByMediaId.clear()
        preloadNextEpisode = items.size > 1 && items.all { it.justPlus != null }
        resolvedMediaTypes.clear() // Очищаем кэш типов при новой загрузке
        resolvedMediaTypes.putAll(probedMediaTypes)
        probedMediaTypes.clear()

        val safeStartIndex = if (items.isEmpty()) 0 else startIndex.coerceIn(0, items.lastIndex)
        headersByMediaId = items.associate { it.uuid to it.headers }

        val exoItems = startupTrace("playlist.buildItems") { items.map { buildExoItem(it) } }

        currentMediaItems = exoItems
        currentWindowIndex = safeStartIndex
        currentPosition = if (startPosMs <= 0L) C.TIME_UNSET else startPosMs
        playWhenReady = true
        // Новый плейлист снова может идти через несущую, даже если прошлое видео не подошло
        iecSink?.beginMediaItem()

        if (exoPlayer == null) {
            initializePlayer()
        } else {
            val sources = startupTrace("playlist.buildSources") { buildMediaSources(exoItems) }
            exoPlayer?.let { suspendEpisodePreload(it) }
            startupTrace("playlist.setSources") { exoPlayer?.setMediaSources(sources, safeStartIndex, currentPosition) }
            exoPlayer?.playWhenReady = true
            startupTrace("playlist.prepare") { exoPlayer?.prepare() }
        }
    }

    /**
     * Перезагружает плейлист в текущий плеер (восстановление после ошибки).
     * Источники собираются через [buildMediaSources], чтобы сохранить
     * кастомные экстракторы и ParsingDataSource.
     */
    fun reloadMediaItems(items: List<Media3MediaItem>, index: Int, positionMs: Long, shouldPlay: Boolean = true) {
        val player = exoPlayer ?: return
        currentMediaItems = items
        currentWindowIndex = index
        currentPosition = positionMs
        suspendEpisodePreload(player)
        beginStartupNetworkTrace()
        player.setMediaSources(buildMediaSources(items), index, positionMs)
        player.playWhenReady = shouldPlay
        player.prepare()
    }

    fun releasePlayer(isFinalRelease: Boolean = false, saveState: Boolean = true) {
        tunnelingForStatistics = null
        videoDecoderName = null
        resetVideoFrameSample()
        exoPlayer?.let { player ->
            if (saveState) {
                currentWindowIndex = player.currentMediaItemIndex
                currentPosition = player.currentPosition
                playWhenReady = player.playWhenReady
            }
            playerListener?.let { player.removeListener(it) }
            player.release()
        }
        mediaSession?.release()
        mediaSession = null
        loudnessEnhancer?.release()
        loudnessEnhancer = null
        exoPlayer = null

        // Зануляем коллбеки ТОЛЬКО если это полное уничтожение плеера (выход из приложения),
        // чтобы не сломать "горячую перезагрузку" при смене настроек.
        if (isFinalRelease) {
            // После окончательного release эти данные не нужны для восстановления.
            bufferAllocator = null
            currentMediaItems = emptyList()
            headersByMediaId = emptyMap()
            trackInfoByMediaId.clear()
            resolvedMediaTypes.clear()
            probedMediaTypes.clear()
            prefetchStore.clear()
            measuredBandwidthBps = null
            bandwidthSampleTimeMs = 0L
            playerListener = null
            onMetadataAvailable = null
            onPlayerCreated = null
            onVideoFormatChanged = null
            onVideoStatisticsChanged = null
            onAudioOutputFormatChanged = null
            onTunnelingChanged = null
        }
    }

    fun getTrackMetadata(): Map<Int, UnifiedMetadataReader.TrackInfo> =
        exoPlayer?.currentMediaItem?.mediaId?.let { trackInfoByMediaId[it] }.orEmpty()

    /** Keep the existing next-episode preloading policy, but only after current playback advances. */
    private fun suspendEpisodePreload(player: ExoPlayer) {
        episodePreloadEnabled = false
        player.setPreloadConfiguration(ExoPlayer.PreloadConfiguration.DEFAULT)
    }

    private fun enableEpisodePreloadAfterStartup(player: ExoPlayer) {
        if (player !== exoPlayer || !preloadNextEpisode || episodePreloadEnabled || !player.isPlaying ||
            !settingsRepo.isEpisodePreloadEnabled()) return
        episodePreloadEnabled = true
        player.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(10_000_000L))
        Log.i("LunaNetwork", "episodePreload enabled after playback startup")
    }

    // Оценка пропускной способности только после реального сетевого измерения.
    fun resetVideoFrameSample() {
        videoFrameMonitor.reset()
        if (lastVideoStatistics != null) publishVideoStatistics(null)
        nextVideoSampleMs = 0L
        lastVideoSamplePositionMs = null
    }

    /** Выводим измеренные FPS по счетчикам кадров, не по частоте строк gralloc. */
    fun sampleVideoPerformance(p: ExoPlayer) {
        if (p !== exoPlayer || !p.isPlaying || p.playbackState != Player.STATE_READY) {
            resetVideoFrameSample()
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < nextVideoSampleMs) return
        nextVideoSampleMs = now + VideoFrameMonitor.INTERVAL_MS
        val counters = p.videoDecoderCounters ?: return
        counters.ensureUpdated()
        val format = p.videoFormat ?: return
        val position = p.currentPosition
        val positionDelta = lastVideoSamplePositionMs?.let { position - it }
        lastVideoSamplePositionMs = position
        val report = videoFrameMonitor.sample(now, counters.renderedOutputBufferCount,
            counters.droppedBufferCount, format.frameRate, p.playbackParameters.speed) ?: return
        if (videoStatisticsEnabled) {
            publishVideoStatistics(VideoStatistics(videoDecoderName,
                format.frameRate.takeIf { it.isFinite() && it > 0f },
                report.renderedFps, report.dropped, report.elapsedMs,
                format.bitrate.takeIf { it > 0 },
                format.width, format.height,
                MediaFormatHelper.getShortVideoCodecName(format).takeIf { it.isNotBlank() },
                MediaFormatHelper.videoColorFormat(format), tunnelingForStatistics))
        }
        // A single prerendered frame or READY alone is not proof that video is moving.
        if (report.rendered > 1 && (positionDelta ?: 0L) > 0L) {
            enableEpisodePreloadAfterStartup(p)
        }
        val ahead = (p.bufferedPosition - position).coerceAtLeast(0L)
        val thermalStatus = if (Build.VERSION.SDK_INT >= 29) runCatching {
            (appContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.currentThermalStatus
        }.getOrNull() else null
        Log.i("LunaCodec", "video sample: decoder=${videoDecoderName ?: "unknown"}, " +
            "format=${format.sampleMimeType}, size=${format.width}x${format.height}, " +
            "rendered=${report.rendered}, dropped=${report.dropped}, elapsedMs=${report.elapsedMs}, " +
            "renderedFps=${report.renderedFps}, expectedFps=${report.expectedFps}, bufferMs=$ahead, " +
            "positionMs=$position, positionDeltaMs=$positionDelta, speed=${p.playbackParameters.speed}, " +
            "thermal=${thermalStatus ?: "unknown"}")
    }

    fun getRecentDownloadBytesPerSecond(): Long? =
        downloadRate.recent(android.os.SystemClock.elapsedRealtime())

    fun getMeasuredBandwidthBps(): Long? =
        measuredBandwidthBps?.takeIf { android.os.SystemClock.elapsedRealtime() - bandwidthSampleTimeMs <= 60_000L }

    /**
     * Заполненность буфера (0-100) по объему, если для текущего сетевого видео задан размер в МБ.
     * null - режим "Авто" или локальный файл: процент считается по времени, как раньше.
     */
    fun getNetworkBufferFillPercent(): Int? {
        val player = exoPlayer ?: return null
        val allocator = bufferAllocator ?: return null
        if (networkBufferBytes == C.LENGTH_UNSET) return null
        val scheme = player.currentMediaItem?.localConfiguration?.uri?.scheme
        if (scheme.isNullOrEmpty() || scheme in DefaultLoadControl.LOCAL_PLAYBACK_SCHEMES) return null
        return ((allocator.totalBytesAllocated * 100L) / networkBufferBytes).toInt().coerceIn(0, 100)
    }

    fun togglePlayPause() {
        val player = exoPlayer ?: return
        // Ориентируемся на playWhenReady, а не на isPlaying: во время буферизации
        // isPlaying == false, но пользователь ожидает именно паузу.
        val state = player.playbackState
        if (player.playWhenReady && state != Player.STATE_ENDED && state != Player.STATE_IDLE) {
            player.pause()
        } else {
            when (state) {
                Player.STATE_ENDED -> player.seekToDefaultPosition()
                Player.STATE_IDLE -> player.prepare()
            }
            player.play()
        }
    }

    fun seekForward() {
        exoPlayer?.let {
            val target = it.currentPosition + settingsRepo.getSeekForwardSeconds() * 1000L
            // Для потоков с неизвестной длительностью duration == C.TIME_UNSET,
            // а seekTo(C.TIME_UNSET) означает переход в начало.
            val duration = it.duration
            it.seekTo(if (duration != C.TIME_UNSET) target.coerceAtMost(duration) else target)
        }
    }

    fun seekBack() {
        exoPlayer?.let { it.seekTo((it.currentPosition - settingsRepo.getSeekBackSeconds() * 1000L).coerceAtLeast(0)) }
    }
}
