/*
 * Bounded, low-frequency launch phase tracing. Times use System.nanoTime() and share the
 * launcher process with the embedded JVM. Game-log milestones are observed by the session
 * poller, so their timestamps include up to one poll interval of observation delay.
 */
package com.movtery.zalithlauncher.game.launch

import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.utils.file.VerifiedHashCache
import java.io.File

object RkbLaunchTrace {
    class Run(
        val version: String,
        val preLaunchMs: Long,
        val filesChecked: Long,
        val cacheHits: Long,
        val rehashed: Long,
        val hashMs: Long
    )

    private const val MAX_TRACE_BYTES = 512 * 1024L
    private const val MAX_PENDING_EVENTS = 256
    private val lock = Any()
    private val pending = ArrayList<String>()
    @Volatile private var startNanos = 0L
    @Volatile private var versionName = ""
    @Volatile private var runId = 0L

    private fun file() = File(PathManager.DIR_FILES_PRIVATE, "rkb_launch_times.tsv")
    private fun phaseFile() = File(PathManager.DIR_LAUNCHER_LOGS, "rkb_launch_phases.tsv")

    fun begin(version: String) {
        versionName = version
        runId = System.currentTimeMillis()
        VerifiedHashCache.resetStats()
        startNanos = System.nanoTime()
        mark("play_pressed")
        com.movtery.zalithlauncher.game.perf.RkbSessionStats.markPlayPressed()
    }

    /** Record a named boundary; no file work occurs on the render thread. */
    fun mark(stage: String) {
        val start = startNanos
        if (start == 0L) return
        val elapsed = (System.nanoTime() - start).coerceAtLeast(0L) / 1_000_000
        synchronized(lock) {
            if (pending.size < MAX_PENDING_EVENTS) {
                pending += "$runId\t${versionName.replace('\t', ' ')}\t$stage\t$elapsed\n"
            }
        }
    }

    /** Flush buffered boundaries from a launch or session IO coroutine, never from the render thread. */
    fun flushPending() {
        runCatching {
            synchronized(lock) {
                if (pending.isEmpty()) return
                val out = phaseFile()
                out.parentFile?.mkdirs()
                if (out.length() > MAX_TRACE_BYTES) {
                    val previous = File(out.parentFile, out.name + ".1")
                    previous.delete()
                    out.renameTo(previous)
                }
                out.appendText(pending.joinToString(separator = ""))
                pending.clear()
            }
        }
    }

    /** Called immediately before GameLauncher starts environment/JNI/JVM preparation. */
    fun preLaunchDone() {
        val start = startNanos
        if (start == 0L) return
        mark("launcher_checks_done")
        mark("verified_hash_cache_flush_start")
        flushPending()
        VerifiedHashCache.flush()
        mark("verified_hash_cache_flush_done")
        mark("launch_history_write_start")
        runCatching {
            val ms = (System.nanoTime() - start) / 1_000_000
            val line = listOf(
                versionName.replace('\t', ' '), ms,
                VerifiedHashCache.checked.get(), VerifiedHashCache.cacheHits.get(),
                VerifiedHashCache.rehashed.get(), VerifiedHashCache.hashNanos.get() / 1_000_000
            ).joinToString("\t")
            val lines = (if (file().exists()) file().readLines() else emptyList()) + line
            file().writeText(lines.takeLast(20).joinToString("\n") + "\n")
        }
        mark("launch_history_write_done")
        flushPending()
    }

    fun recent(): List<Run> = runCatching {
        if (!file().exists()) return emptyList()
        file().readLines().mapNotNull { l ->
            val p = l.split('\t')
            if (p.size < 6) null else Run(
                p[0], p[1].toLongOrNull() ?: return@mapNotNull null,
                p[2].toLongOrNull() ?: 0, p[3].toLongOrNull() ?: 0,
                p[4].toLongOrNull() ?: 0, p[5].toLongOrNull() ?: 0
            )
        }
    }.getOrDefault(emptyList())

    fun medianPreLaunchMs(runs: List<Run>): Long? {
        if (runs.isEmpty()) return null
        val s = runs.map { it.preLaunchMs }.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    fun clear() {
        runCatching { file().delete() }
    }
}
