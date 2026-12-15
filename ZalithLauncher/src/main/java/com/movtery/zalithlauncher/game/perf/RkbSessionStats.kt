/*
 * RKB LAUNCHER - real, measured session statistics (runs in the game process).
 *
 *  - FPS: the game's own frame counter (CallbackBridge.getCurrentFps()) is sampled once per second.
 *    Seconds with 0 FPS (loading) are ignored. "Low" is the 5th percentile of the per-second values;
 *    a true 1% low needs per-frame timing, which the bridge does not expose.
 *  - Startup / world-load milestones are read from Minecraft's own log text. They are PROXIES and only
 *    the ones listed in [RkbLogMilestones] are used; anything not observed is stored empty and shown as
 *    "not detected". Remote-server joins cannot be detected reliably from the client log, so they are NOT measured.
 *  - The PLAY timestamp is consumed (deleted) when a session starts, so an old value can never be reused.
 *  - State is saved periodically and synchronously from [stop].
 */
package com.movtery.zalithlauncher.game.perf

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.movtery.zalithlauncher.path.PathManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.lwjgl.glfw.CallbackBridge
import java.io.File
import java.io.RandomAccessFile

enum class RkbMilestone { GameMain, SoundReady, WorldLoadStart, WorldLoadDone, DataFixer, ResourceManagerStart, TextureAtlas }

/** Pure log-text matching (unit tested). */
object RkbLogMilestones {
    /** Minecraft's own log format, e.g. "[12:00:01] [Render thread/INFO]: ...". Proves the game JVM is running. */
    private val MINECRAFT_LOG_LINE = Regex("^\\[\\d{2}:\\d{2}:\\d{2}] \\[")

    fun isMinecraftLogLine(line: String): Boolean = MINECRAFT_LOG_LINE.containsMatchIn(line)

    /** Extract Minecraft's own reported DataFixer duration when the log version provides it. */
    fun dataFixerDurationMs(line: String): Long? {
        if (!line.contains("DataFixer", ignoreCase = true) || !line.contains("Bootstrap", ignoreCase = true)) return null
        val value = Regex("(?:took|in)\\s+([0-9][0-9,.]*)\\s*(?:ms|milliseconds)", RegexOption.IGNORE_CASE)
            .find(line)?.groupValues?.getOrNull(1)?.replace(",", "") ?: return null
        return value.toDoubleOrNull()?.toLong()?.takeIf { it >= 0 }
    }

    /**
     * Conservative milestones:
     *  - WorldLoadStart/Done are ONLY the integrated (singleplayer) server: its start line, and the player login line whose
     *    address is a local channel ("[local:..."). A remote server join has no equivalent client-side line, so it is not measured.
     */
    fun match(line: String): RkbMilestone? = when {
        line.contains("DataFixer", ignoreCase = true) && line.contains("Bootstrap", ignoreCase = true) -> RkbMilestone.DataFixer
        line.contains("Reloading ResourceManager") -> RkbMilestone.ResourceManagerStart
        line.contains("Created:") && line.contains("atlas", ignoreCase = true) -> RkbMilestone.TextureAtlas
        line.contains("Setting user:") -> RkbMilestone.GameMain
        line.contains("Sound engine started") || line.contains("OpenAL initialized") -> RkbMilestone.SoundReady
        line.contains("Starting integrated minecraft server version") -> RkbMilestone.WorldLoadStart
        line.contains("logged in with entity id") && line.contains("[local:") -> RkbMilestone.WorldLoadDone
        else -> null
    }

    /** Percentile of [values] (nearest-rank); [p] in 0..100. Returns null for an empty list. */
    fun percentile(values: List<Int>, p: Int): Int? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val rank = Math.ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }

    /** A PLAY timestamp is only trusted when it is recent and not from the future. */
    fun usablePressTime(value: Long?, now: Long): Long? =
        value?.takeIf { it <= now + 5_000 && now - it <= 10 * 60 * 1000 }
}

