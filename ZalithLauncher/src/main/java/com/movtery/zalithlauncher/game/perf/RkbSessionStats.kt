/*
 * RKB LAUNCHER - real, measured session statistics (runs in the game process).
 *
 *  - FPS: the game's own frame counter (CallbackBridge.getCurrentFps()) is sampled once per second.
 *    Seconds with 0 FPS (loading) are ignored. "Low" is the 5th percentile of the per-second values;
 *    a true 1% low needs per-frame timing, which the bridge does not expose.
 *  - Startup / world-load milestones are read from Minecraft's own log text. They are PROXIES and only
 *    the ones listed in [RkbLogMilestones] are used; anything not observed is stored empty and shown as
 *    "not detected". Remote-server joins cannot be detected reliably from the client log, so they are NOT measured.
 *  - Phase boundaries are kept separate so launcher work is never confused with Minecraft work:
 *      PLAY -> JVM start   = launcher pre-launch work, written right before the native JVM call
 *      JVM start -> sound  = Minecraft class loading / resource reload (main-menu proxy)
 *      first presented frame / first frame after the sound engine = render-verified startup boundary
 *      world start -> generated -> joined = the world load itself
 *      PLAY -> joined      = total
 *    The startup boundary is read from the native swap counter, never from a log line: a log message only
 *    proves that some code ran, not that the title screen reached the screen.
 *  - The PLAY and JVM timestamps are consumed (deleted) as soon as they are read, and a JVM timestamp left over
 *    from a failed launch is deleted at session start, so an old value can never be reused.
 *  - State is saved every 5 s, atomically (temp file + rename), and synchronously from [stop].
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

enum class RkbMilestone { GameMain, SoundReady, WorldLoadStart, WorldGenDone, WorldLoadDone }

/** Pure log-text matching (unit tested). */
object RkbLogMilestones {
    /** Minecraft's own log format, e.g. "[12:00:01] [Render thread/INFO]: ...". Proves the game JVM is running. */
    private val MINECRAFT_LOG_LINE = Regex("^\\[\\d{2}:\\d{2}:\\d{2}] \\[")

    fun isMinecraftLogLine(line: String): Boolean = MINECRAFT_LOG_LINE.containsMatchIn(line)

    /**
     * Conservative milestones:
     *  - WorldLoadStart/GenDone/Done are ONLY the integrated (singleplayer) server: its start line, the
     *    "[Server thread/INFO]: Done (" line once world generation finished, and the player login line whose
     *    address is a local channel ("[local:..."). A remote server join has no equivalent client-side line,
     *    so it is not measured.
     */
    fun match(line: String): RkbMilestone? = when {
        line.contains("Setting user:") -> RkbMilestone.GameMain
        line.contains("Sound engine started") || line.contains("OpenAL initialized") -> RkbMilestone.SoundReady
        line.contains("Starting integrated minecraft server version") -> RkbMilestone.WorldLoadStart
        // 1.13+ logs put a logger segment between the thread and the message
        // ("[Server thread/INFO] [minecraft/MinecraftServer]: Done (12.3s)! ..."), older ones do not.
        line.contains("[Server thread/INFO]") && line.contains("Done (") && line.contains("! For help") ->
            RkbMilestone.WorldGenDone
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
        /** PLAY -> native JVM start: all launcher-side pre-launch work (null when not measured). */
        val playToJvmMs: Long? = null,
        /** JVM start -> sound engine started: Minecraft startup proxy (null when not measured). */
        val jvmToMenuMs: Long? = null,
        /** Integrated server start -> world generated ("[Server thread/INFO]: Done ("). */
        val worldGenMs: Long? = null,
        /** World generated -> local player joined (client terrain load happens after this). */
        val worldJoinMs: Long? = null,
        /** PLAY -> local player joined: total time to a playable singleplayer world. */
        val totalToWorldMs: Long? = null,
        /** PLAY -> first frame actually presented by the renderer (null when not measured). */
        val playToFirstFrameMs: Long? = null,
        /** JVM start -> first presented frame: Minecraft's own startup (null when not measured). */
        val jvmToFirstFrameMs: Long? = null,
        /** PLAY -> first frame presented at/after the sound-engine milestone (main-menu proxy). */
        val playToMenuFrameMs: Long? = null
    )

