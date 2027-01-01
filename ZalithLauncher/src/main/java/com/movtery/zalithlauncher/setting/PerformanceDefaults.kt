package com.movtery.zalithlauncher.setting

import kotlin.math.ceil

/**
 * First-run graphics defaults, following the rules Zero Launcher uses (from PojavLauncher,
 * LauncherPreferences.isDevicePowerful / findBestResolution).
 */
object PerformanceDefaults {
    /** More than 4 GB RAM, a 1080p or larger screen, more than 4 cores that differ in speed. */
    fun isPowerful(sdk: Int, totalRamMb: Int, minSidePx: Int, cores: Int, allCoresSameSpeed: Boolean) =
        sdk >= 29 && totalRamMb > 4096 && minSidePx >= 1080 && cores > 4 && !allCoresSameSpeed

    /** Small Mali parts, where RAM and core count alone overstate what the GPU can draw. */
    fun isEntryLevelGpu(glRenderer: String?): Boolean =
        glRenderer != null && Regex("Mali-G(31|51|52)\\b").containsMatchIn(glRenderer)

    /** Percentage that renders at about 1080p (powerful) or 720p, in steps of 5. */
    fun resolutionPercent(minSidePx: Int, powerful: Boolean, entryGpu: Boolean = false): Int {
        val target = if (powerful && !entryGpu) 1080 else 720
        if (minSidePx <= target) return 100
        return (ceil(100f * target / minSidePx / 5f) * 5).toInt()
    }
}
