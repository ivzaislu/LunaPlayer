package com.lunaplayer.utils

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.lunaplayer.model.HistorySource
import com.lunaplayer.model.JustPlusItem
import com.lunaplayer.model.JustPlusPlaylist
import com.lunaplayer.model.JustPlusQuality
import com.lunaplayer.model.JustPlusVoice
import com.lunaplayer.model.JustPlusTrackPreferences
import com.lunaplayer.model.JustPlusTrackRequest
import com.lunaplayer.logic.JustPlusTrackLogic
import com.lunaplayer.model.MediaItem
import com.lunaplayer.model.SubtitleItem

object IntentUtils {

    // Внутренний переход из плеера в настройки; не относится к внешнему API Just+.
    const val EXTRA_SETTINGS_DISPLAY_MODE = "com.justplus.player.luna.settings_display_mode"
    const val EXTRA_SETTINGS_OPENED_AT = "com.justplus.player.luna.settings_opened_at"

    // Внутренние ключи стартового экрана (FileBrowserActivity -> PlayerActivity), внешним приложениям не нужны
    const val EXTRA_HISTORY_KIND = "com.justplus.player.luna.history_kind"
    const val EXTRA_HISTORY_SOURCE = "com.justplus.player.luna.history_source"
    const val EXTRA_HISTORY_NAME = "com.justplus.player.luna.history_name"
    // Ссылка может быть плейлистом без расширения .m3u (например, get.php?...): проверить содержимое
    const val EXTRA_FORCE_M3U = "com.justplus.player.luna.force_m3u"

    /** Источник для истории "Продолжить просмотр" или null, если видео открыто не со стартового экрана. */
    fun parseHistorySource(intent: Intent): HistorySource? {
        val kind = intent.getStringExtra(EXTRA_HISTORY_KIND) ?: return null
        val source = intent.getStringExtra(EXTRA_HISTORY_SOURCE) ?: return null
        return HistorySource(kind, source, intent.getStringExtra(EXTRA_HISTORY_NAME).orEmpty())
    }

    fun isForceM3u(intent: Intent): Boolean = intent.getBooleanExtra(EXTRA_FORCE_M3U, false)

    /**
     * Парсит Intent и возвращает список медиа-элементов и стартовую позицию.
     * Требует Context для разрешения имен файлов из content:// URI.
     */
    fun parseIntent(context: Context, intent: Intent): Pair<List<MediaItem>, Int> {
        parseJustPlusPlaylist(intent)?.let { return it.items to it.startIndex }
        return parseLegacyIntent(context, intent)
    }

    /** Use only after the caller has ruled out the nested Just+ contract. */
    internal fun parseLegacyIntent(context: Context, intent: Intent): Pair<List<MediaItem>, Int> {
        val dataUri = intent.data
        val extras = intent.extras ?: Bundle.EMPTY

        // 1. Проверяем, есть ли специфичный список воспроизведения (внутренний формат)
        val videoListUris = getParcelableArrayCompat(extras, "video_list")

        if (!videoListUris.isNullOrEmpty()) {
            // --- PLAYLIST MODE (Внутренний запуск) ---
            return parseInternalPlaylist(extras, videoListUris, dataUri)
        }

        // 2. Проверяем одиночный файл (Запуск из файлового менеджера или ACTION_VIEW)
        if (dataUri != null) {
            return parseSingleFile(context, intent)
        }

        // 3. Пусто
        return Pair(emptyList(), 0)
    }