object RkbSessionStats {
    class Session(
        val id: Long,
        val version: String,
        val profile: String,
        val xmxMb: Int,
        val extraArgs: String,
        val toGameMainMs: Long?,
        val toSoundReadyMs: Long?,
        val lastWorldLoadMs: Long?,
        val avgFps: Int?,
        val lowFps: Int?,
        val maxFps: Int?,
        val fpsSeconds: Int,
        val maxThermal: Int?,
        /** Per-frame timing (null when not measured). */
        val frame: RkbFrameStats.Snapshot? = null,
        /** Average number of CPU cores kept busy by the game process (null when not measured). */
        val cpuCores: Double? = null,
        /** Peak resident memory of the game process in MB (null when not measured). */
        val peakRssMb: Long? = null,
        /** Display refresh rate during the session (null when unknown). */
        val refreshHz: Float? = null,
        val rendererInfo: String? = null,
        val render: RkbRenderStats.Snapshot? = null,
        val diagnostics: String? = null
    ) {
        fun report() = buildString {
            appendLine("ARVEX $id · $version · $profile · display ${refreshHz ?: "n/a"} Hz")
            appendLine("Configured Xmx $xmxMb MiB · optimizer args $extraArgs")
            appendLine(diagnostics ?: "Additional diagnostics unavailable")
            appendLine("Renderer ${rendererInfo ?: "n/a"} · backend ${render?.backendName ?: "n/a"}")
            appendLine("Startup ${toGameMainMs ?: "n/a"} ms · world ${lastWorldLoadMs ?: "n/a"} ms")
            appendLine("Sampled FPS avg $avgFps · peak $maxFps · positive samples $fpsSeconds")
            frame?.let { timing ->
                appendLine("Window ${timing.frames} intervals · FPS ${timing.avgFps} · 1% ${timing.low1Fps} · 0.1% ${timing.low01Fps}")
                appendLine("Frame us median ${timing.p50Us} · P99 ${timing.p99Us} · worst ${timing.maxUs} · >1s gaps excluded ${timing.stalls}")
            }
            appendLine("CPU cores $cpuCores · peak RSS MiB $peakRssMb · peak thermal status $maxThermal")
            val names = listOf("swap total", "EGL swap", "lock", "finish", "post", "VirGL submit")
            render?.stages?.forEachIndexed { index, stage ->
                if (stage.samples > 0) appendLine("${names[index]} wall ns mean ${stage.meanNs} max ${stage.maxNs} n=${stage.samples}")
            }
            append("Session includes loading and menus. Missing metrics unavailable. GPU execution and GC pauses unmeasured.")
        }
    }

    /** Mutable state of the running session; every access is synchronized on the instance. */
    private class Live(val id: Long, val pressedAt: Long?, val refreshHz: Float?) {
        var cpuSum = 0.0
        var cpuSamples = 0
        var peakRssKb = 0L
        var gameMain: Long? = null
        var soundReady: Long? = null
        var worldStartAt: Long? = null
        var lastWorldLoad: Long? = null
        var maxThermal: Int? = null
        val fps = RkbFpsHistogram()
        @Volatile var frame: RkbFrameStats.Snapshot? = null
        @Volatile var render: RkbRenderStats.Snapshot? = null
        var rendererInfo: String? = null
        var heapBytes: Long? = null
        var selectedPlugin: String? = null
    }

    private val fileLock = Any()
    @Volatile private var job: Job? = null
    @Volatile private var live: Live? = null
    @Volatile private var context: Context? = null

    // launch info (set by the launcher before the JVM starts)
    @Volatile private var version = ""
    @Volatile private var profile = RkbPerfProfile.Balanced.id
    @Volatile private var xmxMb = 0
    @Volatile private var extraArgs = ""

    private fun dir() = PathManager.DIR_FILES_PRIVATE
    private fun statsFile() = File(dir(), "rkb_sessions.tsv")
    private fun pressFile() = File(dir(), "rkb_launch_press.txt")

    /** Called when PLAY is pressed (launcher side). */
    fun markPlayPressed() {
        runCatching { pressFile().writeText(System.currentTimeMillis().toString()) }
    }

    /** Reads the PLAY timestamp once and deletes it, so it can never affect a later measurement. */
    private fun takePressTime(now: Long): Long? {
        val raw = runCatching { pressFile().takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull() }.getOrNull()
        runCatching { pressFile().delete() }
        return RkbLogMilestones.usablePressTime(raw, now)
    }

    fun noteRendererPlugin(packageName: String, versionName: String?) {
        val session = live ?: return
        val version = versionName?.filterNot { it.isISOControl() }?.take(80)
        synchronized(session) { session.selectedPlugin = "$packageName ${version ?: "n/a"}" }
    }

