package com.movtery.zalithlauncher.ui.screens.content.settings

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.game.perf.ArvexOptimizer
import com.movtery.zalithlauncher.game.perf.ArvexPreset
import com.movtery.zalithlauncher.game.perf.ApplyResult
import com.movtery.zalithlauncher.game.perf.RkbDeviceProbe
import com.movtery.zalithlauncher.game.perf.RkbPerf
import com.movtery.zalithlauncher.game.perf.restorePreviousPreset
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.ui.screens.content.RkbGlassCard
import com.movtery.zalithlauncher.ui.screens.content.RkbPageHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun presetDetailLine(preset: ArvexPreset): String = when (preset) {
    ArvexPreset.FOUR_GB -> "1536 MB RAM · 75% Resolution · GL4ES · Performance Mode"
    ArvexPreset.SIX_GB -> "2048 MB RAM · 90% Resolution · MobileGlues · Performance Mode"
    ArvexPreset.EIGHT_GB_PLUS -> "3072 MB RAM · 100% Native Res · Zink/MobileGlues · Maximum Mode"
}

private data class DeviceInfo(
    val physicalRamMb: Int,
    val availableRamMb: Int,
    val memoryClassMb: Int,
    val cores: Int,
    val abi: String,
    val gpu: String,
    val renderers: List<String>,
    val minecraftVersion: String?,
    val javaVersion: Int?,
)

private fun detectDevice(context: Context, version: Version?): DeviceInfo {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    val perf = RkbPerf.readDevice(context)
    val gpu = RkbDeviceProbe.gpuGuess()
    val renderers = runCatching { Renderers.getRenderers().map { it.getRendererName() } }.getOrDefault(emptyList())
    val mcVersion = runCatching {
        version?.getVersionInfo()?.minecraftVersion
    }.getOrNull()
    val javaVersion = runCatching {
        RuntimesManager.getRuntimes().firstOrNull { it.isCompatible() }?.javaVersion?.takeIf { it > 0 }
    }.getOrNull()
    return DeviceInfo(
        physicalRamMb = (mem.totalMem shr 20).toInt(),
        availableRamMb = (mem.availMem shr 20).toInt(),
        memoryClassMb = am.memoryClass,
        cores = perf.cores,
        abi = perf.abi,
        gpu = "${gpu.family.label}${if (gpu.confident) "" else " (likely)"} · ${gpu.basis}",
        renderers = renderers,
        minecraftVersion = mcVersion,
        javaVersion = javaVersion,
    )
}

@Composable
fun QuickDeviceOptimizerScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val version = VersionsManager.currentVersion.collectAsState().value
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<ApplyResult?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var device by remember { mutableStateOf<DeviceInfo?>(null) }
    var activePreset by remember { mutableStateOf(AllSettings.quickOptimizerPreset.state) }

    LaunchedEffect(version) {
        device = withContext(Dispatchers.IO) { detectDevice(context, version) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RkbPageHeader(
            icon = R.drawable.ic_settings_filled,
            title = "Quick Device Optimizer",
            subtitle = "1-Click hardware calibration for RAM, renderer, VSync & FSR",
        )

        device?.let { d ->
            RkbGlassCard(Modifier.fillMaxWidth()) {
                Text("Hardware Detection", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                InfoRow("Physical RAM", "${d.physicalRamMb} MB (${"%.1f".format(d.physicalRamMb / 1024f)} GB)")
                InfoRow("Available RAM", "${d.availableRamMb} MB")
                InfoRow("Memory class", "${d.memoryClassMb} MB")
                InfoRow("CPU cores", "${d.cores}")
                InfoRow("Architecture", d.abi)
                InfoRow("GPU", d.gpu)
                InfoRow("Renderers available", d.renderers.joinToString(", ").ifEmpty { "none" })
                InfoRow("Minecraft version", d.minecraftVersion ?: "no instance selected")
                InfoRow("Java runtime", d.javaVersion?.let { "Java $it" } ?: "not detected")
            }
        }

        if (activePreset.isNotEmpty()) {
            RkbGlassCard(Modifier.fillMaxWidth(), selected = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Active preset: ", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        ArvexPreset.entries.firstOrNull { it.id == activePreset }?.title ?: activePreset,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (version != null) {
                    OutlinedButton(
                        onClick = {
                            busy = "restore"
                            message = null
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { runCatching { restorePreviousPreset(version) }.getOrDefault(false) }
                                activePreset = AllSettings.quickOptimizerPreset.state
                                result = null
                                message = if (ok) "Previous settings restored." else "No previous preset settings to restore."
                                busy = null
                            }
                        },
                        enabled = busy == null,
                    ) { Text("Restore Previous Settings") }
                }
            }
        }

        ArvexPreset.entries.forEach { preset ->
            val isActive = activePreset == preset.id
            RkbGlassCard(Modifier.fillMaxWidth(), selected = isActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(preset.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(preset.profile, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (isActive) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Text(
                                "ACTIVE",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
                Text(presetDetailLine(preset), style = MaterialTheme.typography.bodySmall)
                Text(preset.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (version == null) {
                                message = "Select a Minecraft instance first."
                                return@Button
                            }
                            busy = preset.id
                            message = null
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { preset.apply(context, version) }
                                result = r
                                activePreset = AllSettings.quickOptimizerPreset.state
                                message = r.message ?: "Applied ${preset.title} successfully. Restart Minecraft to apply."
                                busy = null
                            }
                        },
                        enabled = busy == null,
                    ) {
                        if (busy == preset.id) {
                            CircularProgressIndicator(
                                modifier = Modifier.padding(end = 8.dp).width(16.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        Text(if (isActive) "REAPPLY" else "APPLY")
                    }
                }
            }
        }

        message?.let {
            val isError = result?.success == false
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    it,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }

        result?.takeIf { it.success }?.let { r ->
            RkbGlassCard(Modifier.fillMaxWidth()) {
                Text("Last applied", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                InfoRow("Preset", r.preset.title)
                InfoRow("Heap", "${r.heapMb ?: "unchanged"} MB")
                InfoRow("Renderer", r.renderer ?: "unchanged")
                InfoRow("Resolution", r.resolutionScale?.let { "$it%" } ?: "unchanged")
                InfoRow("FSR", if (r.fsrAvailable) "available" else "not supported by renderer")
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            modifier = Modifier.width(130.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
