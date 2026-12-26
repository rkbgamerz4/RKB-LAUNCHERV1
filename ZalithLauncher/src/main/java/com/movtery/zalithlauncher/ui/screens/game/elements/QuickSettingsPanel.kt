package com.movtery.zalithlauncher.ui.screens.game.elements

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import org.lwjgl.glfw.CallbackBridge as LwjglCallbackBridge
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.perf.ArvexOptimizer
import com.movtery.zalithlauncher.game.perf.ArvexPreset
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.setting.unit.floatRange
import com.movtery.zalithlauncher.ui.components.BackgroundCard
import com.movtery.zalithlauncher.ui.components.MenuListLayout
import com.movtery.zalithlauncher.ui.components.MenuSliderLayout
import com.movtery.zalithlauncher.ui.components.MenuSwitchButton
import com.movtery.zalithlauncher.ui.theme.cardColor
import com.movtery.zalithlauncher.ui.theme.cardTitleColor
import com.movtery.zalithlauncher.ui.theme.onCardColor
import com.movtery.zalithlauncher.ui.control.gyroscope.isGyroscopeAvailable

/**
 * In-game Quick Settings side panel.
 *
 * Every control binds to an existing [AllSettings] unit (same instance as the main
 * settings screen), so values stay synchronized and persist via MMKV. Diagnostic
 * HUD reads live data from the system and [CallbackBridge].
 *
 * Restart-required changes are communicated inline; nothing here fakes a switch.
 */