    /** Called with the final JVM decisions, right before the JVM is created. */
    fun noteLaunch(versionName: String, profileId: String, xmx: Int, added: List<String>) {
        version = versionName; profile = profileId; xmxMb = xmx; extraArgs = added.joinToString(" ")
    }

    /** Never throws: a failure here must not affect the game. */
    fun start(appContext: Context, logFile: File) {
        runCatching {
            stop()
            // The launcher and game share one process, so the native frame recorder survives
            // between VMActivity instances. Clear its ring before this session can render;
            // otherwise a short session can report frames from the previous game run.
            RkbFrameStats.reset()
            RkbRenderStats.reset()
            context = appContext.applicationContext
            noteLaunch("", RkbPerfProfile.Balanced.id, 0, emptyList())
            val now = System.currentTimeMillis()
            val l = Live(now, takePressTime(now), RkbDeviceProbe.refreshRateHz(appContext))
            live = l
            save(l) // an early record exists even if the game dies right away
            val optimizer = ArvexOptimizer.session
            job = CoroutineScope(Dispatchers.IO).launch { sampleLoop(l, logFile, optimizer) }
        }
    }

    private suspend fun sampleLoop(l: Live, logFile: File, optimizer: ArvexOptimizer.Session?) {
        var offset = 0L
        var lastFpsSample = 0L
        var lastProcessSample = 0L
        var thermal: Int? = null
        val started = android.os.SystemClock.elapsedRealtime()
        var lastSave = System.currentTimeMillis()
        var minecraftSeen = false
        val partial = StringBuilder()
        var buffer = ByteArray(4096)
        val sampler = RkbProcSampler()
        try {
            // Flush launcher-side boundaries once, then only when new Minecraft log bytes arrive.
            com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.flushPending()
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                val now = System.currentTimeMillis()
                var receivedLogBytes = false
                runCatching {
                    val length = logFile.length()
                    if (length > offset) {
                        RandomAccessFile(logFile, "r").use { raf ->
                            raf.seek(offset)
                            val count = (length - offset).coerceAtMost(256 * 1024).toInt()
                            if (count > buffer.size) buffer = ByteArray(count)
                            val n = raf.read(buffer, 0, count)
                            if (n > 0) {
                                receivedLogBytes = true
                                offset += n
                                partial.append(String(buffer, 0, n, Charsets.UTF_8))
                            }
                        }
                        var lineStart = 0
                        while (true) {
                            val newline = partial.indexOf("\n", lineStart)
                            if (newline < 0) break
                            val line = partial.substring(lineStart, newline)
                            lineStart = newline + 1
                            if (!minecraftSeen && RkbLogMilestones.isMinecraftLogLine(line)) {
                                minecraftSeen = true
                                com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("first_minecraft_log_observed")
                                // The JVM accepted its options and Minecraft is logging: the profile launch worked.
                                RkbPerfGuard.clearPending(dir())
                            }
                            handleLine(l, line, now, optimizer)
                        }
                        partial.delete(0, lineStart)
                    }
                }
                if (receivedLogBytes) com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.flushPending()
                if (now - lastFpsSample >= 1000) {
                    lastFpsSample = now
                    val f = runCatching { CallbackBridge.getCurrentFps() }.getOrDefault(0)
                    val proc = if (now - lastProcessSample >= (optimizer?.processSeconds ?: 2) * 1000L) {
                        lastProcessSample = now
                        sampler.sample(now)
                    } else null
                    if (proc != null) thermal = thermalNow()
                    runCatching { context?.let { optimizer?.sample(it, f, thermal) } }
                    synchronized(l) {
                        l.fps.add(f)
                        l.maxThermal = maxOfNullable(l.maxThermal, thermal)
                        proc?.coresBusy?.let { l.cpuSum += it; l.cpuSamples++ }
                        proc?.rssKb?.let { if (it > l.peakRssKb) l.peakRssKb = it }
                    }
                }
                if (now - lastSave >= (optimizer?.saveSeconds ?: 20) * 1000L) {
                    lastSave = now
                    RkbFrameStats.read()?.let { l.frame = it }
                    RkbRenderStats.read()?.let { l.render = it }
                    save(l)
                }
                // faster polling only while startup milestones are still pending
                val starting = synchronized(l) { l.soundReady } == null &&
                    android.os.SystemClock.elapsedRealtime() - started < 90000
                delay(when {
                    starting -> 250L
                    !ArvexOptimizer.foreground -> 3000L
                    else -> 1000L
                })
            }
        } finally {
            if (live === l) save(l)
        }
    }

    private fun handleLine(l: Live, line: String, now: Long, optimizer: ArvexOptimizer.Session?) {
        if (line.startsWith("ARVEX_HEAP_BYTES ")) {
            synchronized(l) { l.heapBytes = line.substringAfter(' ').trim().toLongOrNull() }
            return
        }
        if (line.startsWith("RKB_RENDERER_INFO ")) {
            synchronized(l) { l.rendererInfo = line.removePrefix("RKB_RENDERER_INFO ").replace('\t', ' ') }
        }
        val m = RkbLogMilestones.match(line)
        optimizer?.line(line, m)
        if (m == null) return
        when (m) {
            RkbMilestone.GameMain -> com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("minecraft_setting_user_log_observed")
            RkbMilestone.SoundReady -> com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("sound_ready_log_observed")
            RkbMilestone.WorldLoadStart -> com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("world_load_start_log_observed")
            RkbMilestone.WorldLoadDone -> com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("local_player_login_log_observed")
            RkbMilestone.DataFixer -> {
                com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("datafixer_bootstrap_log_observed")
                RkbLogMilestones.dataFixerDurationMs(line)?.let {
                    com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("datafixer_reported_duration_ms_$it")
                }
            }
            RkbMilestone.ResourceManagerStart -> com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("resource_manager_reload_start_log_observed")
            RkbMilestone.TextureAtlas -> com.movtery.zalithlauncher.game.launch.RkbLaunchTrace.mark("texture_atlas_created_log_observed")
        }
        synchronized(l) {
            val pressed = l.pressedAt
            when (m) {
                RkbMilestone.GameMain -> if (l.gameMain == null && pressed != null) l.gameMain = now - pressed
                RkbMilestone.SoundReady -> if (l.soundReady == null && pressed != null) l.soundReady = now - pressed
                RkbMilestone.WorldLoadStart -> l.worldStartAt = now
                RkbMilestone.WorldLoadDone -> l.worldStartAt?.let { l.lastWorldLoad = now - it; l.worldStartAt = null }
                RkbMilestone.DataFixer, RkbMilestone.ResourceManagerStart, RkbMilestone.TextureAtlas -> Unit
            }
        }
    }

    /** Saves synchronously (so the last values are on disk before the process goes away), then stops sampling. */
    fun stop() {
        val l = live
        val j = job
        job = null
        live = null
        if (l != null) {
            RkbFrameStats.read()?.let { l.frame = it }
            RkbRenderStats.read()?.let { l.render = it }
            save(l)
        }
        j?.cancel()
    }

    private fun maxOfNullable(a: Int?, b: Int?): Int? = when {
        a == null -> b
        b == null -> a
        else -> maxOf(a, b)
    }

    private fun thermalNow(): Int? {
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching {
            (context?.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus
        }.getOrNull()
    }

    private fun save(l: Live) {
        val line = synchronized(l) {
            val frame = l.frame
            val stages = l.render?.stages.orEmpty()
            val diagnostic = "Game max heap bytes ${l.heapBytes ?: "n/a"} · bridge ${CallbackBridge.windowWidth}x${CallbackBridge.windowHeight} · " +
                "min positive FPS ${l.fps.percentile(0) ?: "n/a"} · interval window us ${frame?.windowUs ?: "n/a"} · " +
                "time below 100/90/70 FPS (us) ${frame?.below100Us ?: "n/a"}/${frame?.below90Us ?: "n/a"}/${frame?.below70Us ?: "n/a"} · " +
                "frames >33 ms ${frame?.over33 ?: "n/a"} · >50 ms ${frame?.hitches ?: "n/a"} · selected plugin ${l.selectedPlugin ?: "n/a"}"
            listOf(
                l.id, version.replace('\t', ' '), profile, xmxMb, extraArgs.replace('\t', ' '),
                l.gameMain ?: "", l.soundReady ?: "", l.lastWorldLoad ?: "",
                l.fps.average() ?: "",
                l.fps.percentile(5) ?: "",
                l.fps.maximum() ?: "", l.fps.size, l.maxThermal ?: "",
                // columns 13..22: per-frame timing (empty when not measured)
                l.frame?.frames ?: "", l.frame?.avgFps ?: "", l.frame?.low1Fps ?: "", l.frame?.low01Fps ?: "",
                l.frame?.p50Us ?: "", l.frame?.p99Us ?: "", l.frame?.p999Us ?: "", l.frame?.maxUs ?: "", l.frame?.hitches ?: "", l.frame?.stalls ?: "",
                // columns 23..25: CPU cores busy x100, peak RSS MB, refresh rate x10 (empty when not measured)
                if (l.cpuSamples == 0) "" else Math.round(l.cpuSum / l.cpuSamples * 100),
                if (l.peakRssKb == 0L) "" else l.peakRssKb / 1024,
                l.refreshHz?.let { Math.round(it * 10) } ?: "",
                l.rendererInfo ?: "", l.render?.backendName ?: "", l.render?.sampledFrames ?: "",
                *Array<Any>(18) { index ->
                    val stage = stages.getOrNull(index / 3)
                    when (index % 3) {
                        0 -> stage?.samples
                        1 -> stage?.meanNs
                        else -> stage?.maxNs
                    } ?: ""
                }, diagnostic
            ).joinToString("\t")
        }
        synchronized(fileLock) {
            runCatching {
                val f = statsFile()
                val kept = (if (f.exists()) f.readLines() else emptyList()).filter { !it.startsWith("${l.id}\t") }
                val text = (kept + line).takeLast(30).joinToString("\n") + "\n"
                // atomic replace: a crash in the middle of the write can never leave a half-written file
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            }
        }
    }

    fun recent(): List<Session> = synchronized(fileLock) {
        runCatching {
            val f = statsFile()
            if (!f.exists()) return emptyList()
            f.readLines().mapNotNull { l ->
                val p = l.split('\t')
                if (p.size < 13) return@mapNotNull null
                Session(
                    id = p[0].toLongOrNull() ?: return@mapNotNull null,
                    version = p[1], profile = p[2], xmxMb = p[3].toIntOrNull() ?: 0, extraArgs = p[4],
                    toGameMainMs = p[5].toLongOrNull(), toSoundReadyMs = p[6].toLongOrNull(), lastWorldLoadMs = p[7].toLongOrNull(),
                    avgFps = p[8].toIntOrNull(), lowFps = p[9].toIntOrNull(), maxFps = p[10].toIntOrNull(),
                    fpsSeconds = p[11].toIntOrNull() ?: 0, maxThermal = p[12].toIntOrNull(),
                    frame = parseFrame(p),
                    cpuCores = p.getOrNull(23)?.toLongOrNull()?.let { it / 100.0 },
                    peakRssMb = p.getOrNull(24)?.toLongOrNull(),
                    refreshHz = p.getOrNull(25)?.toLongOrNull()?.let { it / 10f },
                    rendererInfo = p.getOrNull(26)?.takeIf { it.isNotBlank() },
                    render = parseRender(p), diagnostics = p.getOrNull(47)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun parseRender(p: List<String>): RkbRenderStats.Snapshot? {
        if (p.size < 47) return null
        return RkbRenderStats.parseColumns(p.subList(27, 47))
    }

    /** Columns 13..22 (older files simply do not have them). */
    private fun parseFrame(p: List<String>): RkbFrameStats.Snapshot? {
        if (p.size < 23) return null
        val frames = p[13].toLongOrNull() ?: return null
        return RkbFrameStats.Snapshot(
            frames = frames,
            avgFps = p[14].toIntOrNull() ?: return null,
            low1Fps = p[15].toIntOrNull() ?: return null,
            low01Fps = p[16].toIntOrNull() ?: return null,
            p50Us = p[17].toLongOrNull() ?: return null,
            p99Us = p[18].toLongOrNull() ?: return null,
            p999Us = p[19].toLongOrNull() ?: return null,
            maxUs = p[20].toLongOrNull() ?: return null,
            hitches = p[21].toLongOrNull() ?: return null,
            stalls = p[22].toLongOrNull() ?: return null
        )
    }

    fun clear() { synchronized(fileLock) { runCatching { statsFile().delete() } } }
}
