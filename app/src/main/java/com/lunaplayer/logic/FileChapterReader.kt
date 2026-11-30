package com.lunaplayer.logic

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale
import kotlin.math.abs

/** Ограниченное чтение глав локального контейнера без загрузки видеоданных. */
internal object FileChapterReader {
    data class Chapter(val startMs: Long, val endMs: Long?, val title: String)
    private const val MAX_ELEMENTS = 8192
    private const val MAX_CHAPTERS = 512
    private const val MAX_TITLE = 4096

    fun read(context: Context, uri: Uri, checkActive: () -> Unit = {}): List<Chapter> = try {
        checkActive()
        when (uri.scheme) {
            "file" -> RandomAccessFile(requireNotNull(uri.path), "r").use {
                readChannel(it.channel, 0, it.length(), checkActive)
            }
            "content" -> context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { asset ->
                asset.createInputStream().use { stream ->
                    val length = asset.declaredLength.takeIf { it >= 0 }
                        ?: (stream.channel.size() - asset.startOffset)
                    readChannel(stream.channel, asset.startOffset, length, checkActive)
                }
            }.orEmpty()
            else -> emptyList()
        }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { emptyList() }

    private fun readChannel(channel: FileChannel, offset: Long, length: Long, checkActive: () -> Unit): List<Chapter> =
        read(length) { position, count ->
            checkActive()
            val buffer = ByteBuffer.allocate(count)
            while (buffer.hasRemaining()) {
                checkActive()
                if (channel.read(buffer, offset + position + buffer.position()) <= 0)
                    throw java.io.EOFException()
            }
            buffer.array()
        }

    internal fun readBytes(bytes: ByteArray): List<Chapter> =
        read(bytes.size.toLong()) { pos, count -> bytes.copyOfRange(pos.toInt(), pos.toInt() + count) }

    private fun read(length: Long, source: (Long, Int) -> ByteArray): List<Chapter> = try {
        if (length < 8) emptyList() else {
            val reader = Reader(length, source)
            val signature = reader.uint(0, 4)
            val result = if (signature == 0x1A45DFA3L) reader.mkv() else reader.mp4()
            result.filter { it.startMs >= 0 }.distinctBy { it.startMs }.sortedBy { it.startMs }.take(MAX_CHAPTERS)
        }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { emptyList() }

    private class Reader(val length: Long, val source: (Long, Int) -> ByteArray) {
        var elements = 0
        fun bytes(pos: Long, count: Int): ByteArray {
            require(count >= 0 && pos >= 0 && pos <= length - count)
            return source(pos, count)
        }
        fun uint(pos: Long, count: Int): Long {
            require(count in 1..8)
            var value = 0L
            for (byte in bytes(pos, count)) value = (value shl 8) or (byte.toLong() and 255)
            require(value >= 0)
            return value
        }
        data class Ebml(val id: Long, val body: Long, val end: Long, val unknown: Boolean)
        private fun vint(pos: Long, id: Boolean): Pair<Long, Int> {
            val first = uint(pos, 1).toInt()
            require(first != 0)
            val size = Integer.numberOfLeadingZeros(first) - 23
            require(size in 1..(if (id) 4 else 8))
            val mask = 1 shl (8 - size)
            var value = (if (id) first else first and (mask - 1)).toLong()
            for (i in 1 until size) value = (value shl 8) or uint(pos + i, 1)
            return value to size
        }
        private fun ebml(pos: Long, limit: Long): Ebml {
            require(++elements <= MAX_ELEMENTS)
            val (id, idLen) = vint(pos, true)
            val (size, sizeLen) = vint(pos + idLen, false)
            val body = pos + idLen + sizeLen
            val unknown = size == (1L shl (7 * sizeLen)) - 1
            require(body <= limit && (unknown || size <= limit - body))
            return Ebml(id, body, if (unknown) limit else body + size, unknown)
        }
        private fun children(start: Long, end: Long): Sequence<Ebml> = sequence {
            var pos = start
            while (pos < end) {
                val e = ebml(pos, end)
                yield(e)
                if (e.unknown || e.end <= pos) break
                pos = e.end
            }
        }
        fun mkv(): List<Chapter> {
            val segment = children(0, length).firstOrNull { it.id == 0x18538067L } ?: return emptyList()
            var chapterOffset: Long? = null
            for (child in children(segment.body, segment.end)) {
                if (child.id == 0x1043A770L) return mkvChapters(child)
                if (child.id == 0x114D9B74L) {
                    for (seek in children(child.body, child.end).filter { it.id == 0x4DBBL }) {
                        var id: Long? = null
                        var offset: Long? = null
                        for (entry in children(seek.body, seek.end)) {
                            val size = entry.end - entry.body
                            if (size !in 1..8) continue
                            if (entry.id == 0x53ABL) id = uint(entry.body, size.toInt())
                            if (entry.id == 0x53ACL) offset = uint(entry.body, size.toInt())
                        }
                        if (id == 0x1043A770L) chapterOffset = offset
                    }
                    chapterOffset?.takeIf { it < segment.end - segment.body }?.let {
                        val target = ebml(segment.body + it, segment.end)
                        if (target.id == 0x1043A770L) return mkvChapters(target)
                    }
                }
                // Не сканируем неизвестный размер Cluster: границы не определены.
                if (child.unknown) break
            }
            return emptyList()
        }
        private fun mkvChapters(root: Ebml): List<Chapter> {
            val editions = children(root.body, root.end).filter { it.id == 0x45B9L }
            for (edition in editions) {
                val fields = children(edition.body, edition.end).toList()
                // Ordered editions могут ссылаться на другие файлы.
                if (fields.any { it.id == 0x45DDL && it.end > it.body && uint(it.body, (it.end - it.body).toInt()) != 0L }) continue
                val result = mutableListOf<Chapter>()
                for (atom in fields.filter { it.id == 0xB6L }) {
                    if (result.size >= MAX_CHAPTERS) break
                    val entries = children(atom.body, atom.end).toList()
                    fun number(id: Long): Long? = entries.firstOrNull { it.id == id }?.let {
                        val size = it.end - it.body
                        if (size in 1..8) uint(it.body, size.toInt()) else null
                    }
                    if (number(0x4598L) == 1L || number(0x98L) == 0L ||
                        entries.any { it.id == 0x6E67L || it.id == 0x6EBCL }) continue
                    val start = number(0x91L)?.div(1_000_000L) ?: continue
                    val end = number(0x92L)?.div(1_000_000L)
                    val title = entries.asSequence().filter { it.id == 0x80L }
                        .flatMap { children(it.body, it.end) }
                        .firstOrNull { it.id == 0x85L && it.end - it.body in 1..MAX_TITLE.toLong() }
                        ?.let { String(bytes(it.body, (it.end - it.body).toInt()), Charsets.UTF_8) }.orEmpty()
                    result.add(Chapter(start, end, title))
                }
                if (result.isNotEmpty()) return result
            }
            return emptyList()
        }

        data class Box(val type: String, val body: Long, val end: Long)
        private fun boxes(start: Long, end: Long): Sequence<Box> = sequence {
            var pos = start
            while (pos <= end - 8) {
                require(++elements <= MAX_ELEMENTS)
                val size = uint(pos, 4)
                val type = String(bytes(pos + 4, 4), Charsets.US_ASCII)
                val header = if (size == 1L) 16 else 8
                val total = when (size) { 0L -> end - pos; 1L -> uint(pos + 8, 8); else -> size }
                require(total >= header && total <= end - pos)
                yield(Box(type, pos + header, pos + total))
                pos += total
            }
        }
        fun mp4(): List<Chapter> {
            val moov = boxes(0, length).firstOrNull { it.type == "moov" } ?: return emptyList()
            val udta = boxes(moov.body, moov.end).firstOrNull { it.type == "udta" } ?: return emptyList()
            val chpl = boxes(udta.body, udta.end).firstOrNull { it.type == "chpl" } ?: return emptyList()
            val version = uint(chpl.body, 1)
            require(version in 0..1)
            var pos = chpl.body + if (version == 1L) 8 else 4
            require(pos < chpl.end)
            val count = uint(pos++, 1).toInt()
            return List(count) {
                require(pos <= chpl.end - 9)
                val start = uint(pos, 8) / 10_000L // 100 ns
                pos += 8
                val size = uint(pos++, 1).toInt()
                require(size <= chpl.end - pos)
                val name = String(bytes(pos, size), Charsets.UTF_8)
                pos += size
                Chapter(start, null, name)
            }
        }
    }

    private fun kind(title: String): JustPlusSegments.Kind? {
        val name = title.trim().lowercase(Locale.ROOT)
            .substringBefore(" - ").substringBefore(" – ").substringBefore(" — ")
            .substringBefore(':').substringBefore('(').trim()
            .replace(Regex("\\s+\\d+$"), "")
        return when {
            name in setOf("intro", "opening", "opening credits", "opening titles", "opening theme", "заставка", "вступление", "вступ", "опенинг") ||
                Regex("^(nc)?op\\s*\\d*$").matches(name) -> JustPlusSegments.Kind.INTRO
            name in setOf("recap", "previously", "previously on", "ранее", "ранее в сериале", "в предыдущих сериях", "попередні події") -> JustPlusSegments.Kind.RECAP
            name in setOf("credits", "end credits", "end-credits", "ending credits", "closing credits", "ending", "outro", "титры", "финальные титры", "титри") ||
                Regex("^(nc)?ed\\s*\\d*$").matches(name) -> JustPlusSegments.Kind.CREDITS
            name in setOf("preview", "next episode", "next episode preview", "next time", "анонс") -> JustPlusSegments.Kind.PREVIEW
            else -> null
        }
    }

    fun merge(chapters: List<Chapter>, supplied: List<JustPlusSegments.Segment>, duration: Long): List<JustPlusSegments.Segment> {
        if (duration <= 0 || chapters.isEmpty()) return supplied
        val sorted = chapters.filter { it.startMs in 0 until duration }.sortedBy { it.startMs }
        val named = sorted.mapIndexedNotNull { i, chapter ->
            val type = kind(chapter.title) ?: return@mapIndexedNotNull null
            val next = sorted.getOrNull(i + 1)?.startMs ?: duration
            val end = minOf(chapter.endMs?.takeIf { it > chapter.startMs } ?: next, next, duration)
            if (end <= chapter.startMs || end - chapter.startMs > duration / 3) null
            else JustPlusSegments.Segment(chapter.startMs, end, type)
        }
        val boundaries = (sorted.map { it.startMs } + sorted.mapNotNull { it.endMs } + duration)
            .filter { it in 0..duration }.distinct()
        fun snap(value: Long): Long = boundaries.minByOrNull { abs(it - value) }
            ?.takeIf { abs(it - value) <= 3000L } ?: value
        val fallback = supplied.mapNotNull { segment ->
            val type = if (segment.kind == JustPlusSegments.Kind.SKIP) {
                if (segment.endMs >= duration * 0.75) JustPlusSegments.Kind.CREDITS else JustPlusSegments.Kind.INTRO
            } else segment.kind
            if (segment.kind != JustPlusSegments.Kind.AD &&
                named.any { it.kind == type || (it.startMs < segment.endMs && segment.startMs < it.endMs) }) return@mapNotNull null
            val start = snap(segment.startMs)
            val end = snap(segment.endMs)
            if (end <= start || end - start > duration / 3) segment else segment.copy(startMs = start, endMs = end)
        }
        return (named + fallback).sortedBy { it.startMs }
    }
}
