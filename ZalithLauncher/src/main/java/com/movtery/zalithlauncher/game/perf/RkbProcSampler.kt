package com.movtery.zalithlauncher.game.perf

import android.system.Os
import android.system.OsConstants
import java.io.File

/** Reads this process's CPU time and resident memory (the game JVM runs inside this process). Never throws. */
class RkbProcSampler {
    class Sample(val coresBusy: Double?, val rssKb: Long?)

    private val ticksPerSecond: Long = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L).takeIf { it > 0 } ?: 100L
    private var prevTicks: Long? = null
    private var prevMs: Long = 0

    fun sample(nowMs: Long): Sample {
        val ticks = runCatching { RkbProcStats.parseCpuTicks(File("/proc/self/stat").readText()) }.getOrNull()
        val rss = runCatching { RkbProcStats.parseRssKb(File("/proc/self/status").readText()) }.getOrNull()
        var cores: Double? = null
        val p = prevTicks
        if (ticks != null && p != null) cores = RkbProcStats.coresBusy(ticks - p, nowMs - prevMs, ticksPerSecond)
        if (ticks != null) { prevTicks = ticks; prevMs = nowMs }
        return Sample(cores, rss)
    }
}
