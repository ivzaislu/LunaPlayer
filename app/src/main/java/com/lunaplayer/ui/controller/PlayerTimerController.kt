package com.lunaplayer.ui.controller

import android.os.SystemClock
import android.text.TextUtils
import android.text.format.DateFormat
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Контроллер таймеров плеера на Coroutines.
 */
class PlayerTimerController(
    private val scope: CoroutineScope,
    private val onHideControls: () -> Unit,
    private val clockViews: List<TextView>
) {
    private var controlsTimerJob: Job? = null
    var controlsTimeoutMs: Long = 5000L
        set(value) {
            if (field == value) return
            field = value
            val wasRunning = controlsTimerJob?.isActive == true
            stopControlsTimer()
            if (wasRunning && value > 0) resetControlsTimer()
        }
    private val controlsDeadline = ControlsAutoHideDeadline()
    private var clockJob: Job? = null

    private var lastTimeStr: String = ""

    // Текст буфера, который добавляется к часам (например "95%")
    var bufferText: String = ""
        set(value) {
            if (field == value) return
            field = value
            updateClockViews()
        }

    fun startClock() {
        clockJob?.cancel()
        clockJob = scope.launch {
            while (isActive) {
                // Формат 12/24 ч берем из системных настроек, как это делал TextClock
                val context = clockViews.firstOrNull()?.context
                lastTimeStr = if (context != null) {
                    DateFormat.getTimeFormat(context).format(Date())
                } else {
                    val calendar = Calendar.getInstance()
                    String.format(
                        Locale.getDefault(), "%02d:%02d",
                        calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE)
                    )
                }
                updateClockViews()
                delay(10000) // Обновляем каждые 10 секунд
            }
        }
    }

    private fun updateClockViews() {
        if (lastTimeStr.isEmpty()) return
        val content = if (bufferText.isNotEmpty()) "$bufferText • $lastTimeStr" else lastTimeStr
        clockViews.forEach { if (!TextUtils.equals(it.text, content)) it.text = content }
    }

    // Main-thread calls only. Extend the deadline instead of canceling/allocating a
    // coroutine for every repeated DPAD event. The existing job wakes at most once
    // at its old deadline, then sleeps for the remaining time.
    fun resetControlsTimer() {
        if (controlsTimeoutMs <= 0L) {
            stopControlsTimer()
            return
        }
        controlsDeadline.reset(SystemClock.uptimeMillis(), controlsTimeoutMs)
        if (controlsTimerJob?.isActive == true) return
        controlsTimerJob = scope.launch {
            while (isActive) {
                val remaining = controlsDeadline.remaining(SystemClock.uptimeMillis()) ?: return@launch
                if (remaining == 0L) {
                    controlsDeadline.clear()
                    controlsTimerJob = null
                    onHideControls()
                    return@launch
                }
                delay(remaining)
            }
        }
    }

    fun stopControlsTimer() {
        controlsDeadline.clear()
        controlsTimerJob?.cancel()
        controlsTimerJob = null
    }

    fun cleanup() {
        stopControlsTimer()
        clockJob?.cancel()
        clockJob = null
    }
}

internal class ControlsAutoHideDeadline {
    private var deadline: Long? = null

    fun reset(now: Long, timeoutMs: Long = 5000L) {
        deadline = if (timeoutMs > 0L) now + timeoutMs else null
    }

    fun remaining(now: Long): Long? = deadline?.let { (it - now).coerceAtLeast(0L) }

    fun clear() {
        deadline = null
    }
}