    /**
     * Вложенный Playlist API Just+. Формат не смешивается со старым video_list.
     * Позиции принадлежат вызывающему приложению, индекс не зависит от intent.data.
     */
    @Suppress("DEPRECATION")
    fun parseJustPlusPlaylist(intent: Intent): JustPlusPlaylist? {
        val extras = intent.extras ?: return null
        if (!extras.containsKey("playlist")) return null
        val root = extras.get("playlist") as? Bundle
            ?: throw IllegalArgumentException("playlist must be a Bundle")
        val rawItems = bundleEntries(root, "items")
        require(rawItems.isNotEmpty()) { "playlist.items must not be empty" }
        val index = root.getInt("start_index", 0)
        require(index in rawItems.indices) { "playlist.start_index out of range" }
        val warnings = mutableListOf<String>()
        val rootTracks = parseTrackPreferences(root, "playlist", warnings)
        val rootHeaders = justPlusHeaders(root)
        // Root metadata is shared by all episodes; validate each fallback only once.
        val rootTitle by lazy(LazyThreadSafetyMode.NONE) { root.nonBlank("title") }
        val rootLogo by lazy(LazyThreadSafetyMode.NONE) { remoteArtworkUri(root.nonBlank("logo")) }
        val rootBackground by lazy(LazyThreadSafetyMode.NONE) { remoteArtworkUri(root.nonBlank("background")) }
        val items = rawItems.mapIndexed { i, raw ->
            val item = raw as? Bundle ?: throw IllegalArgumentException("playlist.items[$i] must be a Bundle")
            val title = item.nonBlank("title") ?: rootTitle
            val episodeTitle = item.nonBlank("episode_title")
            val uri = item.nonBlank("uri")?.toUri()
            val qualities = parseQualities(item)
            val itemTracks = parseTrackPreferences(item, "items[$i]", warnings)
            val strictSubtitles = (rootTracks.subtitle.index ?: -1) >= 0 || (itemTracks.subtitle.index ?: -1) >= 0
            val itemSubtitles = parseJustPlusSubtitles(item, "items[$i]", warnings, strictSubtitles)
            val rawVoices = bundleEntries(item, "voices")
            require(rawVoices.isEmpty() || (uri == null && qualities.isEmpty())) {
                "playlist.items[$i] cannot combine voices with uri/qualities"
            }
            val voices = rawVoices.mapIndexedNotNull { j, rawVoice ->
                val voice = rawVoice as? Bundle ?: return@mapIndexedNotNull null
                val label = voice.nonBlank("label") ?: return@mapIndexedNotNull null
                val variants = parseQualities(voice)
                val stream = initialUri(voice.nonBlank("uri")?.toUri(), variants) ?: return@mapIndexedNotNull null
                JustPlusVoice(label, stream, variants,
                    if (voice.containsKey("subtitles")) parseJustPlusSubtitles(voice, "items[$i].voices[$j]", warnings, strictSubtitles) else itemSubtitles,
                    voice.getBoolean("selected", false))
            }
            val selectedVoice = voices.firstOrNull { it.selected } ?: voices.firstOrNull()
            val stream = selectedVoice?.uri ?: initialUri(uri, qualities)
                ?: throw IllegalArgumentException("playlist.items[$i] has no playable uri")
            val position = timeMs(item, "position")?.coerceAtLeast(0L)
            val headers = linkedMapOf<String, String>().apply {
                putAll(rootHeaders)
                for ((name, value) in justPlusHeaders(item)) {
                    keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let { remove(it) }
                    put(name, value)
                }
            }
            MediaItem(
                uri = stream,
                title = episodeTitle ?: title ?: stream.lastPathSegment,
                filename = stream.lastPathSegment,
                posterUri = remoteArtworkUri(item.nonBlank("thumbnail")),
                absoluteIndex = i,
                headers = headers,
                subtitles = selectedVoice?.subtitles ?: itemSubtitles,
                startPositionMs = position ?: 0L,
                justPlus = JustPlusItem(
                    sourceUri = uri ?: stream, seriesTitle = title, episodeTitle = episodeTitle,
                    logo = remoteArtworkUri(item.nonBlank("logo")) ?: rootLogo,
                    background = remoteArtworkUri(item.nonBlank("background")) ?: rootBackground,
                    imdbId = item.nonBlank("imdb_id"), tmdbId = item.nonBlank("tmdb_id"),
                    season = (item.get("season") as? Int), episode = (item.get("episode") as? Int),
                    positionMs = position, segments = item.nonBlank("segments"),
                    qualities = selectedVoice?.qualities ?: qualities, voices = voices, voiceLabel = selectedVoice?.label,
                    trackPreferences = itemTracks
                )
            )
        }
        val interval = timeMs(root, "report_interval") ?: 0L
        return JustPlusPlaylist(items, index, root.get("ask_resume") as? Boolean,
            root.get("result_callback") as? PendingIntent,
            if (interval > 0) interval.coerceAtLeast(30_000L) else 0L, rootTracks,
            if (warnings.size <= 20) warnings.toList() else warnings.take(19) + "… ${warnings.size - 19} more")
    }

    @Suppress("DEPRECATION")
    fun justPlusResultCallback(intent: Intent): PendingIntent? = runCatching {
        intent.getBundleExtra("playlist")?.get("result_callback") as? PendingIntent
    }.getOrNull()

    private fun remoteArtworkUri(value: String?): Uri? = value?.toUri()?.takeIf {
        val scheme = it.scheme?.lowercase(java.util.Locale.ROOT)
        (scheme == "https" || scheme == "http") && !it.host.isNullOrBlank() && it.userInfo == null
    }

    private fun Bundle.nonBlank(key: String): String? = getString(key)?.takeIf { it.isNotBlank() }

