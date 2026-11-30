package com.lunaplayer.logic

import java.io.InputStream
import java.io.PushbackInputStream

object UnifiedMetadataReader {
    enum class TrackType { VIDEO, AUDIO, SUBTITLE, UNKNOWN }

    data class TrackInfo(
        val trackId: Int,
        val name: String?,
        val language: String?,
        val type: TrackType = TrackType.UNKNOWN
    )

    internal fun isMp4Header(header: ByteArray, bytesRead: Int): Boolean =
        bytesRead >= 8 && header.size >= 8 &&
            header[4] == 0x66.toByte() && header[5] == 0x74.toByte() &&
            header[6] == 0x79.toByte() && header[7] == 0x70.toByte()

    fun parse(inputStream: InputStream): List<TrackInfo> {
        // Читаем заголовок (8 байт достаточно для сигнатуры MP4 ftyp)
        val header = ByteArray(8)

        var bytesRead = 0
        while (bytesRead < header.size) {
            val count = inputStream.read(header, bytesRead, header.size - bytesRead)
            if (count <= 0) break
            bytesRead += count
        }
        if (!isMp4Header(header, bytesRead)) return emptyList()

        // Создаем PushbackInputStream, чтобы вернуть прочитанные байты обратно в поток
        val pushbackStream = PushbackInputStream(inputStream, 8)
        pushbackStream.unread(header, 0, bytesRead)

        return try {
            Mp4MetadataReader.parse(pushbackStream)
        } catch (_: Exception) {
            emptyList()
        }
    }
}