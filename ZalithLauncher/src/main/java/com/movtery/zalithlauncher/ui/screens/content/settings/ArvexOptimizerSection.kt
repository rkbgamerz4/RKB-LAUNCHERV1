package com.movtery.zalithlauncher.ui.screens.content.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.game.perf.*
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.setting.AllSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ArvexOptimizerSection() {
    val version = VersionsManager.currentVersion.collectAsState().value
    Text("ARVEX Optimizer", style = MaterialTheme.typography.titleMedium)
    if (version == null) {
        Text("Select a Minecraft instance to configure its optimizer.")
        return
    }
    key(version.getVersionPath()) {
        InstanceOptimizer(version)
    }
}

@Composable
private fun InstanceOptimizer(version: Version) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var budget by remember { mutableStateOf<MemoryBudget?>(null) }
    var saved by remember { mutableStateOf<ArvexPlan?>(null) }
    var draft by remember { mutableStateOf<ArvexPlan?>(null) }
    var original by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val renderer = remember(version) { ArvexOptimizer.renderer(version) }
    LaunchedEffect(version) {
        runCatching {
            val result = withContext(Dispatchers.IO) {
                val store = ArvexOptimizer.store(version)
                Triple(ArvexOptimizer.budget(context), store.current(), store.recommendation())
            }
            original = version.getRamAllocation(context)
            budget = result.first
            saved = result.second
            draft = saved ?: ArvexPlan(result.first.recommended)
            message = result.third
        }.onFailure { message = it.message ?: "Could not read optimizer settings." }
    }
    if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
    val device = budget ?: return
    val plan = draft ?: return
    val minecraft = version.getVersionInfo()?.minecraftVersion
    val heap = plan.heap(device, original, minecraft)
    val supported = version.isIsolation() && minecraft == "1.21.11"
    Text("${version.getVersionName()} · ${device.physical} MiB RAM · ${device.available} MiB available", style = MaterialTheme.typography.bodySmall)
    Text("Device preset · ★ recommended")
    Choices {
        RamTier.entries.forEach { tier ->
            FilterChip(plan.tier == tier, {
                draft = ArvexPlan(tier, plan.mode, graphics = supported)
                scope.launch { budget = withContext(Dispatchers.IO) { ArvexOptimizer.budget(context) } }
            },
                { Text((if (device.recommended == tier) "★ " else "") + tier.title) }, enabled = !busy)
        }
    }
    Text("Performance mode")
    Choices {
        PlayMode.entries.forEach { mode ->
            FilterChip(plan.mode == mode, { draft = plan.copy(mode = mode) }, { Text(mode.title) }, enabled = !busy)
        }
    }
    Choices {
        FilterChip(plan.jvm, { draft = plan.copy(jvm = !plan.jvm) }, { Text("JVM") }, enabled = !busy)
        FilterChip(plan.memory, { draft = plan.copy(memory = !plan.memory) }, { Text("Memory") }, enabled = !busy)
        FilterChip(plan.pacing, { draft = plan.copy(pacing = !plan.pacing) }, { Text("Display pacing") }, enabled = !busy)
        FilterChip(plan.guard, { draft = plan.copy(guard = !plan.guard) }, { Text("Adaptive FPS Guard") }, enabled = !busy)
        FilterChip(plan.graphics, { draft = plan.copy(graphics = !plan.graphics) }, { Text("Auto Graphics Settings") }, enabled = !busy && (supported || plan.graphics))
    }
    val pacing = when {
        !plan.pacing || !AllSettings.requestMaxRefreshRate.state -> "existing display policy"
        plan.mode.displayHz == 0 -> "highest supported refresh"
        else -> "nearest to ${plan.mode.displayHz} Hz"
    }
    if (plan.graphics) {
        Text("Review graphics before applying. Tap a setting to exclude it.")
        Choices {
            (mapOf("resolution" to "${plan.tier.scale}%") + plan.graphicsValues()).forEach { (key, value) ->
                val included = key !in plan.excluded
                FilterChip(included, {
                    draft = plan.copy(excluded = if (included) plan.excluded + key else plan.excluded - key)
                }, { Text("$key $value") }, enabled = !busy)
            }
        }
    }
    val graphics = when {
        plan.graphics -> (plan.scale?.let { "$it%" } ?: "Keep resolution") + " · " + plan.options().entries.joinToString()
        saved?.graphics == true -> "Restore previous graphics, keeping later edits"
        else -> "Keep current graphics"
    }
    Text("${renderer ?: "Renderer unavailable or incompatible"} · $pacing · target ${plan.mode.goal}+ FPS\n" +
        "Heap ${heap ?: "unavailable"} MiB · ${if (plan.jvm) "smaller initial heap on Java 17+ server VM, G1 when eligible" else "existing JVM defaults"}\n" +
        "$graphics\nCheckpoints every ${plan.checkpointSeconds}s. Android threshold ${device.threshold} MiB, safe heap cap ${device.ceiling} MiB. Rechecked at launch. Restart Minecraft to apply.", style = MaterialTheme.typography.bodySmall)
    if (!supported) Text("Auto graphics requires an isolated Minecraft 1.21.11 instance.")
    plan.warning(device, heap, minecraft)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    fun update(restore: Boolean) {
        busy = true
        scope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { ArvexOptimizer.budget(context) }
                budget = fresh
                original = version.getRamAllocation(context)
                if (!restore && plan.heap(fresh, original, minecraft) != heap) {
                    message = "Available memory changed. Review the updated heap before applying."
                    return@launch
                }
                saved = withContext(Dispatchers.IO) {
                    val store = ArvexOptimizer.store(version)
                    if (restore) store.restore(version.isIsolation()) else store.apply(plan, version.isIsolation())
                }
                draft = saved ?: ArvexPlan(fresh.recommended)
                message = if (restore) "Previous settings restored." else "Applied for the next launch."
            } catch (error: Exception) {
                message = error.message ?: "Unable to save settings."
            } finally {
                busy = false
            }
        }
    }
    Choices {
        Button(onClick = { update(false) }, enabled = !busy && renderer != null && heap != null &&
            (!plan.graphics || supported) && saved != plan) { Text(if (plan.graphics) "Apply Optimization + Graphics" else "Apply Optimization") }
        OutlinedButton(onClick = { update(true) }, enabled = !busy && saved != null) { Text("Restore Previous Settings") }
        OutlinedButton(onClick = { scope.launch { budget = withContext(Dispatchers.IO) { ArvexOptimizer.budget(context) } } }, enabled = !busy) { Text("Refresh RAM") }
    }
}

@Composable
private fun Choices(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
