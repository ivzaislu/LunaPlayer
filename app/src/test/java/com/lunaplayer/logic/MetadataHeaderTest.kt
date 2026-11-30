package com.lunaplayer.logic

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
class MetadataHeaderTest {
    @Test
    fun `HLS TS manifests and partial headers are not MP4`() {
        assertFalse(UnifiedMetadataReader.isMp4Header(byteArrayOf(0x47, 0x40, 0, 0, 0, 0, 0, 0), 8))
        assertFalse(UnifiedMetadataReader.isMp4Header("#EXTM3U\n".toByteArray(), 8))
        assertFalse(UnifiedMetadataReader.isMp4Header(ByteArray(8), 3))
    }

    @Test
    fun `MP4 and fragmented MP4 init headers remain eligible`() {
        val header = byteArrayOf(0, 0, 0, 24, 0x66, 0x74, 0x79, 0x70)
        assertFalse(UnifiedMetadataReader.isMp4Header(header, 7))
        assertTrue(UnifiedMetadataReader.isMp4Header(header, 8))
    }

    @Test
    fun `MP4 metadata survives fragmented reads and temporarily empty pipe`() {
        fun box(type: String, data: ByteArray): ByteArray =
            ByteBuffer.allocate(8 + data.size).putInt(8 + data.size)
                .put(type.toByteArray(Charsets.US_ASCII)).put(data).array()
        val trackHeader = ByteArray(16).apply { this[15] = 7 }
        val mp4 = box("ftyp", ByteArray(8)) + box("moov", box("trak", box("tkhd", trackHeader)))
        val stream = object : FilterInputStream(ByteArrayInputStream(mp4)) {
            override fun available(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, minOf(len, 2))
        }
        assertEquals(7, UnifiedMetadataReader.parse(stream).single().trackId)
    }

    @Test
    fun `short transport stream is rejected without consuming payload`() {
        val input = ByteArrayInputStream(ByteArray(188) { if (it == 0) 0x47.toByte() else 0 })
        assertTrue(UnifiedMetadataReader.parse(input).isEmpty())
        assertEquals(180, input.available())
    }
}
