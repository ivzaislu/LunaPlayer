package com.lunaplayer.logic

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class FileChapterReaderTest {
    private fun box(type: String, data: ByteArray): ByteArray =
        ByteBuffer.allocate(8).putInt(data.size + 8).put(type.toByteArray(Charsets.US_ASCII)).array() + data
    private fun mp4Entry(startMs: Long, name: String): ByteArray {
        val title = name.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(9).putLong(startMs * 10_000).put(title.size.toByte()).array() + title
    }
    private fun ebml(id: Long, data: ByteArray): ByteArray {
        val length = (64 - java.lang.Long.numberOfLeadingZeros(id) + 7) / 8
        val idBytes = ByteArray(length) { i -> (id shr ((length - i - 1) * 8)).toByte() }
        val size = if (data.size < 127) byteArrayOf((0x80 or data.size).toByte())
            else byteArrayOf((0x40 or (data.size shr 8)).toByte(), data.size.toByte())
        return idBytes + size + data
    }
    private fun chapter(start: Long, end: Long, name: String) = ebml(0xB6,
        ebml(0x91, ByteBuffer.allocate(8).putLong(start * 1_000_000L).array()) +
        ebml(0x92, ByteBuffer.allocate(8).putLong(end * 1_000_000L).array()) +
        ebml(0x80, ebml(0x85, name.toByteArray(Charsets.UTF_8))))

    @Test
    fun `Nero MP4 chapters are read after mdat`() {
        val chpl = box("chpl", byteArrayOf(1,0,0,0,0,0,0,0,3) +
            mp4Entry(0, "Opening") + mp4Entry(10000, "Story") + mp4Entry(90000, "Credits"))
        val file = box("ftyp", "isom".toByteArray()) + box("mdat", ByteArray(100)) +
            box("moov", box("udta", chpl))
        val chapters = FileChapterReader.readBytes(file)
        assertEquals(listOf(0L, 10000L, 90000L), chapters.map { it.startMs })
        val segments = FileChapterReader.merge(chapters, emptyList(), 100000L)
        assertEquals(listOf(JustPlusSegments.Kind.INTRO, JustPlusSegments.Kind.CREDITS), segments.map { it.kind })
        assertEquals(10000L, segments.first().endMs)
    }

    @Test
    fun `Matroska chapters retain explicit end and protect post credits`() {
        val file = ebml(0x1A45DFA3, byteArrayOf()) + ebml(0x18538067,
            ebml(0x1043A770, ebml(0x45B9,
                chapter(0, 10000, "OP2") + chapter(10000, 85000, "Story") +
                chapter(85000, 95000, "Титры") + chapter(95000, 100000, "Post-credits scene"))))
        val chapters = FileChapterReader.readBytes(file)
        assertEquals(4, chapters.size)
        val segments = FileChapterReader.merge(chapters, emptyList(), 100000)
        assertEquals(2, segments.size)
        assertEquals(95000L, segments.last().endMs)
        assertNull(JustPlusSegments.active(segments, 96000, 100000))
    }

    @Test
    fun `named chapters override same kind while remaining marks snap to boundaries`() {
        val chapters = listOf(
            FileChapterReader.Chapter(0, 10000, "Opening - Song"),
            FileChapterReader.Chapter(10000, null, "Introduction to the case"),
            FileChapterReader.Chapter(50000, null, "Act two"),
            FileChapterReader.Chapter(90000, null, "Final scene")
        )
        val external = listOf(
            JustPlusSegments.Segment(2000, 13000, JustPlusSegments.Kind.INTRO),
            JustPlusSegments.Segment(49000, 55000, JustPlusSegments.Kind.AD),
            JustPlusSegments.Segment(88000, 98000, JustPlusSegments.Kind.CREDITS))
        val merged = FileChapterReader.merge(chapters, external, 100000)
        assertEquals(listOf(JustPlusSegments.Segment(0, 10000, JustPlusSegments.Kind.INTRO),
            JustPlusSegments.Segment(50000, 55000, JustPlusSegments.Kind.AD),
            JustPlusSegments.Segment(90000, 100000, JustPlusSegments.Kind.CREDITS)), merged)
    }

    @Test
    fun `malformed data is ignored`() {
        assertTrue(FileChapterReader.readBytes(byteArrayOf(0,0,0,1,109,111,111,118)).isEmpty())
        assertTrue(FileChapterReader.readBytes(byteArrayOf(0x1A,0x45,0xDF.toByte(),0xA3.toByte(),0,0,0,0)).isEmpty())
    }
}