    @Suppress("DEPRECATION")
    private fun bundleEntries(bundle: Bundle, key: String): List<Any?> = when (val value = bundle.get(key)) {
        is Array<*> -> value.toList()
        is ArrayList<*> -> value
        else -> emptyList()
    }

    @Suppress("DEPRECATION")
    private fun timeMs(bundle: Bundle, key: String): Long? {
        val ms = bundle.get("${key}_ms") as? Number
        if (ms != null) return ms.toLong()
        val sec = bundle.get("${key}_sec") as? Number ?: return null
        return (sec.toDouble() * 1000).toLong()
    }

    private fun parseQualities(bundle: Bundle): List<JustPlusQuality> =
        bundleEntries(bundle, "qualities").mapNotNull { raw ->
            val quality = raw as? Bundle ?: return@mapNotNull null
            val label = quality.nonBlank("label") ?: return@mapNotNull null
            val uri = quality.nonBlank("uri")?.toUri() ?: return@mapNotNull null
            JustPlusQuality(label, uri, quality.getBoolean("selected", false))
        }

    private fun initialUri(uri: Uri?, qualities: List<JustPlusQuality>): Uri? =
        qualities.firstOrNull { it.selected }?.uri ?: uri ?: qualities.firstOrNull()?.uri

    private fun parseJustPlusSubtitles(bundle: Bundle, path: String, warnings: MutableList<String>,
                                       strict: Boolean): List<SubtitleItem> {
        var selected = false
        return bundleEntries(bundle, "subtitles").mapIndexedNotNull { i, raw ->
            val sub = raw as? Bundle
            val uri = sub?.nonBlank("uri")?.toUri()
            if (sub == null || uri == null) {
                val message = "$path.subtitles[$i] has no uri"
                require(!strict) { "$message, and subtitle_index counts on it" }
                warnings.add("$message; skipped")
                return@mapIndexedNotNull null
            }
            val enabled = !selected && sub.getBoolean("selected", false)
            if (enabled) selected = true
            SubtitleItem(uri, name = sub.nonBlank("label"),
                mimeType = sub.nonBlank("mime") ?: MediaFormatHelper.getSubtitleMimeType(uri),
                language = sub.nonBlank("language"), selected = enabled)
        }
    }

    private val trackPreferenceKeys = listOf("audio", "subtitle").flatMap { prefix ->
        listOf("languages", "language", "label", "index", "language_ordinal", "language_count").map { suffix -> "${prefix}_$suffix" }
    }
    private val emptyTrackPreferences = JustPlusTrackPreferences()

    @Suppress("DEPRECATION")
    private fun parseTrackPreferences(bundle: Bundle, path: String, warnings: MutableList<String>): JustPlusTrackPreferences {
        // Most episodes have no explicit track preferences. Keep validation for any supplied key,
        // including malformed or null values; only bypass parsing if all keys are absent.
        if (trackPreferenceKeys.none { bundle.containsKey(it) }) return emptyTrackPreferences
        fun read(prefix: String, subtitle: Boolean): JustPlusTrackRequest {
            fun warn(key: String, problem: String) { warnings.add("$path.$key: $problem") }
            fun integer(suffix: String, minimum: Int): Int? {
                val key = "${prefix}_$suffix"
                if (!bundle.containsKey(key)) return null
                val raw = bundle.get(key)
                val n = when (raw) {
                    is Number -> raw.toDouble()
                    is String -> raw.trim().toDoubleOrNull()
                    else -> null
                }
                if (n == null || !n.isFinite() || n % 1 != 0.0 || n < minimum || n > Int.MAX_VALUE) {
                    warn(key, "invalid whole number"); return null
                }
                return n.toInt()
            }
            val listKey = "${prefix}_languages"
            val singleKey = "${prefix}_language"
            val labelKey = "${prefix}_label"
            val label = (bundle.get(labelKey) as? String)?.trim()?.takeIf { it.isNotEmpty() }
            if (bundle.containsKey(labelKey) && bundle.get(labelKey) !is String) warn(labelKey, "not a string")
            val hasList = bundle.containsKey(listKey)
            if (hasList && bundle.containsKey(singleKey)) warn(singleKey, "ignored: $listKey is given")
            val raw = bundle.get(if (hasList) listKey else singleKey)
            val codes: List<Any?>? = when (raw) {
                is String -> raw.split(',').filter { it.isNotBlank() }
                is Array<*> -> raw.toList()
                else -> null
            }
            if (raw != null && codes == null) warn(if (hasList) listKey else singleKey, "invalid language list")
            val normalized = codes?.mapNotNull { code ->
                JustPlusTrackLogic.normalizeLanguage(code as? String).also {
                    if (it == null) warn(if (hasList) listKey else singleKey, "invalid language code")
                }
            }?.distinct()
            val langs = if (subtitle && hasList && raw is Array<*> && raw.isEmpty()) emptyList()
                else normalized?.takeIf { it.isNotEmpty() }
            val index = integer("index", if (subtitle) -1 else 0)
            var ordinal = integer("language_ordinal", 0)
            val count = integer("language_count", 1)
            if (ordinal != null && langs.isNullOrEmpty()) {
                warn("${prefix}_language_ordinal", "ignored: no language to count in")
                ordinal = null
            }
            return JustPlusTrackRequest(index, label, langs, ordinal, count)
        }
        return JustPlusTrackPreferences(read("audio", false), read("subtitle", true))
    }