    /** Mutable state of the running session; every access is synchronized on the instance. */
    private class Live(val id: Long, val pressedAt: Long?, val refreshHz: Float?) {
        var cpuSum = 0.0
        var cpuSamples = 0
        var peakRssKb = 0L
        var gameMain: Long? = null
        var soundReady: Long? = null
        var jvmStartedAt: Long? = null
        var playToJvm: Long? = null
        var jvmToMenu: Long? = null
        var worldStartAt: Long? = null
        var genDoneAt: Long? = null
        var worldGen: Long? = null
        var worldJoin: Long? = null
        var totalToWorld: Long? = null
        var lastWorldLoad: Long? = null
        var maxThermal: Int? = null
        /** Frame counter value when the session started; frames at or below it are stale. */
        var baselineFrames = 0L
        var firstFrameAt: Long? = null
        var menuFrameAt: Long? = null
        var playToFirstFrame: Long? = null
        var jvmToFirstFrame: Long? = null
        var playToMenuFrame: Long? = null
        val fps = ArrayList<Int>()
        @Volatile var frame: RkbFrameStats.Snapshot? = null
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
    private fun jvmStartFile() = File(dir(), "rkb_jvm_start.txt")

    /** Called when PLAY is pressed (launcher side). */
    fun markPlayPressed() {
        runCatching { pressFile().writeText(System.currentTimeMillis().toString()) }
    }

    /**
     * Called immediately before the native JVM is created (launcher side), so the boundary between
     * launcher work and Minecraft work is exact instead of guessed.
     */
    fun markJvmStart() {
        runCatching { jvmStartFile().writeText(System.currentTimeMillis().toString()) }
    }

    /** Reads and deletes the JVM timestamp so it can never be attached to a later session. */
    private fun takeJvmStartTime(now: Long): Long? {
        val raw = runCatching { jvmStartFile().takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull() }.getOrNull()
        runCatching { jvmStartFile().delete() }
        return RkbLogMilestones.usablePressTime(raw, now)
    }

    /** Reads the PLAY timestamp once and deletes it, so it can never affect a later measurement. */
    private fun takePressTime(now: Long): Long? {
        val raw = runCatching { pressFile().takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull() }.getOrNull()
        runCatching { pressFile().delete() }
        return RkbLogMilestones.usablePressTime(raw, now)
    }

    /** Called with the final JVM decisions, right before the JVM is created. */
    fun noteLaunch(versionName: String, profileId: String, xmx: Int, added: List<String>) {
        version = versionName; profile = profileId; xmxMb = xmx; extraArgs = added.joinToString(" ")
    }

    /** Never throws: a failure here must not affect the game. */
    fun start(appContext: Context, logFile: File) {
        runCatching {
            stop()
            // A timestamp left over from a launch that never reached the JVM must not be reused.
            runCatching { jvmStartFile().delete() }
            context = appContext.applicationContext
            val now = System.currentTimeMillis()
            val l = Live(now, takePressTime(now), RkbDeviceProbe.refreshRateHz(appContext))
            // Start the frame counter from zero (when the native lib is already loaded) and remember the
            // current value, so a stale count from a previous launch in the same process cannot fake a frame.
            RkbFrameStats.reset()
            synchronized(l) { l.baselineFrames = RkbFrameStats.frameCount() }
            live = l
            save(l) // an early record exists even if the game dies right away
            job = CoroutineScope(Dispatchers.IO).launch { sampleLoop(l, logFile) }
        }
    }

