package com.lunaplayer.player

import top.rootu.dddplayer.player.DoviBridge as NativeBridge

enum class DvConversionMode { DISABLED, DV81, HEVC_STRIP }

// Сохраняем JNI ABI предсобранного lib-dovi-release.aar.
object DoviBridge {
    const val CONVERT_FAILED = NativeBridge.CONVERT_FAILED
    const val DESTINATION_TOO_SMALL = NativeBridge.DESTINATION_TOO_SMALL
    fun isAvailable(): Boolean = NativeBridge.isAvailable()
    fun convertRpuNalu(
        payload: ByteArray,
        payloadOffset: Int,
        payloadLength: Int,
        output: ByteArray,
        outputOffset: Int,
        outputCapacity: Int,
        mode: Int = 2
    ): Int = NativeBridge.convertRpuNalu(payload, payloadOffset, payloadLength, output, outputOffset, outputCapacity, mode)
}
