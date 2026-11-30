package com.lunaplayer.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.util.AttributeSet
import android.widget.SeekBar
import com.lunaplayer.R
import com.lunaplayer.logic.JustPlusSegments

/** Штатная перемотка и ползунок SeekBar, цветные сегменты внутри drawable дорожки. */
class SegmentSeekBar @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.seekBarStyle
) : SeekBar(context, attrs, defStyleAttr) {
    private val markerLayer = SegmentTrackOverlay()

    init {
        // Нативный SeekBar рисует ползунок после всех слоёв progressDrawable.
        // Метки используют те же bounds, что фон, буфер и просмотренная часть.
        val track = context.getDrawable(R.drawable.luna_timeline_track)!!.mutate() as LayerDrawable
        track.paddingMode = LayerDrawable.PADDING_MODE_STACK
        track.addLayer(markerLayer)
        progressTintList = null
        secondaryProgressTintList = null
        progressBackgroundTintList = null
        progressDrawable = track
    }

    internal fun setSegmentMarkers(value: List<JustPlusSegments.Segment>, duration: Long) {
        markerLayer.setSegments(value, duration)
    }
}

/** Цвета относятся только к отображению, не меняют определение или пропуск сегментов. */
internal object SegmentMarkerStyle {
    fun color(kind: JustPlusSegments.Kind): Int = when (kind) {
        JustPlusSegments.Kind.INTRO -> 0xFF63C8ED.toInt()
        JustPlusSegments.Kind.CREDITS -> 0xFFE6C46D.toInt()
        JustPlusSegments.Kind.RECAP -> 0xFFB698D9.toInt()
        JustPlusSegments.Kind.PREVIEW -> 0xFF69C7AF.toInt()
        JustPlusSegments.Kind.AD -> 0xFFE47D88.toInt()
        JustPlusSegments.Kind.SKIP -> 0xFFBFC4CA.toInt()
    }

    data class Span(val start: Float, val end: Float, val color: Int)

    fun span(segment: JustPlusSegments.Segment, durationMs: Long): Span? {
        if (durationMs <= 0L) return null
        val start = segment.startMs.coerceIn(0L, durationMs)
        val end = segment.endMs.coerceIn(0L, durationMs)
        if (end <= start) return null
        return Span(
            (start.toDouble() / durationMs).toFloat(),
            (end.toDouble() / durationMs).toFloat(),
            color(JustPlusSegments.displayKind(segment, durationMs))
        )
    }
}

/** Последний слой дорожки: рисуется поверх прогресса и буфера, но под ползунком. */
internal class SegmentTrackOverlay : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val trackRect = RectF()
    private var segments = emptyList<JustPlusSegments.Segment>()
    private var durationMs = 0L
    private var spans = emptyList<SegmentMarkerStyle.Span>()
    private var opacity = 255

    fun setSegments(value: List<JustPlusSegments.Segment>, duration: Long) {
        if (segments == value && durationMs == duration) return
        segments = value.toList()
        durationMs = duration
        spans = segments.mapNotNull { SegmentMarkerStyle.span(it, duration) }
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        if (spans.isEmpty() || bounds.isEmpty) return
        trackRect.set(bounds)
        val radius = trackRect.height() / 2f
        clip.reset()
        clip.addRoundRect(trackRect, radius, radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clip)
        // SeekBar сам зеркалирует весь drawable при RTL, поэтому дополнительное
        // зеркалирование здесь не нужно. Цветные участки остаются видны после просмотра.
        for (span in spans) {
            paint.color = span.color
            paint.alpha = opacity
            canvas.drawRect(
                trackRect.left + trackRect.width() * span.start,
                trackRect.top,
                trackRect.left + trackRect.width() * span.end,
                trackRect.bottom,
                paint
            )
        }
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