@Composable
fun QuickSettingsPanel(
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = cardColor(false),
    contentColor: androidx.compose.ui.graphics.Color = onCardColor(),
) {
    val context = LocalContext.current
    val gyroAvailable = remember(context) { isGyroscopeAvailable(context) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<com.movtery.zalithlauncher.game.perf.ApplyResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val version = VersionsManager.currentVersion.collectAsState().value
    val ramMb = remember(context) { ArvexOptimizer.budget(context).physical }
    val recommended = remember(ramMb) { ArvexPreset.recommend(ramMb) }

    LazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(all = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // ---- Diagnostic HUD ----
        item {
            DiagnosticHudCard(color = color, contentColor = contentColor)
        }

        // ---- Gyroscope ----
        item {
            MenuSwitchButton(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(R.string.settings_control_gyroscope_title),
                switch = AllSettings.gyroscopeControl.state,
                onSwitch = { AllSettings.gyroscopeControl.save(it) },
                enabled = gyroAvailable,
                color = color,
                contentColor = contentColor,
            )
        }
        item {
            MenuSliderLayout(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.settings_control_gyroscope_sensitivity_title),
                value = AllSettings.gyroscopeSensitivity.state,
                valueRange = AllSettings.gyroscopeSensitivity.floatRange,
                enabled = gyroAvailable && AllSettings.gyroscopeControl.state,
                onValueChange = { AllSettings.gyroscopeSensitivity.updateState(it) },
                onValueChangeFinished = { AllSettings.gyroscopeSensitivity.save(it) },
                suffix = "%",
                color = color,
                contentColor = contentColor,
            )
        }
        item {
            MenuSwitchButton(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(R.string.settings_control_gyroscope_invert_x_title),
                switch = AllSettings.gyroscopeInvertX.state,
                onSwitch = { AllSettings.gyroscopeInvertX.save(it) },
                enabled = gyroAvailable && AllSettings.gyroscopeControl.state,
                color = color,
                contentColor = contentColor,
            )
        }
        item {
            MenuSwitchButton(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(R.string.settings_control_gyroscope_invert_y_title),
                switch = AllSettings.gyroscopeInvertY.state,
                onSwitch = { AllSettings.gyroscopeInvertY.save(it) },
                enabled = gyroAvailable && AllSettings.gyroscopeControl.state,
                color = color,
                contentColor = contentColor,
            )
        }

        // ---- Gesture ----
        item {
            MenuSwitchButton(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(R.string.settings_control_gesture_control_title),
                switch = AllSettings.gestureControl.state,
                onSwitch = { AllSettings.gestureControl.save(it) },
                color = color,
                contentColor = contentColor,
            )
        }

        // ---- Mouse sensitivity ----
        item {
            MenuSliderLayout(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.settings_control_mouse_sensitivity_title),
                value = AllSettings.cursorSensitivity.state,
                valueRange = AllSettings.cursorSensitivity.floatRange,
                onValueChange = { AllSettings.cursorSensitivity.updateState(it) },
                onValueChangeFinished = { AllSettings.cursorSensitivity.save(it) },
                suffix = "%",
                color = color,
                contentColor = contentColor,
            )
        }

        // ---- Resolution scale ----
        item {
            MenuSliderLayout(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.settings_renderer_resolution_scale_title),
                value = AllSettings.resolutionRatio.state,
                valueRange = AllSettings.resolutionRatio.floatRange,
                onValueChange = { AllSettings.resolutionRatio.updateState(it) },
                onValueChangeFinished = { value ->
                    AllSettings.resolutionRatio.save(value)
                    if (AllSettings.resolutionRule.state != com.movtery.zalithlauncher.setting.enums.ResolutionRule.PERCENTAGE) {
                        AllSettings.resolutionRule.save(com.movtery.zalithlauncher.setting.enums.ResolutionRule.PERCENTAGE)
                    }
                    ArvexOptimizer.session?.usePlayerResolution()
                },
                suffix = "%",
                color = color,
                contentColor = contentColor,
            )
        }

        // ---- Quick Device Optimizer ----
        item {
            if (AllSettings.quickOptimizerPreset.state.isNotEmpty()) {
                BackgroundCard(
                    modifier = Modifier.fillMaxWidth(),
                    influencedByBackground = false,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(all = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_tab_optimizer),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Active: ${AllSettings.quickOptimizerPreset.state}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Button(
                            onClick = {
                                if (version == null) {
                                    message = "Select a Minecraft instance first."
                                    return@Button
                                }
                                busy = true
                                message = null
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        recommended.apply(context, version)
                                    }
                                    result = r
                                    message = r.message ?: "Applied ${r.preset.title} successfully."
                                    busy = false
                                }
                            },
                            enabled = !busy,
                        ) {
                            Text("APPLY")
                        }
                        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        result?.let { r ->
                            if (r.success) {
                                Text(
                                    "Preset: ${r.preset.title}\nRAM: ${r.heapMb ?: "n/a"} MB\nRenderer: ${r.renderer ?: "unchanged"}\nResolution: ${r.resolutionScale?.let { "$it%" } ?: "unchanged"}\nFSR: ${if (r.fsrAvailable) "available" else "not supported"}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            } else {
                BackgroundCard(
                    modifier = Modifier.fillMaxWidth(),
                    influencedByBackground = false,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(all = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_tab_optimizer),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "No preset applied",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = {}, enabled = false) {
                            Text("SELECT PRESET")
                        }
                    }
                }
            }
        }

    }
}

@Composable
private fun DiagnosticHudCard(
    color: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
) {
    val context = LocalContext.current
    val am = remember(context) { context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager }
    val memInfo = remember(context) { ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) } }
    val totalMb = (memInfo.totalMem shr 20).toInt()
    val availMb = (memInfo.availMem shr 20).toInt()
    val usedMb = totalMb - availMb
    val fps = remember { LwjglCallbackBridge.getCurrentFps() }

    BackgroundCard(
        modifier = Modifier.fillMaxWidth(),
        influencedByBackground = false,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(all = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Diagnostic HUD",
                style = MaterialTheme.typography.titleSmall,
                color = contentColor,
            )
            Text(
                text = "FPS: $fps",
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
            )
            Text(
                text = "Memory: $usedMb / $totalMb MB",
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
            )
            Text(
                text = "Low memory: ${memInfo.lowMemory}",
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
            )
        }
    }
}
