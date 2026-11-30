package com.lunaplayer.logic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Независимый поиск по открытым JSON API. Форматы запросов сверены с Syntex.
 * Только идентификаторы произведения, номер серии и длительность; без URL видео,
 * HTTP-заголовков воспроизведения, таймкодов пользователя и учётных данных.
 */
internal class OnlineSegmentFinder(
    private val request: (HttpUrl) -> String? = ::fetch,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) {
    data class Key(val imdb: String?, val tmdb: Long?, val season: Int?, val episode: Int?, val durationMs: Long) {
        companion object {
            fun create(imdb: String?, tmdb: String?, season: Int?, episode: Int?, durationMs: Long): Key? {
                val validImdb = imdb?.takeIf { it.matches(Regex("tt[0-9]{5,15}")) }
                val validTmdb = tmdb?.toLongOrNull()?.takeIf { it > 0 }
                if (validImdb == null && validTmdb == null || durationMs <= 0) return null
                // Неполные данные эпизода не должны превратить серию в запрос фильма.
                if (season != null || episode != null) {
                    if (season == null || episode == null || season < 1 || episode < 1) return null
                }
                return Key(validImdb, validTmdb, season, episode, durationMs)
            }
        }
    }

    enum class Source(val priority: Int) { SKIPDB(3), THEINTRODB(2), INTRODB(1) }
    data class Candidate(val source: Source, val segment: JustPlusSegments.Segment)
    data class Match(val segment: JustPlusSegments.Segment, val votes: Int)
    private data class Cached(val result: List<Match>, val expiresAt: Long)
    private val cache = object : LinkedHashMap<Key, Cached>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Cached>?): Boolean = size > 64
    }

    suspend fun find(key: Key): List<Match> {
        synchronized(cache) {
            cache[key]?.takeIf { now() < it.expiresAt }?.let { return it.result }
        }
        val sources = buildList {
            if (key.imdb != null) {
                add(Source.SKIPDB)
                add(Source.INTRODB)
            }
            if (key.tmdb != null || key.imdb != null) add(Source.THEINTRODB)
        }
        val results = coroutineScope {
            sources.map { source ->
                async(Dispatchers.IO) {
                    try {
                        request(url(source, key))?.let { parse(source, it, key.durationMs) }
                    } catch (_: Exception) { null }
                }
            }.awaitAll()
        }
        val matches = vote(results.filterNotNull().flatten())
        // При ошибках сервиса — короткий TTL, не маскирующий длительный сбой.
        val ttl = when {
            results.any { it == null } -> 60_000L
            matches.isEmpty() -> 600_000L
            else -> 3_600_000L
        }
        synchronized(cache) { cache[key] = Cached(matches, now() + ttl) }
        return matches
    }

    companion object {
        private val client = OkHttpClient.Builder()
            .callTimeout(5, TimeUnit.SECONDS)
            .connectTimeout(3, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        private fun fetch(url: HttpUrl): String? {
            val req = Request.Builder().url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "LunaPlayer").build()
            return client.newCall(req).execute().use { response ->
                if (response.code == 404) return@use "{}"
                if (!response.isSuccessful) return@use null
                val stream = response.body.source()
                if (stream.request(262145L)) return@use null
                stream.readUtf8()
            }
        }

        internal fun url(source: Source, key: Key): HttpUrl {
            val builder = when (source) {
                Source.SKIPDB -> "https://api.skipdb.tv/api/segments".toHttpUrl().newBuilder()
                    .addQueryParameter("imdb_id", key.imdb)
                    .addQueryParameter("duration", (key.durationMs / 1000).toString())
                Source.INTRODB -> "https://api.introdb.app/segments".toHttpUrl().newBuilder()
                    .addQueryParameter("imdb_id", key.imdb)
                Source.THEINTRODB -> "https://api.theintrodb.org/v4/media".toHttpUrl().newBuilder()
                    .apply {
                        if (key.tmdb != null) addQueryParameter("tmdb_id", key.tmdb.toString())
                        else addQueryParameter("imdb_id", key.imdb)
                    }
            }
            if (key.season != null && key.episode != null) {
                builder.addQueryParameter("season", key.season.toString())
                builder.addQueryParameter("episode", key.episode.toString())
            } else if (source == Source.INTRODB) builder.addQueryParameter("is_movie", "true")
            return builder.build()
        }

        internal fun parse(source: Source, json: String, duration: Long): List<Candidate> {
            val root = JSONObject(json)
            val container = if (source == Source.SKIPDB) root.optJSONObject("segments") ?: return emptyList() else root
            val types = mapOf("intro" to JustPlusSegments.Kind.INTRO, "recap" to JustPlusSegments.Kind.RECAP,
                (if (source == Source.THEINTRODB) "credits" else "outro") to JustPlusSegments.Kind.CREDITS,
                "preview" to JustPlusSegments.Kind.PREVIEW)
            val result = mutableListOf<Candidate>()
            for ((field, kind) in types) {
                val entries = if (source == Source.THEINTRODB) {
                    container.optJSONArray(field)?.let { array ->
                        (0 until minOf(array.length(), 32)).mapNotNull { array.optJSONObject(it) }
                    }.orEmpty()
                } else listOfNotNull(container.optJSONObject(field))
                for (entry in entries) {
                    val seconds = source == Source.INTRODB
                    val start = entry.optDouble(if (seconds) "start_sec" else "start_ms")
                    val end = entry.optDouble(if (seconds) "end_sec" else "end_ms")
                    val a = millis(start, seconds) ?: continue
                    // Открытый конец неизвестен: не угадываем начало сцены после титров.
                    val b = millis(end, seconds) ?: continue
                    if (a >= duration || b <= a || b > duration + 1500L) continue
                    val stop = minOf(b, duration)
                    if (stop - a > duration / 3 || stop - a < 1000L) continue
                    result.add(Candidate(source, JustPlusSegments.Segment(a, stop, kind)))
                }
            }
            return result
        }

        private fun millis(value: Double, seconds: Boolean): Long? {
            val ms = if (seconds) value * 1000 else value
            return ms.takeIf { it.isFinite() && it >= 0 && it <= 86_400_000 }?.roundToLong()
        }

        // Сопоставляем обе границы. Не усредняем тайминги разных версий фильма.
        internal fun vote(input: List<Candidate>): List<Match> =
            input.groupBy { it.segment.kind }.values.mapNotNull { candidates ->
                val ranked = candidates.map { candidate ->
                    val agreeing = candidates.filter { other ->
                        abs(candidate.segment.startMs - other.segment.startMs) <= 15_000L &&
                            abs(candidate.segment.endMs - other.segment.endMs) <= 15_000L &&
                            maxOf(candidate.segment.startMs, other.segment.startMs) <
                            minOf(candidate.segment.endMs, other.segment.endMs)
                    }
                    candidate to agreeing.map { it.source }.distinct().size
                }.sortedWith(compareByDescending<Pair<Candidate, Int>> { it.second }
                    .thenByDescending { it.first.source.priority })
                val best = ranked.firstOrNull() ?: return@mapNotNull null
                // Два несовместимых ответа без подтверждения — не предлагаем ни один.
                if (best.second == 1 && candidates.map { it.source }.distinct().size > 1)
                    return@mapNotNull null
                Match(best.first.segment, best.second)
            }.sortedBy { it.segment.startMs }

        internal fun merge(local: List<JustPlusSegments.Segment>, online: List<Match>, duration: Long):
            List<JustPlusSegments.Segment> {
            fun kind(s: JustPlusSegments.Segment) =
                if (s.kind == JustPlusSegments.Kind.SKIP)
                    if (s.endMs >= duration * 0.75) JustPlusSegments.Kind.CREDITS else JustPlusSegments.Kind.INTRO
                else s.kind
            val fallback = online.map { it.segment }.filter { candidate ->
                local.none { kind(it) == candidate.kind ||
                    it.startMs < candidate.endMs && candidate.startMs < it.endMs }
            }
            return (local + fallback).sortedBy { it.startMs }
        }
    }
}
