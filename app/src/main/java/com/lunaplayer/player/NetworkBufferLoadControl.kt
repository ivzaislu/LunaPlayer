package com.lunaplayer.player

import android.text.TextUtils
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator

/**
 * LoadControl с буфером, заданным пользователем в мегабайтах, только для сетевого видео.
 *
 * Локальные файлы (file://, content:// и т.п.) и режим "Авто" (targetBufferBytes == C.LENGTH_UNSET)
 * используют параметры по времени. Для сетевого «Авто» поддерживаем 48–50 секунд.
 *
 * При заданном объеме для сети лимит по времени снимается: плеер грузит данные,
 * пока не заполнит указанный объем памяти.
 *
 * В любом режиме объем буфера ограничен доступной памятью приложения (см. maxBufferBytesForHeap): буфер хранится в куче Java,
 * и на ТВ с маленькой кучей (192 МБ) высокобитрейтное 4K видео иначе падало с OutOfMemoryError
 * (минимальные 15 с буфера при ~100 Мбит/с - это ~190 МБ).
 */
class NetworkBufferLoadControl private constructor(
    val bufferAllocator: DefaultAllocator,
    private val networkTargetBufferBytes: Int,
    streamingMinBufferMs: Int,
    streamingMaxBufferMs: Int,
    streamingPrioritizeTime: Boolean
) : DefaultLoadControl(
    bufferAllocator,
    streamingMinBufferMs,
    MIN_BUFFER_MS,
    streamingMaxBufferMs,
    MAX_BUFFER_MS,
    BUFFER_FOR_PLAYBACK_MS,
    BUFFER_FOR_PLAYBACK_MS,
    BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    C.LENGTH_UNSET,
    streamingPrioritizeTime,
    // Время не приоритетнее объема: иначе буфер растет до 15 с, даже если не помещается в память
    false,
    DefaultLoadControl.DEFAULT_BACK_BUFFER_DURATION_MS,
    DefaultLoadControl.DEFAULT_RETAIN_BACK_BUFFER_FROM_KEYFRAME,
    emptyMap()
) {
    private val window = Timeline.Window()
    private val period = Timeline.Period()

    override fun calculateTargetBufferBytes(
        parameters: LoadControl.Parameters,
        trackSelectionArray: Array<out ExoTrackSelection?>
    ): Int {
        val target = if (networkTargetBufferBytes != C.LENGTH_UNSET && !isLocalPlayback(parameters)) {
            networkTargetBufferBytes
        } else {
            if (isLocalPlayback(parameters)) super.calculateTargetBufferBytes(parameters, trackSelectionArray)
            else maxBufferBytesForHeap()
        }
        return target.coerceAtMost(maxBufferBytesForHeap())
    }

    // Предзагрузка следующего эпизода только после загрузки текущего и в пределах того же бюджета.
    override fun shouldContinuePreloading(
        playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaPeriodId, bufferedDurationUs: Long
    ): Boolean {
        val windowIndex = timeline.getPeriodByUid(mediaPeriodId.periodUid, period).windowIndex
        if (timeline.getWindow(windowIndex, window).isLive) return false
        val limit = maxBufferBytesForHeap().let {
            if (networkTargetBufferBytes == C.LENGTH_UNSET) it else minOf(it, networkTargetBufferBytes)
        }
        return bufferAllocator.totalBytesAllocated < limit &&
            super.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
    }

    // Повторяет логику DefaultLoadControl.isLocalPlayback (она private)
    private fun isLocalPlayback(parameters: LoadControl.Parameters): Boolean {
        val windowIndex = parameters.timeline
            .getPeriodByUid(parameters.mediaPeriodId.periodUid, period).windowIndex
        val uri = parameters.timeline.getWindow(windowIndex, window).mediaItem
            .localConfiguration?.uri ?: return false
        val scheme = uri.scheme
        return TextUtils.isEmpty(scheme) || DefaultLoadControl.LOCAL_PLAYBACK_SCHEMES.contains(scheme)
    }

    companion object {
        // Текущие параметры буферизации плеера
        const val MIN_BUFFER_MS = 15_000
        const val MAX_BUFFER_MS = 50_000
        const val STREAMING_REFILL_MS = 48_000
        const val BUFFER_FOR_PLAYBACK_MS = 500
        const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 5_000

        // При заданном объеме буфера лимит по времени фактически снимается (~13 часов)
        private const val UNLIMITED_BUFFER_MS = 50_000_000

        // Память, которую оставляем приложению без буфера (UI, постеры, рендер и т.п.):
        // половина кучи, но не меньше 64 МБ и не больше 160 МБ
        private const val MIN_HEAP_RESERVE_BYTES = 64L * 1024 * 1024
        private const val MAX_HEAP_RESERVE_BYTES = 160L * 1024 * 1024
        private const val MIN_BUFFER_BYTES = 16 * 1024 * 1024

        /**
         * Максимальный объем буфера, который помещается в кучу приложения.
         * Куча 100 МБ -> 36 МБ, 192 МБ -> 96 МБ, 512 МБ -> 352 МБ, 1024 МБ -> 864 МБ.
         */
        fun maxBufferBytesForHeap(): Int = maxBufferBytesForHeap(Runtime.getRuntime().maxMemory())

        internal fun maxBufferBytesForHeap(maxHeap: Long): Int {
            val reserve = (maxHeap / 2).coerceIn(MIN_HEAP_RESERVE_BYTES, MAX_HEAP_RESERVE_BYTES)
            return (maxHeap - reserve).coerceIn(MIN_BUFFER_BYTES.toLong(), Int.MAX_VALUE.toLong()).toInt()
        }

        /**
         * @param networkBufferMB объем буфера для сетевого видео в МБ, или -1 для режима "Авто".
         */
        fun create(networkBufferMB: Int): NetworkBufferLoadControl {
            val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
            // Приоритет времени над объемом выключен в обоих режимах: целевой объем ограничен
            // памятью (maxBufferBytesForHeap): дозагружаем до цели, если позволяет куча.
            return if (networkBufferMB > 0) {
                NetworkBufferLoadControl(
                    allocator,
                    networkBufferMB * 1024 * 1024,
                    UNLIMITED_BUFFER_MS,
                    UNLIMITED_BUFFER_MS,
                    streamingPrioritizeTime = false
                )
            } else {
                NetworkBufferLoadControl(
                    allocator,
                    C.LENGTH_UNSET,
                    STREAMING_REFILL_MS,
                    MAX_BUFFER_MS,
                    streamingPrioritizeTime = false
                )
            }
        }
    }
}
