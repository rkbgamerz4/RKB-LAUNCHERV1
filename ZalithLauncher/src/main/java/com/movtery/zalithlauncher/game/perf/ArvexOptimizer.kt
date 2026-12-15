package com.movtery.zalithlauncher.game.perf

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.renderer.resolveRendererIdentifier
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.utils.isBiggerVer
import com.movtery.zalithlauncher.game.version.installed.utils.isLowerVer
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.utils.platform.getMaxMemoryForSettings
import org.lwjgl.glfw.CallbackBridge

object ArvexOptimizer {
    @Volatile var session: Session? = null
        private set
    @Volatile var foreground = false

    fun store(version: Version) = ArvexStore(PathManager.DIR_FILES_PRIVATE, version.getVersionPath())

    private fun info(context: Context) = ActivityManager.MemoryInfo().also {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
    }

    fun budget(context: Context): MemoryBudget {
        val memory = info(context)
        return MemoryBudget((memory.totalMem shr 20).toInt(), (memory.availMem shr 20).toInt(),
            (memory.threshold shr 20).toInt(), memory.lowMemory, getMaxMemoryForSettings(context))
    }

    fun renderer(version: Version): String? {
        val minecraft = version.getVersionInfo()?.minecraftVersion ?: return null
        val available = Renderers.getRenderers()
        val selected = version.getRenderer()
        val renderer = if (selected.isEmpty()) available.firstOrNull() ?: return null
            else resolveRendererIdentifier(available, selected) ?: return null
        if (renderer.getMinMCVersion()?.let { minecraft.isLowerVer(it) } == true ||
            renderer.getMaxMCVersion()?.let { minecraft.isBiggerVer(it) } == true) return null
        return renderer.getRendererName()
    }

    fun prepare(context: Context, version: Version?) {
        session = null
        if (version == null) return
        session = runCatching {
            val storage = store(version)
            val plan = storage.current() ?: return
            val name = renderer(version) ?: return
            if (plan.graphics && (!version.isIsolation() || version.getVersionInfo()?.minecraftVersion != "1.21.11")) return
            Session(plan, storage, name)
        }.getOrNull()
    }

    class Session(val plan: ArvexPlan, val storage: ArvexStore, val renderer: String) {
        private val guard = FpsGuard(plan.mode.goal)
        private var readyAt = Long.MAX_VALUE
        private var reported = false
        internal var resolution by mutableStateOf(SessionResolution(plan))
            private set

        fun usePlayerResolution() {
            resolution = resolution.manual()
        }

        val saveSeconds get() = if (guard.reduced) 60 else plan.checkpointSeconds
        val processSeconds get() = when {
            guard.reduced -> 5
            plan.mode == PlayMode.Saver || plan.tier == RamTier.Light -> 4
            else -> 2
        }

        fun line(text: String, event: RkbMilestone?) {
            if (!plan.guard) return
            when {
                event == RkbMilestone.WorldLoadDone -> readyAt = SystemClock.elapsedRealtime() + 30000
                event == RkbMilestone.WorldLoadStart || text.contains("Stopping server") -> readyAt = Long.MAX_VALUE
                event == RkbMilestone.ResourceManagerStart && readyAt != Long.MAX_VALUE -> readyAt = SystemClock.elapsedRealtime() + 30000
            }
        }

        fun sample(context: Context, fps: Int, thermal: Int?) {
            if (!plan.guard) return
            val now = SystemClock.elapsedRealtime()
            val playing = foreground && now >= readyAt && CallbackBridge.isGrabbing()
            if (!guard.sample(now, fps, playing)) return
            runCatching {
                val memory = info(context)
                val frames = RkbFrameStats.read()
                val advice = when {
                    memory.lowMemory || memory.availMem <= memory.threshold -> "Android reported low memory during a sustained drop. Close background apps before relaunching."
                    (thermal ?: 0) >= 3 -> "Severe heat coincided with a sustained drop. Let the phone cool and try Balanced."
                    frames != null && frames.p99Us > 2 * frames.p50Us -> "Uneven frame times in the recorded window. Compare a loaded route with new terrain and check memory pressure."
                    else -> "Sustained low FPS. Compare the same route after loading and check frame times and renderer stages."
                }
                if (!reported) {
                    storage.advise(advice)
                    reported = true
                }
            }
        }
    }
}
