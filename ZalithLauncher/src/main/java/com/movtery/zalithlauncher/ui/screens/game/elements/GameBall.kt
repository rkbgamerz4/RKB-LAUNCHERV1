/*
 * Zalith Launcher 2
 * Copyright (C) 2025 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.ui.screens.game.elements

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.setting.enums.FpsDisplayMode
import com.movtery.zalithlauncher.ui.components.FloatingBall
import com.movtery.zalithlauncher.ui.screens.content.elements.MemoryPreview

/**
 * Account Switcher 状态
 */
enum class AccountSwitcherState {
    /** 初始/关闭状态 */
    Closed,
    /** 展示账号网格 */
    Grid,
    /** 正在切换账号 */
    Switching
}

@Composable
fun DraggableGameBall(
    position: Offset,
    onPositionChanged: (Offset) -> Unit,
    onSavePos: () -> Unit,
    gameFps: Int?,
    fpsDisplayMode: FpsDisplayMode,
    fpsHistory: List<Int>,
    fpsMax: Int,
    fpsMin: Int,
    showMemory: Boolean,
    opened: Boolean,
    alpha: Float = 1f,
    onClick: () -> Unit = {}
) {
    // 账号切换器状态
    val accountSwitcherState by remember { mutableStateOf(AccountSwitcherState.Closed) }

    FloatingBall(
        modifier = Modifier.focusProperties {
            canFocus = false
        },
        position = position,
        onPositionChanged = onPositionChanged,
        onSavePos = onSavePos,
        onClick = onClick,
        alpha = alpha
    ) {
        // 根据状态渲染不同内容
        when (accountSwitcherState) {
            AccountSwitcherState.Closed -> GameBallContent(
                gameFps = gameFps,
                fpsDisplayMode = fpsDisplayMode,
                fpsHistory = fpsHistory,
                fpsMax = fpsMax,
                fpsMin = fpsMin,
                showMemory = showMemory,
                opened = opened,
                onToggleAccountSwitcher = {
                    if (AllSettings.showAccountSwitcher.getValue()) {
                        accountSwitcherState = AccountSwitcherState.Grid
                    }
                },
            )
            AccountSwitcherState.Grid -> AccountSwitcher(
                currentAccount = AccountsManager.currentAccountFlow.value,
                onAccountSelected = { account ->
                    // 稍后延迟关闭，让用户看到选择效果
                    accountSwitcherState = AccountSwitcherState.Closed
                    // 设置为当前账号，下次启动 Minecraft 时生效
                    AccountsManager.setCurrentAccount(account)
                },
                showClose = true
            )
            AccountSwitcherState.Switching -> GameBallContent(
                gameFps = gameFps,
                fpsDisplayMode = fpsDisplayMode,
                fpsHistory = fpsHistory,
                fpsMax = fpsMax,
                fpsMin = fpsMin,
                showMemory = showMemory,
                opened = opened,
                onToggleAccountSwitcher = {
                    if (AllSettings.showAccountSwitcher.getValue()) {
                        accountSwitcherState = AccountSwitcherState.Closed
                    }
                },
            )
        }
    }
}

@Composable
private fun GameBallContent(
    gameFps: Int?,
    fpsDisplayMode: FpsDisplayMode,
    fpsHistory: List<Int>,
    fpsMax: Int,
    fpsMin: Int,
    showMemory: Boolean,
    opened: Boolean,
    onToggleAccountSwitcher: () -> Unit,
) {
    val showFps = remember(gameFps) {
        gameFps != null
    }

    Row(
        modifier = Modifier.padding(all = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val showIcon = !(showMemory || (showFps && fpsDisplayMode == FpsDisplayMode.CHART))

        AnimatedVisibility(
            visible = showIcon
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, Color(0xFF00A8FF), CircleShape)
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (opened) 0.7f else 1f),
                    painter = painterResource(R.drawable.rkb_logo),
                    contentDescription = "ARVEX menu"
                )
            }
        }

        AnimatedVisibility(
            visible = showFps || showMemory
        ) {
            Spacer(Modifier.width(4.dp))
        }

        //实际内容
        Column(
            modifier = Modifier
                .wrapContentSize()
                .animateContentSize()
                .width(IntrinsicSize.Max)
        ) {
            CustomAnimatedVisibility(
                visible = showFps || showMemory
            ) {
                Spacer(Modifier.height(4.dp))
            }
            //帧率显示
            CustomAnimatedVisibility(
                visible = showFps
            ) {
                if (fpsDisplayMode == FpsDisplayMode.CHART) {
                    //帧率图表
                    FpsChart(
                        modifier = Modifier.padding(end = 4.dp),
                        history = fpsHistory,
                        fpsMax = fpsMax,
                        fpsMin = fpsMin
                    )
                } else {
                    Text(
                        modifier = Modifier.padding(end = 4.dp),
                        text = "FPS: ${gameFps ?: 0}",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            CustomAnimatedVisibility(
                visible = showFps && showMemory
            ) {
                Spacer(Modifier.height(4.dp))
            }
            //内存显示
            CustomAnimatedVisibility(
                visible = showMemory
            ) {
                MemoryPreview(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 168.dp)
                        .fillMaxWidth()
                        .padding(end = 4.dp),
                    mainColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    textStyle = MaterialTheme.typography.labelSmall,
                    usedText = { usedMemory, totalMemory ->
                        "${usedMemory.toInt()}MB/${totalMemory.toInt()}MB"
                    }
                )
            }
            CustomAnimatedVisibility(
                visible = showFps || showMemory
            ) {
                Spacer(Modifier.height(4.dp))
            }
            // 账号切换器条目：仅在 showAccountSwitcher 开启时显示
            AnimatedVisibility(
                visible = AllSettings.showAccountSwitcher.getValue()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .clickable(onClick = onToggleAccountSwitcher),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "👤 ${stringResource(R.string.account_switcher_title)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CustomAnimatedVisibility(
    visible: Boolean,
    content: @Composable (AnimatedVisibilityScope.() -> Unit)
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandIn(expandFrom = Alignment.CenterStart) + fadeIn(),
        exit = shrinkOut(shrinkTowards = Alignment.CenterStart) + fadeOut(),
        content = content
    )
}
