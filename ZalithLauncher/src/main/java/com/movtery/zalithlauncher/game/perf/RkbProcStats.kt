package com.movtery.zalithlauncher.game.perf

/**
 * Pure parsing/maths for the per-process CPU and memory numbers shown next to FPS (so a change can be judged by
 * "how much CPU did it cost", not only by FPS). The file reading lives in [RkbProcSampler].
 */
object RkbProcStats {
    /**
     * utime + stime in clock ticks from the text of /proc/<pid>/stat.
     * The command name (field 2) may contain spaces and parentheses, so fields are counted after the LAST ')'.
     */
    fun parseCpuTicks(stat: String): Long? {
        val end = stat.lastIndexOf(')')
        if (end < 0) return null
        val f = stat.substring(end + 1).trim().split(' ').filter { it.isNotEmpty() }
        // f[0] is field 3 (state); utime is field 14 -> f[11]; stime is field 15 -> f[12]
        val utime = f.getOrNull(11)?.toLongOrNull() ?: return null
        val stime = f.getOrNull(12)?.toLongOrNull() ?: return null
        return utime + stime
    }

    private val VM_RSS = Regex("""VmRSS:\s+(\d+)\s*kB""")

    /** Resident memory in kB from the text of /proc/<pid>/status. */
    fun parseRssKb(status: String): Long? = VM_RSS.find(status)?.groupValues?.get(1)?.toLongOrNull()

    /** Average number of CPU cores kept busy over the interval (2.5 = two and a half cores fully used). */
    fun coresBusy(deltaTicks: Long, deltaWallMs: Long, ticksPerSecond: Long): Double? {
        if (deltaTicks < 0 || deltaWallMs <= 0 || ticksPerSecond <= 0) return null
        return (deltaTicks.toDouble() / ticksPerSecond) / (deltaWallMs / 1000.0)
    }
}
