package com.lunaplayer.player

/** Только для программного AV1. Обычный режим совпадает с параметрами Media3 1.9.0. */
internal data class Av1DecoderConfig(
    val threads: Int,
    val frameDelay: Int,
    val inputBuffers: Int,
    val outputBuffers: Int
) {
    companion object {
        fun forMode(throughput: Boolean, processors: Int): Av1DecoderConfig {
            if (!throughput || processors < 4) return Av1DecoderConfig(0, 2, 4, 4)
            // Больше параллельных кадров, без изменения разрешения или пропуска эффектов.
            // Ограничиваем число потоков и буферов, чтобы не наращивать память без предела.
            return Av1DecoderConfig(processors.coerceIn(4, 8), 4, 6, 6)
        }
    }
}