    // Just+ принимает пары, строки Name: value и их комбинации.
    @Suppress("DEPRECATION")
    private fun justPlusHeaders(bundle: Bundle): Map<String, String> {
        val raw = when (val value = bundle.get("headers")) {
            is Array<*> -> value.toList()
            is ArrayList<*> -> value
            else -> emptyList()
        }
        val result = linkedMapOf<String, String>()
        var i = 0
        while (i < raw.size) {
            val part = raw[i++] as? String
            if (part == null) {
                if (i < raw.size) i++
                continue
            }
            val colon = part.indexOf(':')
            val name: String
            val value: String?
            if (colon >= 0) {
                name = part.substring(0, colon).trim()
                value = part.substring(colon + 1).trim()
            } else {
                name = part.trim()
                value = raw.getOrNull(i++) as? String
            }
            if (name.isEmpty() || value == null) continue
            result.keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let { result.remove(it) }
            result[name] = value
        }
        return result
    }

    private fun parseSingleFile(context: Context, intent: Intent): Pair<List<MediaItem>, Int> {
        val uri = intent.data ?: return Pair(emptyList(), 0)
        val extras = intent.extras ?: Bundle.EMPTY

        // Пытаемся найти заголовок в Extras (некоторые приложения передают его)
        var title = extras.getString("title") ?: extras.getString("android.intent.extra.TITLE")

        // Если заголовка нет, пытаемся получить имя файла из URI
        val filename = resolveFileName(context, uri)

        if (title.isNullOrEmpty()) {
            title = filename ?: uri.lastPathSegment ?: "Video"
        }

        val startPosition = getLongExtraCompat(extras, "position")
        // Single poster
        val singlePoster = extras.getString("thumbnail")
        // Single Video Subtitles
        val singleSubs = parseSubtitles(extras, "subs")

        val item = MediaItem(
            uri = uri,
            title = title,
            filename = filename,
            posterUri = singlePoster?.toUri(),
            headers = parseHeaders(extras),
            // Если субтитры не переданы, ищем рядом с файлом (movie.mkv -> movie.srt)
            subtitles = singleSubs.ifEmpty { SubtitleFinder.findSidecarSubtitles(uri) },
            startPositionMs = startPosition
        )

        return Pair(listOf(item), 0)
    }

