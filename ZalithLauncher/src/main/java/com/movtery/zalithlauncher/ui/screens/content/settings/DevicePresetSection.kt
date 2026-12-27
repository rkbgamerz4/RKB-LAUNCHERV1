package com.movtery.zalithlauncher.ui.screens.content.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.game.perf.DevicePreset
import com.movtery.zalithlauncher.game.perf.DevicePresetStore
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.ui.components.TitleAndSummary

@Composable
internal fun DevicePresetSection() {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    val active = DevicePreset.fromKey(AllSettings.perfPreset.state)
    // True when resolution, VSync or surface were changed by hand after applying
    val edited = active != null && (AllSettings.resolutionRatio.state != active.resolution ||
            AllSettings.vsyncInZink.state != active.vsync ||
            AllSettings.useSurfaceView.state != active.alternateSurface)

    TitleAndSummary(
        title = "Quick Device Optimizer",
        summary = "Sets RAM, resolution, Zink VSync and SurfaceView. Zink VSync affects Zink renderers only; " +
                "Minecraft's own VSync option is not changed." +
                (active?.let { " \u2022 ${it.badge} ACTIVE" + if (edited) " (settings edited)" else "" } ?: "")
    )
    DevicePreset.entries.forEach { preset ->
        val heap = remember(preset) { DevicePresetStore.heapFor(context, preset) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TitleAndSummary(
                modifier = Modifier.weight(1f),
                title = preset.title,
                summary = if (heap == null) "Unavailable: this device cannot safely give a 4096 MB heap."
                else "$heap MB RAM \u2022 ${preset.resolution}% resolution \u2022 Zink VSync " +
                        (if (preset.vsync) "on" else "off") +
                        " \u2022 SurfaceView " + (if (preset.alternateSurface) "on" else "off") +
                        "\nNot available in ARVEX: ${preset.unavailable}"
            )
            OutlinedButton(
                enabled = heap != null,
                onClick = { message = DevicePresetStore.apply(context, preset) }
            ) {
                Text("APPLY")
            }
        }
    }
    if (active != null && AllSettings.perfPresetBackup.state.isNotEmpty()) {
        OutlinedButton(onClick = { message = DevicePresetStore.restore(context) }) {
            Text("Restore Previous Settings")
        }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