    private suspend fun sampleLoop(l: Live, logFile: File) {
        var offset = 0L
        var lastFpsSample = 0L
        var lastSave = System.currentTimeMillis()
        var minecraftSeen = false
        val partial = StringBuilder()
        val sampler = RkbProcSampler()
        try {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                val now = System.currentTimeMillis()
                runCatching {
                    if (logFile.exists() && logFile.length() > offset) {
                        RandomAccessFile(logFile, "r").use { raf ->
                            raf.seek(offset)
                            val buf = ByteArray((logFile.length() - offset).coerceAtMost(256 * 1024).toInt())
                            val n = raf.read(buf)
                            if (n > 0) {
                                offset += n
                                partial.append(String(buf, 0, n, Charsets.UTF_8))
                            }
                        }
                        var nl = partial.indexOf("\n")
                        while (nl >= 0) {
                            val line = partial.substring(0, nl)
                            partial.delete(0, nl + 1)
                            if (!minecraftSeen && RkbLogMilestones.isMinecraftLogLine(line)) {
                                minecraftSeen = true
                                // The JVM accepted its options and Minecraft is logging: the profile launch worked.
                                RkbPerfGuard.clearPending(dir())
                                // PLAY -> JVM start is launcher work; everything after it is Minecraft's.
                                synchronized(l) {
                                    val jvmStart = takeJvmStartTime(now)
                                    l.jvmStartedAt = jvmStart
                                    if (jvmStart != null && l.pressedAt != null) {
                                        l.playToJvm = (jvmStart - l.pressedAt).coerceAtLeast(0)
                                    }
                                }
                            }
                            handleLine(l, line, now)
                            nl = partial.indexOf("\n")
                        }
                    }
                }
                if (now - lastFpsSample >= 1000) {
                    lastFpsSample = now
                    val f = runCatching { CallbackBridge.getCurrentFps() }.getOrDefault(0)
                    val proc = sampler.sample(now)
                    synchronized(l) {
                        if (f > 0) l.fps += f
                        l.maxThermal = maxOfNullable(l.maxThermal, thermalNow())
                        proc.coresBusy?.let { l.cpuSum += it; l.cpuSamples++ }
                        proc.rssKb?.let { if (it > l.peakRssKb) l.peakRssKb = it }
                    }
                }
                // Render-verified startup boundary: a swap counter above the session baseline proves the
                // renderer actually presented a frame - a log line only proves that some code ran.
                val frames = RkbFrameStats.frameCount()
                if (frames > 0) {
                    synchronized(l) {
                        if (frames > l.baselineFrames) {
                            val at = System.currentTimeMillis()
                            if (l.firstFrameAt == null) {
                                l.firstFrameAt = at
                                l.pressedAt?.let { l.playToFirstFrame = (at - it).coerceAtLeast(0) }
                            }
                            // JVM start is only known once Minecraft logs its first line; compute if it was later.
                            if (l.jvmToFirstFrame == null) {
                                l.jvmStartedAt?.let { l.jvmToFirstFrame = ((l.firstFrameAt ?: at) - it).coerceAtLeast(0) }
                            }
                            // Main-menu frame: the first presented frame at or after the sound-engine milestone.
                            if (l.menuFrameAt == null && l.soundReady != null) {
                                l.menuFrameAt = at
                                l.pressedAt?.let { l.playToMenuFrame = (at - it).coerceAtLeast(0) }
                            }
                        }
                    }
                }
                if (now - lastSave >= 5_000) {
                    lastSave = now
                    RkbFrameStats.read()?.let { l.frame = it } // sorts <= 32768 numbers, off the render thread
                    save(l)
                }
                // faster polling only while startup milestones are still pending
                delay(if (synchronized(l) { l.soundReady == null || l.menuFrameAt == null }) 250L else 1000L)
            }
        } finally {
            save(l) // runs when the job is cancelled too
        }
    }

