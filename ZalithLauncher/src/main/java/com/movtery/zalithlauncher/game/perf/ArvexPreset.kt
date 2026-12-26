package com.movtery.zalithlauncher.game.perf

import android.content.Context
import com.movtery.zalithlauncher.game.perf.RkbRendererAdvisor.advise
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.utils.isBiggerVer
import com.movtery.zalithlauncher.game.version.installed.utils.isLowerVer
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "ArvexPreset"

/**
 * One-click device optimizer preset.
 *
 * Converts detected hardware into a safe [ArvexPlan] plus renderer / resolution
 * choices, then persists through [ArvexStore] (which snapshots the previous
 * config and edits options.txt atomically). Nothing is forced that the device
 * cannot support: renderer choice is filtered by actual compatibility.
 */
enum class ArvexPreset(
    val id: String,
    val title: String,
    val profile: String,
    val summary: String,
    /** Preferred renderer order; the advisor/compatibility check picks the first usable one. */
    val preferredRenderers: List<String>,
) {
    FOUR_GB(
        "4GB_EFFICIENT",
        "4 GB RAM Phone",
        "Efficient",
        "Safe memory allocation, lower memory pressure, conservative graphics, stable gameplay",
        listOf("GL4ES", "Krypton Wrapper", "Kopper Zink"),
    ),
    SIX_GB(
        "6GB_BALANCED",
        "6 GB RAM Phone",
        "Balanced",
        "Balanced memory allocation, stable rendering, balanced graphics, consistent frame time",
        listOf("MobileGlues", "Kopper Zink", "GL4ES"),
    ),
    EIGHT_GB_PLUS(
        "8GB_HIGH_PERFORMANCE",
        "8 GB+ RAM Phone",
        "High Performance",
        "Higher safe heap, best compatible graphics, appropriate resolution, stable gameplay",
        listOf("Kopper Zink", "MobileGlues", "Krypton Wrapper"),
    );

    companion object {
        /** Recommend a preset purely from physical RAM (MiB). */
        fun recommend(physicalMb: Int): ArvexPreset = when {
            physicalMb >= 7168 -> EIGHT_GB_PLUS
            physicalMb >= 5120 -> SIX_GB
            else -> FOUR_GB
        }
    }

    /** Build the optimizer plan this preset implies. */
    fun toPlan(): ArvexPlan = when (this) {
        FOUR_GB -> ArvexPlan(RamTier.Optimized, PlayMode.Performance, jvm = true, memory = true, pacing = true, guard = true, graphics = true)
        SIX_GB -> ArvexPlan(RamTier.Performance, PlayMode.Performance, jvm = true, memory = true, pacing = true, guard = true, graphics = true)
        EIGHT_GB_PLUS -> ArvexPlan(RamTier.Extreme, PlayMode.Extreme, jvm = true, memory = true, pacing = true, guard = true, graphics = true)
    }

    /** Safe heap for this preset on the current device, or null if none fits. */
    fun heap(budget: MemoryBudget, originalHeap: Int, minecraftVersion: String?): Int? =
        toPlan().heap(budget, originalHeap, minecraftVersion)

    /**
     * Apply this preset to [version] on [context].
     *
     * Returns an [ApplyResult] describing what was configured. On any failure
     * the previous config is left untouched and [success] is false.
     */
    fun apply(context: Context, version: Version): ApplyResult {
        val store = ArvexOptimizer.store(version)
        val previous = store.current()
        val budget = ArvexOptimizer.budget(context)
        val originalHeap = version.getRamAllocation(context)
        val minecraft = version.getVersionInfo()?.minecraftVersion
        val isolated = version.isIsolation()

        val plan = toPlan()
        val heap = plan.heap(budget, originalHeap, minecraft)
        if (heap == null) {
            return ApplyResult(
                preset = this, heapMb = null, renderer = null, resolutionScale = null,
                fsrAvailable = false, previous = previous,
                message = plan.warning(budget, null, minecraft) ?: "No safe heap for this preset.",
                success = false,
            )
        }

        // Renderer: keep the current one if it is still compatible; otherwise pick the first
        // compatible preferred renderer, then fall back to the device advisor's suggestion.
        val currentRenderer = ArvexOptimizer.renderer(version)
        val renderer = currentRenderer ?: pickRenderer(context, version)

        // Resolution scale from the plan tier (honors the preset's graphics tier).
        val resolutionScale = plan.scale

        // FSR: only real if the selected renderer pipeline reports support.
        val fsrAvailable = fsrSupported(renderer)

        try {
            store.apply(plan, isolated)
            AllSettings.quickOptimizerPreset.save(id)
            Logger.info(TAG, "Applied preset $id for ${version.getVersionName()}; heap=$heap MiB renderer=$renderer")
            return ApplyResult(
                preset = this, heapMb = heap, renderer = renderer, resolutionScale = resolutionScale,
                fsrAvailable = fsrAvailable, previous = previous, message = null, success = true,
            )
        } catch (error: Exception) {
            return ApplyResult(
                preset = this, heapMb = heap, renderer = renderer, resolutionScale = null,
                fsrAvailable = false, previous = previous,
                message = error.message ?: "Unable to apply preset.",
                success = false,
            )
        }
    }

    private fun pickRenderer(context: Context, version: Version): String? {
        val available = Renderers.getRenderers().map { it.getRendererName() }
        for (name in preferredRenderers) {
            if (name !in available) continue
            if (!compatible(version, name)) continue
            AllSettings.renderer.save(name)
            val iface = Renderers.getRenderers().firstOrNull { it.getRendererName() == name }
            iface?.let { Renderers.setCurrentRenderer(it.getUniqueIdentifier()) }
            return name
        }
        val gpu = RkbDeviceProbe.gpuGuess()
        val vulkanMinor = RkbDeviceProbe.vulkanMinor(context)
        return advise(gpu, vulkanMinor, available).tryFirst?.takeIf { compatible(version, it) }
    }

    private fun compatible(version: Version, rendererName: String): Boolean {
        val minecraft = version.getVersionInfo()?.minecraftVersion ?: return true
        val iface = Renderers.getRenderers().firstOrNull { it.getRendererName() == rendererName } ?: return false
        if (iface.getMinMCVersion()?.let { minecraft.isLowerVer(it) } == true) return false
        if (iface.getMaxMCVersion()?.let { minecraft.isBiggerVer(it) } == true) return false
        return true
    }

    private fun fsrSupported(renderer: String?): Boolean {
        // FSR depends on the renderer pipeline. Treat only desktop-class backends
        // as potentially FSR-capable; everything else reports unavailable honestly.
        return renderer == "Kopper Zink" || renderer == "Krypton Wrapper"
    }
}

/**
 * Restore the settings that the last applied preset changed, back to the
 * snapshot kept by [ArvexStore]. Returns true when a previous state existed.
 */
fun restorePreviousPreset(version: Version): Boolean {
    val store = ArvexOptimizer.store(version)
    if (store.current() == null) return false
    store.restore(version.isIsolation())
    AllSettings.quickOptimizerPreset.save("")
    return true
}

/** Result of applying a preset. */
data class ApplyResult(
    val preset: ArvexPreset,
    val heapMb: Int?,
    val renderer: String?,
    val resolutionScale: Int?,
    val fsrAvailable: Boolean,
    val previous: ArvexPlan?,
    val message: String?,
    val success: Boolean,
)
