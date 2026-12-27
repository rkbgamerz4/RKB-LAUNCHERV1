package com.movtery.zalithlauncher.game.perf

import com.movtery.zalithlauncher.setting.unit.getOrMin
import android.app.ActivityManager
import android.content.Context
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.setting.enums.ResolutionRule
import com.movtery.zalithlauncher.utils.platform.getMaxMemoryForSettings

/** The preset in force and the heap it gets on this device. */
data class ActivePreset(val preset: DevicePreset, val heapMb: Int)

/** Saves, restores and resolves device presets. Changes take effect at the next game start. */
object DevicePresetStore {

    fun heapFor(context: Context, preset: DevicePreset): Int? =
        preset.heapMb((memory(context).totalMem / 1048576L).toInt(), getMaxMemoryForSettings(context))

    fun active(context: Context): ActivePreset? {
        val preset = DevicePreset.fromKey(AllSettings.perfPreset.getValue()) ?: return null
        val heap = heapFor(context, preset) ?: return null
        return ActivePreset(preset, heap)
    }

    /** Why an active preset must not start the game right now, or null if it may. */
    fun launchBlocker(context: Context): String? {
        val preset = DevicePreset.fromKey(AllSettings.perfPreset.getValue()) ?: return null
        return when {
            memory(context).lowMemory -> "Android reports low memory. Close other apps and press Play again, " +
                    "or change the memory slider to turn the ${preset.badge} preset off."
            heapFor(context, preset) == null -> "The ${preset.badge} preset is not safe on this device. " +
                    "Change the memory slider to turn it off."
            else -> null
        }
    }

    /** Turns the preset off and leaves the current settings as they are. */
    fun deactivate() {
        if (AllSettings.perfPreset.getValue().isNotEmpty()) AllSettings.perfPreset.save("")
    }

    fun apply(context: Context, preset: DevicePreset): String {
        if (isGameRunning(context)) return "Close Minecraft before applying a preset."
        val memory = memory(context)
        if (memory.lowMemory) return "Not applied: Android reports low memory. Close other apps and try again."
        val heap = heapFor(context, preset)
            ?: return "Not applied: this device cannot safely give this preset enough memory."

        if (AllSettings.perfPreset.getValue().isEmpty()) {
            AllSettings.perfPresetBackup.save(
                PresetBackup(
                    AllSettings.ramAllocation.getOrMin(),
                    AllSettings.resolutionRule.getValue().name,
                    AllSettings.resolutionRatio.getValue(),
                    AllSettings.vsyncInZink.getValue(),
                    AllSettings.useSurfaceView.getValue()
                ).encode()
            )
        }
        AllSettings.ramAllocation.save(heap)
        AllSettings.resolutionRule.save(ResolutionRule.PERCENTAGE)
        AllSettings.resolutionRatio.save(preset.resolution)
        AllSettings.vsyncInZink.save(preset.vsync)
        AllSettings.useSurfaceView.save(preset.alternateSurface)
        AllSettings.perfPreset.save(preset.key)

        val free = (memory.availMem / 1048576L).toInt()
        return "${preset.badge} preset applied: $heap MB RAM for all instances." +
                if (heap > free) " Only $free MB is free right now, so close other apps before playing." else ""
    }

    fun restore(context: Context): String {
        if (isGameRunning(context)) return "Close Minecraft before restoring."
        val backup = PresetBackup.decode(AllSettings.perfPresetBackup.getValue())
            ?: return "No previous settings were saved."
        AllSettings.ramAllocation.save(backup.ramMb.coerceAtMost(getMaxMemoryForSettings(context)))
        AllSettings.resolutionRule.save(
            ResolutionRule.entries.firstOrNull { it.name == backup.resolutionRule } ?: ResolutionRule.PERCENTAGE
        )
        AllSettings.resolutionRatio.save(backup.resolution)
        AllSettings.vsyncInZink.save(backup.vsync)
        AllSettings.useSurfaceView.save(backup.surfaceView)
        AllSettings.perfPreset.save("")
        AllSettings.perfPresetBackup.save("")
        return "Previous settings restored."
    }

    private fun memory(context: Context) = ActivityManager.MemoryInfo().also {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
    }

    private fun isGameRunning(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return manager.runningAppProcesses.orEmpty().any { it.processName == "${context.packageName}:game" }
    }
}
