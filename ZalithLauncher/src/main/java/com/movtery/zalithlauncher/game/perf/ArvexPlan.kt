package com.movtery.zalithlauncher.game.perf

enum class RamTier(val title: String, val minimum: Int, val maximum: Int, val scale: Int, val distance: Int) {
    Light("2 GB · Ultra Light", 512, 768, 50, 3),
    Optimized("4 GB · Optimized", 1024, 1536, 75, 5),
    Performance("6 GB · Performance", 1536, 2048, 90, 6),
    Extreme("8 GB+ · Extreme", 2048, 3072, 100, 8);

    companion object {
        fun recommend(physicalMb: Int) = when {
            physicalMb >= 7168 -> Extreme
            physicalMb >= 5120 -> Performance
            physicalMb >= 3072 -> Optimized
            else -> Light
        }
    }
}

enum class PlayMode(val title: String, val goal: Int, val displayHz: Int, val saveSeconds: Int) {
    Extreme("Extreme Performance", 100, 0, 20),
    Performance("Performance", 90, 100, 10),
    Balanced("Balanced", 70, 90, 15),
    Saver("Ultra Battery Saver", 60, 60, 30)
}

data class MemoryBudget(val physical: Int, val available: Int, val threshold: Int, val low: Boolean, val limit: Int) {
    val recommended = RamTier.recommend(physical)
    val ceiling = if (low) 0 else minOf(limit, physical / 2, recommended.maximum,
        (available - threshold.coerceAtLeast(0) - 384).coerceAtLeast(0) * 2 / 3) / 64 * 64
}

