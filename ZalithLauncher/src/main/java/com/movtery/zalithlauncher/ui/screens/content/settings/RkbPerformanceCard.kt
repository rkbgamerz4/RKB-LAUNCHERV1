/*
 * RKB LAUNCHER - launch speed controls and honest timing. GPLv3.
 */
package com.movtery.zalithlauncher.ui.screens.content.settings

import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.perf.RkbRendererAdvisor
import com.movtery.zalithlauncher.game.perf.RkbDeviceProbe
import com.movtery.zalithlauncher.game.perf.RkbSessionStats
import com.movtery.zalithlauncher.game.perf.RkbPerfProfile
import com.movtery.zalithlauncher.game.perf.RkbPerf
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.game.launch.RkbLaunchTrace
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.ui.components.TitleAndSummary

@Composable
fun RkbPerformanceCard(modifier: Modifier = Modifier) {
    val fast = AllSettings.rkbFastVerify.state
    var refresh by remember { mutableIntStateOf(0) }
    val runs = remember(refresh) { RkbLaunchTrace.recent() }
    val last = runs.lastOrNull()
    val median = RkbLaunchTrace.medianPreLaunchMs(runs.takeLast(5))

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RkbProfileSection()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TitleAndSummary(
                    modifier = Modifier.weight(1f),
                    title = "Fast file verification",
                    summary = "Do not re-hash game files that are unchanged since their last successful check (size and modified time). Turn off to always re-hash everything."
                )
                Switch(checked = fast, onCheckedChange = { AllSettings.rkbFastVerify.save(it) })
            }
            Text(
                text = if (last == null) {
                    "No launch recorded yet. After pressing PLAY, the time spent in the launcher before the game process starts is shown here."
                } else {
                    "Last PLAY, launcher side only: " + last.preLaunchMs + " ms (median of last " +
                        runs.takeLast(5).size + ": " + median + " ms). Files checked " + last.filesChecked +
                        ", skipped " + last.cacheHits + ", re-hashed " + last.rehashed + " in " + last.hashMs + " ms."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "This does not include Minecraft's own startup or world loading; time those separately.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (runs.isNotEmpty()) {
                OutlinedButton(onClick = { RkbLaunchTrace.clear(); refresh++ }) { Text("Clear timing history") }
            }
        }
    }
}

private fun fmtMs(ms: Long?): String = if (ms == null) "not detected" else String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)

private fun fmtFrameMs(us: Long): String = String.format(java.util.Locale.US, "%.1f ms", us / 1000.0)

private fun thermalName(s: Int?): String = when (s) {
    null -> "n/a"
    0 -> "none"
    1 -> "light"
    2 -> "moderate"
    3 -> "severe"
    else -> "critical"
}

