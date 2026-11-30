package com.lunaplayer.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.widget.SeekBar
import com.lunaplayer.logic.JustPlusSegments

/** Размечает интервалы над дорожкой, не меняя логику перемотки SeekBar. */
class SegmentSeekBar @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.seekBarStyle
) : SeekBar(context, attrs, defStyleAttr) {
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var segments = emptyList<JustPlusSegments.Segment>()
    private var durationMs = 0L

    internal fun setSegmentMarkers(value: List<JustPlusSegments.Segment>, duration: Long) {
        if (segments == value && durationMs == duration) return
        segments = value
        durationMs = duration
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (durationMs <= 0 || segments.isEmpty()) return
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        if (right <= left) return
        val density = resources.displayMetrics.density
        val y = (height / 2f - 4f * density).coerceAtLeast(0f)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        for (segment in segments) {
            val a = segment.startMs.toDouble() / durationMs
            val b = segment.endMs.toDouble() / durationMs
            val x1 = left + (right - left) * (if (rtl) 1 - b else a).toFloat()
            val x2 = left + (right - left) * (if (rtl) 1 - a else b).toFloat()
            markerPaint.color = if (segment.kind == JustPlusSegments.Kind.AD) 0xFFE28566.toInt() else 0xFFEDA745.toInt()
            canvas.drawRect(x1, y, x2, y + 2f * density, markerPaint)
        }
    }
}