data class ArvexPlan(
    val tier: RamTier, val mode: PlayMode = PlayMode.Performance,
    val jvm: Boolean = true, val memory: Boolean = true, val pacing: Boolean = true,
    val guard: Boolean = true, val graphics: Boolean = false,
    val excluded: Set<String> = emptySet()
) {
    val scale get() = tier.scale.takeIf { graphics && "resolution" !in excluded }
    val checkpointSeconds get() = if (tier == RamTier.Light) 45 else mode.saveSeconds.coerceAtLeast(20)

    fun heap(budget: MemoryBudget, original: Int, minecraft: String? = null): Int? {
        if (!memory) return original.takeIf { it in 256..budget.ceiling }
        val hardware = budget.recommended
        val target = hardware.maximum - (hardware.maximum - hardware.minimum) * mode.ordinal / 3
        val requested = if (minecraft == "1.21.11" && hardware == RamTier.Optimized)
            maxOf(target, original.coerceAtMost(hardware.maximum)) else target
        return minOf(requested / 64 * 64, budget.ceiling).takeIf { it >= 512 }
    }

    fun warning(budget: MemoryBudget, heap: Int?, minecraft: String?): String? = when {
        budget.low -> "Android reports low memory. Close other apps and refresh RAM."
        heap == null -> "No safe heap for this configuration. Current limit ${budget.ceiling} MiB after Android and native reserves."
        minecraft == "1.21.11" && heap < 1024 -> "Only $heap MiB for Minecraft 1.21.11. GC stalls or launch failure are possible. " + when {
            !memory -> "Check your manual heap setting."
            budget.recommended == RamTier.Light -> "Physical RAM limits the safe heap."
            else -> "Free memory is limited. Close other apps and refresh RAM."
        }
        else -> null
    }

    fun graphicsValues(): Map<String, String> = buildMap {
        put("renderDistance", tier.distance.toString())
        put("simulationDistance", if (tier == RamTier.Extreme) "6" else "5")
        put("particles", if (tier < RamTier.Performance) "2" else "1")
        put("renderClouds", if (tier == RamTier.Extreme) "\"fast\"" else "\"false\"")
        if (tier == RamTier.Light) {
            put("entityShadows", "false")
            put("entityDistanceScaling", "0.5")
            put("biomeBlendRadius", "0")
        }
    }

    fun options(): Map<String, String> = if (!graphics) emptyMap() else graphicsValues().filterKeys { it !in excluded }

    internal fun instanceMaximum(later: List<String>, fallback: Int): Int? = later.lastOrNull {
        it.startsWith("-Xmx") || it.startsWith("-XX:MaxHeapSize=")
    }?.let { parseHeapMiB(it, fallback) }

    /** Parse a heap argument like "-XmxN[G|M|K]" or "-XX:MaxHeapSize=N[G|M|K]" into MiB. */
    private fun parseHeapMiB(arg: String, fallback: Int): Int {
        val afterPrefix = arg.drop(4) // removes "-Xmx" or "-XX:"
        val valuePart = afterPrefix.substringAfter('=').lowercase()
        val unit = valuePart.lastOrNull() ?: 'm'
        val amountStr = if (unit.isLetter()) valuePart.dropLast(1) else valuePart
        val amount = amountStr.toLongOrNull() ?: return fallback
        return when (unit) {
            'g' -> ((amount * (1L shl 30) + 1048575) shr 20).toInt()
            'm' -> ((amount * (1L shl 20) + 1048575) shr 20).toInt()
            'k' -> ((amount * 1024L + 1048575) shr 20).toInt()
            else -> fallback // unknown unit, fall back to configured heap
        }
    }

    fun tune(args: MutableList<String>, heap: Int, java: Int, server: Boolean, later: List<String> = emptyList()): List<String> {
        val initial = later.filter { it.startsWith("-Xms") || it.startsWith("-XX:InitialHeapSize=") }
        val maximum = instanceMaximum(later, heap)
        val limit = maximum ?: heap
        require(limit in 1..heap && initial.all { parseHeapMiB(it, heap) in 0..limit }) {
            "Instance heap options exceed the optimizer budget. Review memory settings or restore previous settings."
        }

        // Only remove/re-add -Xmx if the user's actual value in args differs from the calculated limit
        val userXmx = args.find { it.startsWith("-Xmx") || it.startsWith("-XX:MaxHeapSize=") }
        if (maximum != null && userXmx != null) {
            val userParsed = parseHeapMiB(userXmx, heap)
            val limitParsed = parseHeapMiB("-Xmx${limit}M", heap)
            if (userParsed != limitParsed) {
                args.removeAll { it.startsWith("-Xmx") || it.startsWith("-XX:MaxHeapSize=") }
                args.add("-Xmx${limit}M")
            }
        }

        // Only remove/re-add -Xms if the user's actual value in args differs from the calculated limit
        val userXms = args.find { it.startsWith("-Xms") || it.startsWith("-XX:InitialHeapSize=") }
        if (initial.isNotEmpty() && userXms != null) {
            val userParsed = parseHeapMiB(userXms, heap)
            val limitParsed = parseHeapMiB("-Xms${limit}M", heap)
            if (userParsed != limitParsed) {
                args.removeAll { it.startsWith("-Xms") || it.startsWith("-XX:InitialHeapSize=") }
                args.add("-Xms${limit}M")
            }
        } else if (initial.isNotEmpty() && userXms == null && limit < heap) {
            // No user -Xms set and limit < heap; add it
            args.add("-Xms${limit}M")
        }
        if (!jvm || !server || java < 17 || heap < 512) return emptyList()
        val changes = mutableListOf<String>()
        if (args.none { it.startsWith("-XX:InitialHeapSize=") } && args.removeAll { it.startsWith("-Xms") }) {
            changes += "-Xms${(limit / 2).coerceIn(256, 768).coerceAtMost(limit)}M"
        }
        fun collectorOption(arg: String) = arg.startsWith("-XX:") && (arg.contains("GC") || arg.contains("G1"))
        if (limit >= 1536 && java in setOf(17, 21, 25) && args.none(::collectorOption) &&
            later.none(::collectorOption)) changes += "-XX:+UseG1GC"
        args.addAll(changes)
        return changes
    }

    private fun heapMiB(option: String): Int {
        val value = option.substringAfter('=', option.drop(4)).lowercase()
        val units = when (value.lastOrNull()) {
            'g' -> 1L shl 30
            'm' -> 1L shl 20
            'k' -> 1024L
            else -> 1L
        }
        val amount = (if (units == 1L) value else value.dropLast(1)).toLongOrNull()
        require(amount != null && amount in 0..(Int.MAX_VALUE.toLong() shl 20) / units) {
            "Invalid instance heap option. Review JVM settings."
        }
        return ((amount * units + 1048575) shr 20).toInt()
    }
}

internal data class SessionResolution(val scale: Int?) {
    constructor(plan: ArvexPlan) : this(plan.scale)

    fun manual() = SessionResolution(null)
    fun percentage(saved: Int) = scale ?: saved
    fun custom(savedCustom: Boolean) = scale == null && savedCustom
}

class FpsGuard(private val goal: Int) {
    private var since = 0L
    private var last = 0L
    private var cooldown = 0L
    var reduced = false
        private set

    fun sample(now: Long, fps: Int, playing: Boolean): Boolean {
        if (!playing || fps <= 0 || now - last > 3000 || now < last) {
            since = now
            reduced = false
        }
        last = now
        if (!playing || fps <= 0) return false
        val sustained = if (reduced) fps >= goal * 0.95 else fps < goal * 0.85
        if (!sustained) since = now
        if (!sustained || now - since < 15000 || now < cooldown) return false
        reduced = !reduced
        since = now
        cooldown = now + 60000
        return reduced
    }
}
