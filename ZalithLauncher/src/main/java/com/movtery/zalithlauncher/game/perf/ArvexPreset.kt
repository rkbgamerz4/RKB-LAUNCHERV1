package com.movtery.zalithlauncher.game.perf

import android.content.Context
import com.movtery.zalithlauncher.game.perf.RkbRendererAdvisor.advise
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.renderer.resolveRendererIdentifier
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "ArvexPreset"

/**
 * One-click device optimizer preset.
 *
 * Converts detected hardware into a safe [ArvexPlan] plus renderer / resolution
 * choices, then persists through [ArvexStore] (which snapshots the previous
 * config and edits options.txt atomically). Nothing is forced that the device
 * cannot support — an incompatible renderer falls back to the current one.
 */
enum class ArvexPreset(
    val id: String,
    val title: String,
    val summary: String,
) {
    FOUR_GB(
        "4GB_EFFICIENT",
        "4 GB RAM — Efficient",
        "Conservative heap, lightweight renderer, performance mode",
    ),
    SIX_GB(
        "6GB_BALANCED",
        "6 GB RAM — Balanced",
        "Moderate heap, balanced resolution, performance mode",
    ),
    EIGHT_GB_PLUS(
        "8GB_HIGH_PERFORMANCE",
        "8 GB+ RAM — High Performance",
        "Higher bounded heap, best compatible renderer, maximum mode",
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

        // Renderer: keep the current one if it's still compatible; otherwise auto-select.
        val currentRenderer = ArvexOptimizer.renderer(version)
        val renderer = if (currentRenderer != null) {
            currentRenderer
        } else {
            selectRenderer(context)?.let { name ->
                AllSettings.renderer.save(name)
                val iface = Renderers.getRenderers().firstOrNull { it.getRendererName() == name }
                iface?.let { Renderers.setCurrentRenderer(it.getUniqueIdentifier()) }
                name
            } ?: currentRenderer
        }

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

    private fun selectRenderer(context: Context): String? {
        val gpu = com.movtery.zalithlauncher.game.perf.RkbDeviceProbe.gpuGuess()
        val vulkanMinor = com.movtery.zalithlauncher.game.perf.RkbDeviceProbe.vulkanMinor(context)
        val available = Renderers.getRenderers().map { it.getRendererName() }
        return advise(gpu, vulkanMinor, available).tryFirst
    }

    private fun fsrSupported(renderer: String?): Boolean {
        // FSR depends on the renderer pipeline. Treat only desktop-class backends
        // as potentially FSR-capable; everything else reports unavailable honestly.
        return renderer == "Kopper Zink" || renderer == "Krypton Wrapper"
    }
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
