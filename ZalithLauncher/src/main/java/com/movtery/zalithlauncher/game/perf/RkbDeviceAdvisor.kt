package com.movtery.zalithlauncher.game.perf

/**
 * Device-aware suggestions. NOTHING here is applied automatically and none of it is a measured verdict:
 * it only proposes what to test first, with the reason, so the user can compare with the benchmark procedure.
 */
enum class GpuFamily(val label: String) {
    ADRENO("Adreno"), MALI("Mali"), XCLIPSE("Xclipse"), UNKNOWN("unknown")
}

class GpuGuess(val family: GpuFamily, val confident: Boolean, val basis: String)

object RkbGpuGuess {
    /**
     * Infers the GPU family from the SoC identity (no GL context needed). Qualcomm is certain (Adreno). Other vendors
     * are marked "likely" because a vendor can ship more than one GPU.
     */
    fun fromSoc(manufacturer: String?, model: String?, hardware: String?, board: String?): GpuGuess {
        val m = (manufacturer ?: "").lowercase()
        val mo = (model ?: "").lowercase()
        val hw = (hardware ?: "").lowercase()
        val bd = (board ?: "").lowercase()
        val all = "$m $mo $hw $bd"
        return when {
            m.contains("qualcomm") || hw.contains("qcom") || mo.startsWith("sm") || mo.startsWith("sdm") ->
                GpuGuess(GpuFamily.ADRENO, true, "Qualcomm SoC")
            all.contains("exynos") || m.contains("samsung") || hw.startsWith("s5e") -> {
                val xclipse = listOf("2200", "2400", "2500").any { mo.contains(it) || hw.contains(it) || bd.contains(it) }
                if (xclipse) GpuGuess(GpuFamily.XCLIPSE, false, "Exynos 2200-class SoC")
                else GpuGuess(GpuFamily.MALI, false, "Exynos SoC")
            }
            all.contains("tensor") || hw.startsWith("gs") || hw.contains("zuma") || bd.startsWith("gs") ->
                GpuGuess(GpuFamily.MALI, false, "Google Tensor SoC")
            m.contains("mediatek") || hw.startsWith("mt") || mo.startsWith("mt") ->
                GpuGuess(GpuFamily.MALI, false, "MediaTek SoC")
            all.contains("kirin") || m.contains("hisilicon") -> GpuGuess(GpuFamily.MALI, false, "HiSilicon SoC")
            else -> GpuGuess(GpuFamily.UNKNOWN, false, "SoC not recognised")
        }
    }
}

class RendererAdvice(
    /** Renderer to test first (one of the available names), or null when nothing suitable is available. */
    val tryFirst: String?,
    val alsoTry: List<String>,
    val notes: List<String>
)

object RkbRendererAdvisor {
    // Names exactly as the renderers register themselves (game/renderer/renderers/*)
    const val KRYPTON = "Krypton Wrapper"
    const val GL4ES = "GL4ES"
    const val ZINK = "Kopper Zink"
    const val FREEDRENO = "Freedreno (Adreno)"
    const val PANFROST = "Panfrost (Mali)"

    /**
     * @param vulkanMinor Vulkan 1.x minor version supported by the device (e.g. 1 for 1.1, 2 for 1.2), null if none/unknown
     * @param available renderer names that exist in this build
     */
    fun advise(gpu: GpuGuess, vulkanMinor: Int?, available: Collection<String>): RendererAdvice {
        val zinkOk = vulkanMinor != null && vulkanMinor >= 2 // the launcher's own threshold for Zink (Vulkan 1.2+)
        val order: List<String> = when (gpu.family) {
            GpuFamily.ADRENO -> listOfNotNull(if (zinkOk) ZINK else null, KRYPTON, FREEDRENO, GL4ES)
            GpuFamily.MALI -> listOfNotNull(KRYPTON, GL4ES, if (zinkOk) ZINK else null, PANFROST)
            GpuFamily.XCLIPSE, GpuFamily.UNKNOWN -> listOfNotNull(KRYPTON, GL4ES, if (zinkOk) ZINK else null)
        }
        val usable = order.filter { it in available }
        val notes = mutableListOf<String>()
        notes += "GPU: ${gpu.family.label} (${if (gpu.confident) "from" else "likely, from"} ${gpu.basis}); " +
            "Vulkan: ${vulkanMinor?.let { "1.$it" } ?: "not reported"}."
        if (!zinkOk) notes += "Kopper Zink needs Vulkan 1.2 or newer, so it is not suggested for this device."
        notes += "GL4ES and Panfrost only support Minecraft up to 1.21.4; Krypton Wrapper, Kopper Zink and Freedreno go further."
        notes += "This is a starting order to TEST, not a measured result. Compare candidates with docs/BENCHMARK_PROCEDURE.md."
        return RendererAdvice(usable.firstOrNull(), usable.drop(1), notes)
    }
}
