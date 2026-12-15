package com.movtery.zalithlauncher.game.perf

/**
 * Per-frame timing from the native recorder (rkb_frame_stats.c). Unlike the once-per-second FPS counter this sees every
 * swap, so it can report real 1% / 0.1% lows and hitches. Returns null when the library/symbol is unavailable or fewer
 * than 100 frames were recorded; callers must treat null as "not measured", never as zero.
 */
object RkbFrameStats {
    class Snapshot(
        val frames: Long,
        val avgFps: Int,
        /** FPS at the 99th-percentile frame time. */
        val low1Fps: Int,
        /** FPS at the 99.9th-percentile frame time. */
        val low01Fps: Int,
        val p50Us: Long,
        val p99Us: Long,
        val p999Us: Long,
        val maxUs: Long,
        /** Frames slower than 50 ms. */
        val hitches: Long,
        /** Gaps longer than 1 s (loading screens etc.), excluded from the distribution. */
        val stalls: Long,
        val windowUs: Long? = null,
        val below100Us: Long? = null,
        val below70Us: Long? = null,
        val below90Us: Long? = null,
        val over33: Long? = null
    )

    fun read(): Snapshot? = runCatching {
        val a = LongArray(15) { -1L }
        if (!RkbFrameStatsNative.nativeSnapshot(a)) return null
        Snapshot(a[0], a[1].toInt(), a[2].toInt(), a[3].toInt(), a[4], a[5], a[6], a[7], a[8], a[9],
            a[10].takeIf { it >= 0 }, a[11].takeIf { it >= 0 }, a[12].takeIf { it >= 0 },
            a[13].takeIf { it >= 0 }, a[14].takeIf { it >= 0 })
    }.getOrNull() // UnsatisfiedLinkError etc. -> not measured

    fun reset() { runCatching { RkbFrameStatsNative.nativeReset() } }
}
