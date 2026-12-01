package com.lunaplayer.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Связанный по каналам компрессор PCM: тихие звуки усиливаются, громкие ослабляются.
 * Ограничение пика мгновенное, восстановление усиления плавное (200 мс).
 * Не меняет число кадров, каналы, частоту дискретизации; не обрабатывает битстрим.
 */
internal class PcmDynamicsGain(sampleRate: Int) {
    private val release = exp(-1.0 / (0.2 * sampleRate.coerceAtLeast(1))).toFloat()
    private var envelope = 0f

    fun reset() { envelope = 0f }

    fun gain(peak: Float): Float {
        envelope = maxOf(peak.coerceIn(0f, 1f), envelope * release)
        val threshold = 0.18f
        val makeup = 1.65f
        val compressed = if (envelope <= threshold) envelope else threshold + (envelope - threshold) / 4f
        return if (envelope <= threshold) makeup else (compressed / envelope * makeup).coerceAtMost(makeup)
    }

    fun sample(value: Short, gain: Float): Short =
        (value.toFloat() * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
}

@UnstableApi
internal class PcmDynamicsProcessor : BaseAudioProcessor() {
    private var dynamics = PcmDynamicsGain(48000)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount > 0)
            inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    @Suppress("DEPRECATION")
    override fun onFlush() {
        dynamics = PcmDynamicsGain(inputAudioFormat.sampleRate)
    }

    override fun onReset() {
        dynamics.reset()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val frameSize = channels * 2
        val bytes = inputBuffer.remaining() / frameSize * frameSize
        val output = replaceOutputBuffer(bytes).order(ByteOrder.nativeOrder())
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val end = input.position() + bytes
        while (input.position() < end) {
            val position = input.position()
            var peak = 0
            for (channel in 0 until channels) {
                peak = maxOf(peak, abs(input.getShort(position + channel * 2).toInt()))
            }
            val gain = dynamics.gain(peak / 32768f)
            repeat(channels) { output.putShort(dynamics.sample(input.short, gain)) }
        }
        output.flip()
    }
}