    private fun parseInternalPlaylist(
        extras: Bundle,
        videoListUris: Array<Parcelable>,
        dataUri: Uri?
    ): Pair<List<MediaItem>, Int> {
        val names = getSmartStringArray(extras, "video_list.name")
        val filenames = getSmartStringArray(extras, "video_list.filename")
        val posters = getSmartStringArray(extras, "video_list.thumbnail")
        val playlistSubsBundles = getParcelableArrayListCompat<Bundle>(extras, "video_list.subtitles")

        val headersMap = parseHeaders(extras)

        val playlist = mutableListOf<MediaItem>()
        // Видео плейлиста обычно лежат в одной папке: читаем ее для поиска субтитров один раз
        val listDir = SubtitleFinder.cachedLister()
        // Стартовый элемент: явный start_index, либо элемент, совпадающий с intent.data (ниже)
        var startIndex = extras.getInt("start_index", 0)

        for (i in videoListUris.indices) {
            val uri = (videoListUris[i] as? Uri) ?: (videoListUris[i] as? String)?.toUri() ?: continue

            var title = names?.getOrNull(i)
            if (title.isNullOrEmpty()) title = filenames?.getOrNull(i)
            if (title.isNullOrEmpty()) title = uri.lastPathSegment

            val itemSubs = if (playlistSubsBundles != null && i < playlistSubsBundles.size) {
                parseSubtitles(playlistSubsBundles[i], "uris", "names")
            } else {
                emptyList()
            }

            // Если dataUri совпадает с текущим элементом списка, берем позицию из extras
            val pos = if (dataUri != null && uri == dataUri) getLongExtraCompat(extras, "position") else 0L
            if (dataUri != null && uri == dataUri) startIndex = i

            playlist.add(
                MediaItem(
                    uri = uri,
                    title = title,
                    filename = filenames?.getOrNull(i),
                    posterUri = posters?.getOrNull(i)?.takeIf { it.isNotEmpty() }?.toUri(),
                    headers = headersMap,
                    subtitles = itemSubs.ifEmpty { SubtitleFinder.findSidecarSubtitles(uri, listDir) },
                    startPositionMs = pos
                )
            )
        }
        startIndex = startIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0))
        return Pair(playlist, startIndex)
    }

    // Заголовки передаются массивом ["Имя", "Значение", "Имя", "Значение", ...]
    private fun parseHeaders(extras: Bundle): Map<String, String> {
        val headersArray = getSmartStringArray(extras, "headers") ?: return emptyMap()
        val result = mutableMapOf<String, String>()
        for (i in 0 until headersArray.size - 1 step 2) {
            val key = headersArray[i]
            if (key.isNotBlank()) result[key] = headersArray[i + 1]
        }
        return result
    }

    // Позиция может прийти как Int, Long или String (разные приложения передают по-разному)
    @Suppress("DEPRECATION")
    private fun getLongExtraCompat(bundle: Bundle, key: String, defaultValue: Long = 0L): Long {
        return when (val value = bundle.get(key)) {
            is Long -> value
            is Int -> value.toLong()
            is String -> value.toLongOrNull() ?: defaultValue
            else -> defaultValue
        }
    }

    /**
     * Извлекает реальное имя файла из content:// URI.
     */
    fun resolveFileName(context: Context, uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            try {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index != -1) {
                            return cursor.getString(index)
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        // Fallback для file:// или если query не сработал
        return uri.lastPathSegment
    }

    /**
     * Пытается извлечь массив строк любым доступным способом.
     * Поддерживает: String[], ArrayList<String>, CharSequence[]
     */
    private fun getSmartStringArray(bundle: Bundle, key: String): Array<String>? {
        val strArray = bundle.getStringArray(key)
        if (strArray != null) return strArray

        val strList = bundle.getStringArrayList(key)
        if (strList != null) return strList.toTypedArray()

        val charSeqArray = bundle.getCharSequenceArray(key)
        if (charSeqArray != null) {
            return charSeqArray.map { it.toString() }.toTypedArray()
        }

        val charSeqList = bundle.getCharSequenceArrayList(key)
        if (charSeqList != null) {
            return charSeqList.map { it.toString() }.toTypedArray()
        }

        return null
    }

    private fun parseSubtitles(bundle: Bundle, keyUri: String, keyName: String = "$keyUri.name"): List<SubtitleItem> {
        val uris = getParcelableArrayCompat(bundle, keyUri) ?: return emptyList()
        val names = getSmartStringArray(bundle, keyName)
        val filenames = getSmartStringArray(bundle, "$keyUri.filename")

        val list = mutableListOf<SubtitleItem>()
        for (i in uris.indices) {
            val uri = (uris[i] as? Uri) ?: (uris[i] as? String)?.toUri() ?: continue
            list.add(
                SubtitleItem(
                    uri,
                    names?.getOrNull(i),
                    filenames?.getOrNull(i),
                    MediaFormatHelper.getSubtitleMimeType(uri)
                )
            )
        }
        return list
    }

    // Универсальный метод для получения массива Parcelable (совместимость с API 33+)
    @Suppress("DEPRECATION")
    private fun getParcelableArrayCompat(bundle: Bundle, key: String): Array<Parcelable>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            bundle.getParcelableArray(key, Parcelable::class.java)
        } else {
            bundle.getParcelableArray(key)
        } ?: run {
            // Fallback: некоторые передают ArrayList вместо Array
            getParcelableArrayListCompat<Parcelable>(bundle, key)?.toTypedArray()
        } ?: run {
            // Fallback: строки
            bundle.getStringArrayList(key)?.map { it.toUri() }?.toTypedArray()
        }
    }

    // Универсальный метод для получения ArrayList (совместимость с API 33+)
    @Suppress("DEPRECATION")
    private inline fun <reified T : Parcelable> getParcelableArrayListCompat(bundle: Bundle, key: String): ArrayList<T>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            bundle.getParcelableArrayList(key, T::class.java)
        } else {
            bundle.getParcelableArrayList(key)
        }
    }
}