package com.movtery.zalithlauncher.ui.screens.content.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.game.perf.ArvexOptimizer
import com.movtery.zalithlauncher.game.perf.ArvexPreset
import com.movtery.zalithlauncher.game.perf.ApplyResult
import com.movtery.zalithlauncher.game.perf.RkbDeviceProbe
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.setting.AllSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun QuickDeviceOptimizerScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val version = VersionsManager.currentVersion.collectAsState().value
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<ApplyResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val activePreset = AllSettings.quickOptimizerPreset.state
    val ramMb = remember(context) { ArvexOptimizer.budget(context).physical }
    val recommended = remember(ramMb) { ArvexPreset.recommend(ramMb) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Quick Device Optimizer", style = MaterialTheme.typography.titleLarge)
        Text(
            "One-click hardware configuration for your device.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Detected RAM: ${ramMb} MB · Recommended: ${recommended.title} · Active: ${activePreset.ifEmpty { "none" }}",
            style = MaterialTheme.typography.bodySmall,
        )

        ArvexPreset.entries.forEach { preset ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(preset.title, style = MaterialTheme.typography.titleMedium)
                    Text(preset.summary, style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = {
                            if (version == null) {
                                message = "Select a Minecraft instance first."
                                return@Button
                            }
                            busy = true
                            message = null
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { preset.apply(context, version) }
                                result = r
                                message = r.message ?: "Applied ${preset.title} successfully."
                                busy = false
                            }
                        },
                        enabled = !busy,
                    ) {
                        Text("APPLY")
                    }
                }
            }
        }

        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

        result?.let { r ->
            if (r.success) {
                Text(
                    "Preset: ${r.preset.title}\n" +
                        "RAM: ${r.heapMb ?: "n/a"} MB\n" +
                        "Renderer: ${r.renderer ?: "unchanged"}\n" +
                        "Resolution: ${r.resolutionScale?.let { "$it%" } ?: "unchanged"}\n" +
                        "FSR: ${if (r.fsrAvailable) "available" else "not supported"}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
