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
            val factor = referenceDurationMs?.takeIf { it > 0 }?.let {
                durationMs.toDouble() / it
            } ?: 1.0
            return segments.mapNotNull { segment ->
                val start = (segment.startMs * factor).roundToLong().coerceIn(0L, durationMs)
                val end = (segment.endMs * factor).roundToLong().coerceIn(0L, durationMs)
                if (end > start) segment.copy(startMs = start, endMs = end) else null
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
                if (segment.kind == Kind.SKIP && isEndCredits(segment, durationMs))
                    segment.copy(kind = Kind.CREDITS)
                else segment
            }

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
                "ad", "ads", "advertisement" -> Kind.AD
                else -> Kind.SKIP
            }
            Segment(start, end, kind)
        }
    }

    private fun millis(seconds: Double): Long? =
        seconds.takeIf { it.isFinite() && it >= 0.0 && it < Long.MAX_VALUE / 1000.0 }
            ?.let { (it * 1000).roundToLong() }
}