/** Profile chooser + device facts + the sessions that were really measured. */
@Composable
private fun RkbProfileSection() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val device = remember { RkbPerf.readDevice(context) }
    val recommended = remember(device) { RkbPerf.recommended(device) }
    val selected = RkbPerfProfile.fromId(AllSettings.rkbPerfProfile.state)
    var refresh by remember { mutableIntStateOf(0) }
    val sessions = remember(refresh) { RkbSessionStats.recent().takeLast(5).reversed() }

    Text("Performance profile", style = MaterialTheme.typography.titleSmall)
    val refreshHz = remember { RkbDeviceProbe.refreshRateHz(context) }
    val advice = remember(device) {
        val names = runCatching { Renderers.getRenderers().map { it.getRendererName() } }.getOrDefault(emptyList())
        RkbRendererAdvisor.advise(RkbDeviceProbe.gpuGuess(), RkbDeviceProbe.vulkanMinor(context), names)
    }
    Text(
        "${device.cores} cores, ${device.totalRamMb} MB RAM" + (device.soc?.let { ", $it" } ?: "") +
            ", Android API ${device.apiLevel}, ${device.abi}" + (refreshHz?.let { ", display ${it.toInt()} Hz" } ?: "") +
            ". Suggested profile for this device: ${recommended.label}.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RkbPerfProfile.entries.forEach { p ->
            FilterChip(
                selected = p == selected,
                onClick = { AllSettings.rkbPerfProfile.save(p.id) },
                label = { Text(p.label) }
            )
        }
    }
    Text(selected.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(selected.target, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
        "Suggested Minecraft video settings (the launcher never changes them): " + selected.suggestions.joinToString(" "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (selected == RkbPerfProfile.Custom) {
        RkbCustomProfileSection()
    }
    Text("Renderer suggestion", style = MaterialTheme.typography.titleSmall)
    Text(
        (advice.tryFirst?.let { "Test first: $it" + if (advice.alsoTry.isEmpty()) "" else ". Then: " + advice.alsoTry.joinToString(", ") }
            ?: "No suitable renderer found in this build.") +
            (runCatching { " Current: ${Renderers.getCurrentRenderer().getRendererName()}." }.getOrDefault("")) +
            "\n" + advice.notes.joinToString(" "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(
        "Applies to the next game start. These are standard Java options, but they are not guaranteed to be faster " +
            "on every device: compare the measured sessions below and switch back to Balanced if a profile does not help. " +
            "Your RAM setting is never changed.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Text("Measured game sessions (this device)", style = MaterialTheme.typography.titleSmall)
    if (sessions.isEmpty()) {
        Text(
            "Nothing measured yet. Play for a minute and come back: startup time and FPS are recorded automatically.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        sessions.forEach { s ->
            Text(
                RkbPerfProfile.fromId(s.profile).label + " \u2022 " + s.version + " \u2022 " + s.xmxMb + " MB heap" +
                    "\nPLAY \u2192 JVM start (launcher work): " + fmtMs(s.playToJvmMs) +
                    "  |  JVM \u2192 sound engine (startup proxy): " + fmtMs(s.jvmToMenuMs) +
                    "\nPLAY \u2192 first rendered frame: " + fmtMs(s.playToFirstFrameMs) +
                    "  |  JVM \u2192 first frame (Minecraft startup): " + fmtMs(s.jvmToFirstFrameMs) +
                    "\nPLAY \u2192 first menu frame (first frame after the sound engine): " + fmtMs(s.playToMenuFrameMs) +
                    "\nWorld start \u2192 generated: " + fmtMs(s.worldGenMs) +
                    "  |  generated \u2192 local player joined: " + fmtMs(s.worldJoinMs) +
                    "\nWorld start \u2192 playable (singleplayer): " + fmtMs(s.lastWorldLoadMs) +
                    "  |  PLAY \u2192 playable: " + fmtMs(s.totalToWorldMs) +
                    "\nPLAY \u2192 \"Setting user\" (main-menu proxy): " + fmtMs(s.toGameMainMs) +
                    "  |  \u2192 sound engine: " + fmtMs(s.toSoundReadyMs) +
                    "\nFPS avg " + (s.avgFps?.toString() ?: "n/a") + ", low " + (s.lowFps?.toString() ?: "n/a") +
                    ", max " + (s.maxFps?.toString() ?: "n/a") + " over " + s.fpsSeconds + " s" +
                    "  |  peak thermal: " + thermalName(s.maxThermal) +
                    (s.frame?.let { f ->
                        "\nFrame pacing (" + f.frames + " frames): 1% low " + f.low1Fps + ", 0.1% low " + f.low01Fps +
                            ", median " + fmtFrameMs(f.p50Us) + ", worst " + fmtFrameMs(f.maxUs) +
                            ", hitches over 50 ms: " + f.hitches + ", stalls over 1 s: " + f.stalls
                    } ?: "\nFrame pacing: not measured") +
                    "\nProcess: CPU " + (s.cpuCores?.let { String.format(java.util.Locale.US, "%.1f cores busy of %d", it, device.cores) } ?: "not measured") +
                    ", peak memory " + (s.peakRssMb?.let { "$it MB" } ?: "not measured") +
                    (s.refreshHz?.let { ", display ${it.toInt()} Hz" } ?: ""),
                style = MaterialTheme.typography.bodySmall
            )
        }
        Text(
            "Timing boundaries: PLAY is the button press; JVM start is written right before the native JVM is created, " +
                "so the first line is launcher work and the rest is Minecraft's. \"First rendered frame\" comes from the " +
                "native swap counter (a frame was actually presented), not from a log line; the menu-frame line is the first " +
                "presented frame at or after the sound-engine milestone. World timings start at the integrated server " +
                "line (they exclude the in-game world-select click) and end when the local player joins; the client still loads " +
                "terrain after that. Milestones are read from Minecraft's log text and can be missing on some versions. " +
                "Joining a remote server is not measured (the log has no reliable marker for it). " +
                "The first \"low\" is the 5th percentile of per-second FPS; the frame-pacing line is measured per frame (1% low = FPS at the 99th-percentile frame time).",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(onClick = { RkbSessionStats.clear(); refresh++ }) { Text("Clear measured sessions") }
    }
}

/**
 * Controls for the Custom performance profile. The values are independent settings, so switching to
 * another profile and back keeps them. Only options with a real JVM effect are exposed here.
 */
@Composable
private fun RkbCustomProfileSection() {
    Text("Custom Java options (applied on the next game start)", style = MaterialTheme.typography.titleSmall)
    Text(
        "Stored separately from the selected profile. The launcher does not add any of these when your own " +
            "JVM arguments already choose a collector.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Text("Garbage collector", style = MaterialTheme.typography.labelLarge)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(
            "none" to "JVM default",
            "g1" to "G1",
            "serial" to "Serial",
            "parallel" to "Parallel"
        ).forEach { (id, label) ->
            FilterChip(
                selected = AllSettings.rkbPerfCustomGc.state == id,
                onClick = { AllSettings.rkbPerfCustomGc.save(id) },
                label = { Text(label) }
            )
        }
    }

    Text("G1 pause target (G1 only)", style = MaterialTheme.typography.labelLarge)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(
            "0" to "JVM default",
            "30" to "30 ms",
            "50" to "50 ms",
            "100" to "100 ms"
        ).forEach { (id, label) ->
            FilterChip(
                selected = AllSettings.rkbPerfCustomPause.state == id,
                onClick = { AllSettings.rkbPerfCustomPause.save(id) },
                label = { Text(label) }
            )
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TitleAndSummary(
            modifier = Modifier.weight(1f),
            title = "Parallel reference processing",
            summary = "Adds -XX:+ParallelRefProcEnabled together with G1. Leave it on unless it makes your device unstable."
        )
        Switch(
            checked = AllSettings.rkbPerfCustomRefProc.state,
            onCheckedChange = { AllSettings.rkbPerfCustomRefProc.save(it) }
        )
    }

    Text(
        "Memory is still controlled by the existing RAM allocation setting; the Custom profile never changes it.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
