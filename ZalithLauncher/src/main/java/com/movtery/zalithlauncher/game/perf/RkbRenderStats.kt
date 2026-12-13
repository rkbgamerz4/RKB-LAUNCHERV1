package com.movtery.zalithlauncher.game.perf

object RkbRenderStats {
    data class Stage(val samples: Long, val meanNs: Long, val maxNs: Long)

    data class Snapshot(
        val backend: Int,
        val sampledFrames: Long,
        val stages: List<Stage>
    ) {
        val backendName: String get() = when (backend) {
            1 -> "egl_gl"
            2 -> "osmesa"
            3 -> "virgl"
            4 -> "vulkan"
            5 -> "sdl_egl"
            else -> "unknown"
        }
    }

    internal fun parseColumns(columns: List<String>): Snapshot? {
        if (columns.size != 20) return null
        val backend = when (columns[0]) {
            "egl_gl" -> 1
            "osmesa" -> 2
            "virgl" -> 3
            "vulkan" -> 4
            "sdl_egl" -> 5
            "unknown" -> 0
            else -> return null
        }
        val frames = columns[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val stages = (0 until 6).map { index ->
            val offset = 2 + index * 3
            val samples = columns[offset].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val mean = columns[offset + 1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val max = columns[offset + 2].toLongOrNull()?.takeIf { it >= mean } ?: return null
            if (samples == 0L && (mean != 0L || max != 0L)) return null
            Stage(samples, mean, max)
        }
        if (stages[0].samples != frames) return null
        return Snapshot(backend, frames, stages)
    }

    fun read(): Snapshot? = runCatching {
        val values = LongArray(20)
        if (!RkbRenderStatsNative.nativeSnapshot(values)) return null
        Snapshot(
            backend = values[0].toInt(),
            sampledFrames = values[1],
            stages = (0 until 6).map { index ->
                val offset = 2 + index * 3
                Stage(values[offset], values[offset + 1], values[offset + 2])
            }
        )
    }.getOrNull()

    fun reset() { runCatching { RkbRenderStatsNative.nativeReset() } }
}
