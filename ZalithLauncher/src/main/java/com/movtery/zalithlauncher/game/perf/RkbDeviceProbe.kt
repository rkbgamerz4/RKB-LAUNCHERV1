package com.movtery.zalithlauncher.game.perf

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display

/** Cheap, permission-free device facts for recommendations and statistics. Every call is safe to fail (returns null). */
object RkbDeviceProbe {
    fun refreshRateHz(context: Context): Float? = runCatching {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
    }.getOrNull()

    /** Vulkan 1.x minor version from the hardware feature flags (0 = Vulkan 1.0, null = Vulkan not reported). */
    fun vulkanMinor(context: Context): Int? = runCatching {
        val pm = context.packageManager
        val feature = PackageManager.FEATURE_VULKAN_HARDWARE_VERSION
        when {
            pm.hasSystemFeature(feature, 0x00403000) -> 3
            pm.hasSystemFeature(feature, 0x00402000) -> 2
            pm.hasSystemFeature(feature, 0x00401000) -> 1
            pm.hasSystemFeature(feature) -> 0
            else -> null
        }
    }.getOrNull()

    fun gpuGuess(): GpuGuess {
        val manufacturer = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else null
        val model = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null
        return RkbGpuGuess.fromSoc(manufacturer, model, Build.HARDWARE, Build.BOARD)
    }
}
