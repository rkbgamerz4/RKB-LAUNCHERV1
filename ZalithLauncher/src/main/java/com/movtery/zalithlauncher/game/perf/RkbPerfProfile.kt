/*
 * RKB LAUNCHER - performance profiles (opt-in) and device detection.
 *
 * Design rules:
 *  - BALANCED is exactly the launcher's previous behaviour (no extra JVM arguments). It is the default,
 *    so nothing changes for anyone until they choose another profile.
 *  - The other profiles only use standard HotSpot options (-XX:+UseG1GC, -XX:MaxGCPauseMillis,
 *    -XX:+UseSerialGC) and the heap-start size, and only on a "server" JVM. They never add an option
 *    when the user's or the game's own arguments already choose a collector (two collectors make the JVM refuse to start),
 *    and they never touch -Xmx (the user's RAM setting) or any world data.
 *  - These are NOT claimed to be faster. Use the session statistics (RkbSessionStats) to compare
 *    profiles on your own device.
 */
package com.movtery.zalithlauncher.game.perf

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

enum class RkbPerfProfile(
    val id: String,
    val label: String,
    val summary: String,
    /** Aspirational only. Never a promise: real numbers come from the measured sessions. */
    val target: String,
    /** Advice for Minecraft's own video settings. The launcher NEVER changes these. */
    val suggestions: List<String>
) {
    MaxFps(
        "max_fps", "Ultra quality",
        "Fixed-size heap (like Balanced) with the G1 collector and a 50 ms pause target: smoother frame times while you keep high visual settings. Best on 6 GB+ RAM and 8+ cores.",
        "Aspirational target: about 150-200 FPS (not guaranteed).",
        listOf("Keep your own visual settings.", "Use the renderer suggested below and check the 1% low, not only the average.")
    ),
    Balanced(
        "balanced", "Balanced",
        "The launcher's normal settings. No extra Java options.",
        "Aspirational target: about 250-300 FPS (not guaranteed).",
        listOf("Render distance around 10-12 chunks, simulation distance 8-10.", "Leave graphics on Fancy unless the 1% low is poor.")
    ),
    LowEnd(
        "low_end", "Low-end / Extreme performance",
        "Smaller starting heap and the Serial collector: lower memory use and fewer background GC threads competing with the game. Best on 4 GB RAM or fewer than 8 cores.",
        "Aspirational target: about 400 FPS (not guaranteed).",
        listOf("Render distance 6-8 chunks, simulation distance 5.", "Graphics Fast, smooth lighting off, entity shadows off, fewer particles.")
    );

    companion object {
        fun fromId(id: String?): RkbPerfProfile = entries.firstOrNull { it.id == id } ?: Balanced
    }
}

data class RkbDeviceInfo(
    val cores: Int,
    val totalRamMb: Int,
    val apiLevel: Int,
    val abi: String,
    val soc: String?,
    /** PowerManager thermal status (0 none ... 6 shutdown) or null when the device cannot report it. */
    val thermalStatus: Int?
)

object RkbPerf {
    fun readDevice(context: Context): RkbDeviceInfo {
        val mem = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(mem)
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            runCatching { (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus }.getOrNull()
        } else null
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeIf { it.isNotBlank() && it != Build.UNKNOWN } else null
        return RkbDeviceInfo(
            cores = Runtime.getRuntime().availableProcessors(),
            totalRamMb = (mem.totalMem / (1024 * 1024)).toInt(),
            apiLevel = Build.VERSION.SDK_INT,
            abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            soc = soc,
            thermalStatus = thermal
        )
    }

    /** Suggestion shown to the user; never applied automatically. */
    fun recommended(info: RkbDeviceInfo): RkbPerfProfile = when {
        info.totalRamMb in 1..4500 || info.cores <= 4 -> RkbPerfProfile.LowEnd
        info.totalRamMb >= 7000 && info.cores >= 8 -> RkbPerfProfile.MaxFps
        else -> RkbPerfProfile.Balanced
    }

    private val GC_SELECTOR = Regex("^-XX:[+-]Use\\w*GC$")

    /** True when some argument already picks a garbage collector (adding another would stop the JVM from starting). */
    fun hasCollectorChoice(args: List<String>): Boolean =
        args.any { GC_SELECTOR.matches(it) || it.startsWith("-XX:MaxGCPauseMillis") }

    /**
     * Applies [profile] to the final JVM argument list. Pure function (unit tested).
     * Returns the list of arguments that were added/changed, for logging and statistics.
     */
    fun apply(args: MutableList<String>, profile: RkbPerfProfile, xmxMb: Int, serverVm: Boolean): List<String> {
        if (profile == RkbPerfProfile.Balanced) return emptyList()
        val changes = mutableListOf<String>()

        if (profile == RkbPerfProfile.LowEnd && xmxMb >= 1024) {
            // start smaller than the maximum; never below 512 MB, never above the maximum
            val xms = (xmxMb / 2).coerceIn(512, xmxMb)
            if (args.removeIf { it.startsWith("-Xms") }) {
                args.add("-Xms${xms}M")
                changes += "-Xms${xms}M"
            }
        }

        if (serverVm && !hasCollectorChoice(args)) {
            val gcArgs = when (profile) {
                RkbPerfProfile.MaxFps -> listOf("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=50")
                RkbPerfProfile.LowEnd -> listOf("-XX:+UseSerialGC")
                RkbPerfProfile.Balanced -> emptyList()
            }
            args.addAll(gcArgs)
            changes += gcArgs
        }
        return changes
    }
}

/**
 * Safety net against a JVM option that a particular runtime does not accept (the JVM would then refuse to start).
 * Before a non-Balanced launch a marker file is written; it is removed as soon as Minecraft writes its first log line.
 * If the marker is still there at the next launch, the previous attempt never started, so the launcher returns to
 * Balanced instead of failing again. (Closing the game before it logs anything also triggers this - the cost is only
 * that the profile has to be selected again.)
 */
object RkbPerfGuard {
    private fun marker(dir: File) = File(dir, "rkb_profile_pending.txt")

    fun markPending(dir: File, profileId: String) {
        runCatching { marker(dir).writeText(profileId) }
    }

    fun clearPending(dir: File) {
        runCatching { marker(dir).delete() }
    }

    /** Returns the profile id of a launch that never started (and clears the marker), or null. */
    fun previousLaunchFailed(dir: File): String? {
        val m = marker(dir)
        if (!m.exists()) return null
        val id = runCatching { m.readText().trim() }.getOrNull()
        runCatching { m.delete() }
        return id?.takeIf { it.isNotEmpty() }
    }
}
