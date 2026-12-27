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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import com.movtery.zalithlauncher.R

@Composable
internal fun DevicePresetSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    val active = DevicePreset.fromKey(AllSettings.perfPreset.state)
    // True when resolution, VSync or surface were changed by hand after applying
    val edited = active != null && (AllSettings.resolutionRatio.state != active.resolution ||
            AllSettings.vsyncInZink.state != active.vsync ||
            AllSettings.useSurfaceView.state != active.alternateSurface)
    val outline = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Tile {
                    Icon(
                        painter = painterResource(R.drawable.ic_settings_filled),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                TitleAndSummary(
                    modifier = Modifier.weight(1f),
                    title = "Quick Device Optimizer",
                    summary = "1-Click hardware calibration for RAM, resolution & Zink VSync"
                )
                if (active != null) {
                    Surface(shape = CircleShape, color = Color.Transparent, border = outline) {
                        Text(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            text = "${active.badge} ACTIVE" + if (edited) " (EDITED)" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            DevicePreset.entries.forEach { preset ->
                val heap = remember(preset) { DevicePresetStore.heapFor(context, preset) }
                Surface(shape = RoundedCornerShape(14.dp), color = Color.Transparent, border = outline) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Tile {
                            Text(preset.badge.replace("B", ""),
                                style = MaterialTheme.typography.titleSmall)
                        }
                        TitleAndSummary(
                            modifier = Modifier.weight(1f),
                            title = preset.title,
                            summary = if (heap == null) "Unavailable: this device cannot safely give a 4096 MB heap."
                            else "$heap MB RAM \u2022 ${preset.resolution}% Resolution \u2022 Zink VSync " +
                                    (if (preset.vsync) "On" else "Off") +
                                    " \u2022 SurfaceView " + (if (preset.alternateSurface) "On" else "Off")
                        )
                        Button(
                            enabled = heap != null,
                            onClick = { message = DevicePresetStore.apply(context, preset) }
                        ) {
                            Text("APPLY")
                        }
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
    }
}

@Composable
private fun Tile(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) { content() }
    }
}
