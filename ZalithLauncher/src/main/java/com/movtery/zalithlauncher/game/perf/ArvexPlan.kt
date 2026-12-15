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
    val guard: Boolean = true, val graphics: Boolean = false
) {
    fun heap(budget: MemoryBudget, original: Int): Int? {
        if (!memory) return original.takeIf { it in 256..budget.ceiling }
        val requested = tier.maximum - (tier.maximum - tier.minimum) * mode.ordinal / 3
        return minOf(requested / 64 * 64, budget.ceiling).takeIf { it >= 512 }
    }

    fun options(): Map<String, String> = if (!graphics) emptyMap() else mapOf(
        "renderDistance" to tier.distance.toString(),
        "simulationDistance" to if (tier == RamTier.Extreme) "6" else "5",
        "particles" to if (tier < RamTier.Performance) "2" else "1",
        "renderClouds" to if (tier == RamTier.Extreme) "\"fast\"" else "\"false\""
    )

    internal fun instanceMaximum(later: List<String>): Int? = later.lastOrNull {
        it.startsWith("-Xmx") || it.startsWith("-XX:MaxHeapSize=")
    }?.let { heapMiB(it) }

    fun tune(args: MutableList<String>, heap: Int, java: Int, server: Boolean, later: List<String> = emptyList()): List<String> {
        val initial = later.filter { it.startsWith("-Xms") || it.startsWith("-XX:InitialHeapSize=") }
        val maximum = instanceMaximum(later)
        val limit = maximum ?: heap
        require(limit in 1..heap && initial.all { heapMiB(it) in 0..limit }) {
            "Instance heap options exceed the optimizer budget. Review memory settings or restore previous settings."
        }
        if (maximum != null) args.removeAll { it.startsWith("-Xmx") }
        if (initial.isNotEmpty()) args.removeAll { it.startsWith("-Xms") }
        else if (limit < heap && args.removeAll { it.startsWith("-Xms") }) args.add("-Xms${limit}M")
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
    constructor(plan: ArvexPlan) : this(plan.tier.scale.takeIf { plan.graphics })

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
