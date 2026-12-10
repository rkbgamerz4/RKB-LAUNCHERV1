/*
 * RKB LAUNCHER - performance profiles (opt-in) and device detection.
 *
 * Design rules:
 *  - BALANCED is the launcher's previous behaviour (no extra JVM arguments) and the default, so nothing
 *    changes for anyone until they choose another profile.
 *  - The other profiles only use standard HotSpot options that exist on the "server" JVM (G1, Serial,
 *    Parallel and their documented tuning flags). They are never added on a client-only JVM.
 *  - Nothing is added when the user's own JVM arguments already choose a collector or tune the GC:
 *    two collectors make the JVM refuse to start and explicit user choices must not be overridden.
 *  - -Xms / -Xmx are owned by the existing RAM allocation setting and are never changed here.
 *  - None of this is claimed to be faster. Compare the measured sessions (RkbSessionStats) on the device.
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
    /** Exactly what this profile adds (or that it adds nothing). Never a promise of a frame rate. */
    val target: String,
    /** Advice for Minecraft's own video settings. The launcher NEVER changes these. */
    val suggestions: List<String>
) {
    Balanced(
        "balanced", "Balanced",
        "The launcher's normal configuration. No extra Java options, so compatibility and stability are unchanged.",
        "Adds no JVM options.",
        listOf("Use the renderer that is stable on this device.", "Compare the measured sessions below instead of assuming a profile is faster.")
    ),
    HighFps(
        "high_fps", "High FPS",
        "G1 collector with a 50 ms pause target on the server JVM. Aims at steadier frame times without changing the heap.",
        "Adds: -XX:+UseG1GC -XX:MaxGCPauseMillis=50",
        listOf("Keep the renderer that already works well.", "Lower render distance a little if the 1% low is poor.")
    ),
    Maximum(
        "maximum", "Maximum performance",
        "G1 with a 30 ms pause target plus parallel reference processing on the server JVM: the most aggressive safe GC tuning this runtime supports. The heap is not changed.",
        "Adds: -XX:+UseG1GC -XX:MaxGCPauseMillis=30 -XX:+ParallelRefProcEnabled",
        listOf("Try High FPS first on 6 GB devices.", "Check the measured sessions: switch back if the 1% low gets worse.")
    ),
    Custom(
        "custom", "Custom",
        "Choose the garbage collector, the G1 pause target and reference processing yourself. The choices are stored independently and persist across restarts and versions.",
        "Adds only the options you select below, and only when your own JVM arguments do not already choose a collector.",
        listOf("Leave the collector on \"JVM default\" for maximum compatibility.", "Compare the measured sessions below after each change.")
    );

    companion object {
        fun fromId(id: String?): RkbPerfProfile = when (id) {
            // Legacy ids from earlier builds; keep the closest new profile so nothing is lost on upgrade.
            "max_fps" -> HighFps
            "low_end" -> Balanced
            else -> entries.firstOrNull { it.id == id } ?: Balanced
        }
    }
}

/**
 * The user-selectable part of the [RkbPerfProfile.Custom] profile.
 * Stored in independent settings so it survives profile changes and restarts.
 */
data class RkbPerfCustom(
    /** One of [GC_NONE], [GC_G1], [GC_SERIAL] or [GC_PARALLEL]. */
    val gc: String = "g1",
    /** G1 pause target in milliseconds; 0 means "leave the JVM default". Ignored for other collectors. */
    val pauseMs: Int = 50,
    /** Adds -XX:+ParallelRefProcEnabled with G1 when true. */
    val parallelRefProc: Boolean = true
) {
    fun args(): List<String> = when (gc) {
        GC_G1 -> buildList {
            add("-XX:+UseG1GC")
            if (pauseMs > 0) add("-XX:MaxGCPauseMillis=${pauseMs.coerceIn(10, 500)}")
            if (parallelRefProc) add("-XX:+ParallelRefProcEnabled")
        }
        GC_SERIAL -> listOf("-XX:+UseSerialGC")
        GC_PARALLEL -> listOf("-XX:+UseParallelGC")
        else -> emptyList()
    }

    companion object {
        const val GC_NONE = "none"
        const val GC_G1 = "g1"
        const val GC_SERIAL = "serial"
        const val GC_PARALLEL = "parallel"

        val GC_CHOICES = listOf(GC_NONE, GC_G1, GC_SERIAL, GC_PARALLEL)

        /** Builds the configuration from persisted settings, tolerating anything malformed. */
        fun fromSettings(gc: String?, pause: String?, parallelRefProc: Boolean): RkbPerfCustom =
            RkbPerfCustom(
                gc = gc?.takeIf { it in GC_CHOICES } ?: GC_G1,
                pauseMs = pause?.toIntOrNull()?.coerceIn(0, 500) ?: 50,
                parallelRefProc = parallelRefProc
            )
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
        info.totalRamMb in 1..4500 || info.cores <= 4 -> RkbPerfProfile.Balanced
        info.totalRamMb >= 7000 && info.cores >= 8 -> RkbPerfProfile.HighFps
        else -> RkbPerfProfile.Balanced
    }

    private val GC_SELECTOR = Regex("^-XX:[+-]Use\\w*GC$")
    private val GC_TUNING = Regex("^-XX:(MaxGCPauseMillis|[+-]ParallelRefProcEnabled).*$")

    /**
     * True when some argument already chooses a collector or tunes the GC. Adding another collector would
     * stop the JVM from starting, and we must never override an explicit user choice.
     */
    fun hasCollectorChoice(args: List<String>): Boolean =
        args.any { GC_SELECTOR.matches(it) || GC_TUNING.matches(it) }

    /**
     * Applies [profile] to the final JVM argument list. Pure function (unit tested).
     * Returns the list of arguments that were added, for logging and statistics.
     */
    fun apply(
        args: MutableList<String>,
        profile: RkbPerfProfile,
        serverVm: Boolean,
        custom: RkbPerfCustom = RkbPerfCustom()
    ): List<String> {
        if (profile == RkbPerfProfile.Balanced) return emptyList()
        if (!serverVm) return emptyList()
        if (hasCollectorChoice(args)) return emptyList()

        val flags = when (profile) {
            RkbPerfProfile.HighFps -> listOf("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=50")
            RkbPerfProfile.Maximum -> listOf("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=30", "-XX:+ParallelRefProcEnabled")
            RkbPerfProfile.Custom -> custom.args()
            RkbPerfProfile.Balanced -> emptyList()
        }
        if (flags.isNotEmpty()) args.addAll(flags)
        return flags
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