    private fun handleLine(l: Live, line: String, now: Long) {
        val m = RkbLogMilestones.match(line) ?: return
        synchronized(l) {
            val pressed = l.pressedAt
            val jvmStart = l.jvmStartedAt
            when (m) {
                RkbMilestone.GameMain -> if (l.gameMain == null && pressed != null) l.gameMain = now - pressed
                RkbMilestone.SoundReady -> {
                    if (l.soundReady == null && pressed != null) l.soundReady = now - pressed
                    if (l.jvmToMenu == null && jvmStart != null) l.jvmToMenu = (now - jvmStart).coerceAtLeast(0)
                }
                RkbMilestone.WorldLoadStart -> {
                    l.worldStartAt = now
                    l.genDoneAt = null
                    l.worldGen = null
                    l.worldJoin = null
                }
                RkbMilestone.WorldGenDone -> l.worldStartAt?.let { start ->
                    l.genDoneAt = now
                    l.worldGen = now - start
                }
                RkbMilestone.WorldLoadDone -> l.worldStartAt?.let { start ->
                    l.lastWorldLoad = now - start
                    l.worldJoin = l.genDoneAt?.let { (now - it).coerceAtLeast(0) }
                    if (pressed != null) l.totalToWorld = now - pressed
                    l.worldStartAt = null
                }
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
            listOf(
                l.id, version.replace('\t', ' '), profile, xmxMb, extraArgs.replace('\t', ' '),
                l.gameMain ?: "", l.soundReady ?: "", l.lastWorldLoad ?: "",
                if (l.fps.isEmpty()) "" else l.fps.average().toInt(),
                RkbLogMilestones.percentile(l.fps, 5) ?: "",
                l.fps.maxOrNull() ?: "", l.fps.size, l.maxThermal ?: "",
                // columns 13..22: per-frame timing (empty when not measured)
                l.frame?.frames ?: "", l.frame?.avgFps ?: "", l.frame?.low1Fps ?: "", l.frame?.low01Fps ?: "",
                l.frame?.p50Us ?: "", l.frame?.p99Us ?: "", l.frame?.p999Us ?: "", l.frame?.maxUs ?: "", l.frame?.hitches ?: "", l.frame?.stalls ?: "",
                // columns 23..25: CPU cores busy x100, peak RSS MB, refresh rate x10 (empty when not measured)
                if (l.cpuSamples == 0) "" else Math.round(l.cpuSum / l.cpuSamples * 100),
                if (l.peakRssKb == 0L) "" else l.peakRssKb / 1024,
                l.refreshHz?.let { Math.round(it * 10) } ?: "",
                // columns 26..30: phase boundaries (empty when not measured)
                l.playToJvm ?: "", l.jvmToMenu ?: "", l.worldGen ?: "", l.worldJoin ?: "", l.totalToWorld ?: "",
                // columns 31..33: render-verified startup boundaries (empty when not measured)
                l.playToFirstFrame ?: "", l.jvmToFirstFrame ?: "", l.playToMenuFrame ?: ""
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
                    // columns 26..30; older files simply do not have them
                    playToJvmMs = p.getOrNull(26)?.toLongOrNull(),
                    jvmToMenuMs = p.getOrNull(27)?.toLongOrNull(),
                    worldGenMs = p.getOrNull(28)?.toLongOrNull(),
                    worldJoinMs = p.getOrNull(29)?.toLongOrNull(),
                    totalToWorldMs = p.getOrNull(30)?.toLongOrNull(),
                    // columns 31..33; older files simply do not have them
                    playToFirstFrameMs = p.getOrNull(31)?.toLongOrNull(),
                    jvmToFirstFrameMs = p.getOrNull(32)?.toLongOrNull(),
                    playToMenuFrameMs = p.getOrNull(33)?.toLongOrNull()
                )
            }
        }.getOrDefault(emptyList())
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
