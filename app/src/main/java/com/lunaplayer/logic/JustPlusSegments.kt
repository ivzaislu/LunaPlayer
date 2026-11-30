package com.lunaplayer.logic

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToLong

internal object JustPlusSegments {
    enum class Kind { SKIP, INTRO, RECAP, CREDITS, PREVIEW, AD }
    data class Segment(val startMs: Long, val endMs: Long, val kind: Kind)
    data class Timeline(val referenceDurationMs: Long?, val segments: List<Segment>) {
        fun scaled(durationMs: Long): List<Segment> {
            if (durationMs <= 0) return emptyList()
            val reference = referenceDurationMs ?: durationMs
            val extra = (durationMs - reference).coerceAtLeast(0L)
            return segments.mapNotNull { segment ->
                // Дополнительные вставки не растягивают заставки. Сохраняем их длину,
                // начало файла не сдвигаем, конечные титры привязываем к концу.
                val tail = segment.kind in setOf(Kind.SKIP, Kind.CREDITS) &&
                    segment.endMs >= reference - 1500L &&
                    segment.startMs >= reference * 0.75
                val shift = when {
                    extra <= 2000L -> 0L
                    tail -> extra
                    segment.startMs < 30_000L -> 0L
                    else -> extra
                }
                val start = (segment.startMs.toDouble() + shift).coerceIn(0.0, durationMs.toDouble()).roundToLong()
                val end = (segment.endMs.toDouble() + shift).coerceIn(0.0, durationMs.toDouble()).roundToLong()
                // Ошибочная разметка не должна позволять пропустить треть фильма.
                if (end > start && end - start <= durationMs / 3)
                    segment.copy(startMs = start, endMs = end)
                else null
            }.sortedBy { it.startMs }
        }

        // Для нетипизированного skip название «титры» допустимо лишь у конца фильма.
        fun active(positionMs: Long, durationMs: Long): Segment? =
            JustPlusSegments.active(scaled(durationMs), positionMs, durationMs)

        fun watchedPosition(positionMs: Long, durationMs: Long): Boolean {
            if (durationMs <= 0) return false
            if (positionMs >= durationMs * 0.95) return true
            return scaled(durationMs).any {
                it.kind in setOf(Kind.SKIP, Kind.CREDITS) &&
                    isEndCredits(it, durationMs) && positionMs >= it.startMs
            }
        }
    }

    fun active(segments: List<Segment>, positionMs: Long, durationMs: Long): Segment? =
        segments.filter { positionMs >= it.startMs && positionMs < it.endMs }
            .maxByOrNull { it.endMs }?.let { segment ->
                val kind = displayKind(segment, durationMs)
                if (kind == segment.kind) segment else segment.copy(kind = kind)
            }

    // Одинаковая классификация для кнопки пропуска и цветной разметки.
    fun displayKind(segment: Segment, durationMs: Long): Kind =
        if (segment.kind == Kind.SKIP && isEndCredits(segment, durationMs)) Kind.CREDITS else segment.kind

    private fun isEndCredits(segment: Segment, durationMs: Long): Boolean =
        durationMs > 0 && segment.endMs >= durationMs * 0.95 &&
            segment.endMs - segment.startMs <= durationMs * 0.15

    fun parse(json: String?): Timeline {
        if (json.isNullOrBlank()) return Timeline(null, emptyList())
        return try {
            val trimmed = json.trim()
            if (trimmed.startsWith("[")) {
                Timeline(null, parseArray(JSONArray(trimmed), Kind.SKIP))
            } else {
                val root = JSONObject(trimmed)
                val reference = root.optLong("duration_ms", 0).takeIf { it > 0 }
                Timeline(reference, parseArray(root.optJSONArray("skip"), Kind.SKIP) +
                    parseArray(root.optJSONArray("ad"), Kind.AD))
            }
        } catch (_: Exception) {
            Timeline(null, emptyList())
        }
    }

    private fun parseArray(array: JSONArray?, defaultKind: Kind): List<Segment> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val entry = array.optJSONObject(index) ?: return@mapNotNull null
            val type = entry.optString("type").trim().lowercase(Locale.ROOT)
            if (type == "post-credits" || type == "post_credits" || type == "postcredits") return@mapNotNull null
            val start = millis(entry.optDouble("start")) ?: return@mapNotNull null
            val end = millis(entry.optDouble("end")) ?: return@mapNotNull null
            if (start >= end) return@mapNotNull null
            val kind = if (defaultKind == Kind.AD) Kind.AD else when (type) {
                "intro", "opening", "op" -> Kind.INTRO
                "recap", "previously" -> Kind.RECAP
                "credits", "ending", "outro", "ed" -> Kind.CREDITS
                "preview" -> Kind.PREVIEW
                "ad", "ads", "advertisement", "commercial" -> Kind.AD
                else -> Kind.SKIP
            }
            Segment(start, end, kind)
        }
    }

    private fun millis(seconds: Double): Long? =
        seconds.takeIf { it.isFinite() && it >= 0.0 && it < Long.MAX_VALUE / 1000.0 }
            ?.let { (it * 1000).roundToLong() }
}
