package com.movtery.zalithlauncher.game.perf

/**
 * Device presets ported from Zero Launcher's "Quick Device Optimizer" (GPL-3.0),
 * LauncherPreferenceFragment.applyPreset. Values are the reference's own.
 *
 * Not available in ARVEX: the MobileGlues FSR level and the PERFORMANCE / MAXIMUM runtime modes.
 * NORMAL mode adds nothing, which is what an active preset does here. The reference does not switch renderer.
 */
enum class DevicePreset(
    val key: String,
    val badge: String,
    val title: String,
    val resolution: Int,
    val vsync: Boolean,
    val alternateSurface: Boolean
) {
    Low("low", "4GB", "4GB RAM Phone (Efficient)", 70, false, false),
    Medium("med", "6GB", "6GB RAM Phone (Balanced)", 85, true, true),
    High("high", "8GB+", "8GB+ RAM Phone (Flagship)", 100, true, true);

    /**
     * Heap in MiB for a device with [totalMb] physical RAM whose safe ceiling is [maxMb],
     * or null when this preset must not be applied (High needs a ceiling of at least 4096).
     */
    fun heapMb(totalMb: Int, maxMb: Int): Int? {
        val requested = when (this) {
            Low -> minOf(1536, maxMb)
            Medium -> minOf(3072, maxMb)
            High -> {
                if (maxMb < HIGH_MINIMUM_MB) return null
                val scaled = ((totalMb * 0.55f) / 256f).toInt() * 256
                minOf(scaled.coerceIn(HIGH_MINIMUM_MB, 6144), maxMb)
            }
        }
        // Same 128 MB steps as the reference's sanitizeRamAllocation
        return maxOf(256, (requested / 128) * 128)
    }

    companion object {
        private const val HIGH_MINIMUM_MB = 4096

        fun fromKey(key: String): DevicePreset? = entries.firstOrNull { it.key == key }
    }
}

/** JVM options that size the heap. While a preset is active only the launcher's own may remain. */
fun isHeapArg(arg: String): Boolean =
    listOf(
        "-Xms", "-Xmx", "-XX:InitialHeapSize=", "-XX:MinHeapSize=", "-XX:MaxHeapSize=",
        "-XX:SoftMaxHeapSize=", "-XX:+AggressiveHeap",
        // Option files can carry heap sizes that cannot be inspected here
        "-XX:VMOptionsFile=", "-XX:Flags=", "@"
    ).any { arg.startsWith(it) }

/** The two options the launcher itself sets from the selected RAM. */
fun isHeapSizeArg(arg: String): Boolean = arg.startsWith("-Xms") || arg.startsWith("-Xmx")

/** Removes matching options from the JVM part of [args] (before [boundary]); game arguments are kept. */
fun withoutHeapArgs(
    args: List<String>,
    boundary: String = "mio.Wrapper",
    matches: (String) -> Boolean = ::isHeapArg
): List<String> {
    val end = args.indexOf(boundary).let { if (it < 0) args.size else it }
    return args.subList(0, end).filterNot(matches) + args.subList(end, args.size)
}

/** The player's -XX:ActiveProcessorCount if it is between 1 and [available], otherwise [available]. */
fun resolveProcessorCount(args: List<String>, available: Int): Int =
    args.lastOrNull { it.startsWith("-XX:ActiveProcessorCount=") }
        ?.substringAfter('=')?.toIntOrNull()
        ?.takeIf { it in 1..available }
        ?: available

/** The player's values from before the first preset, so they can be restored. */
data class PresetBackup(
    val ramMb: Int,
    val resolutionRule: String,
    val resolution: Int,
    val vsync: Boolean,
    val surfaceView: Boolean
) {
    fun encode() = listOf(ramMb, resolutionRule, resolution, vsync, surfaceView).joinToString("|")

    companion object {
        fun decode(raw: String): PresetBackup? {
            val f = raw.split('|')
            if (f.size != 5) return null
            return PresetBackup(
                f[0].toIntOrNull() ?: return null,
                f[1],
                f[2].toIntOrNull() ?: return null,
                f[3].toBooleanStrictOrNull() ?: return null,
                f[4].toBooleanStrictOrNull() ?: return null
            )
        }
    }
}
