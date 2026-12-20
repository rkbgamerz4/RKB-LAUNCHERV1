package com.movtery.zalithlauncher.ui.screens.game.elements

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.game.account.getAccountTypeName
import com.movtery.zalithlauncher.game.account.wardrobe.SkinModelType
import com.movtery.zalithlauncher.ui.components.ModelAnimation
import com.movtery.zalithlauncher.ui.components.SkinPreview3D
import com.movtery.zalithlauncher.utils.animation.getAnimateTween

/**
 * 显示已保存 Minecraft 账号的浮动账号切换器
 * 以卡片网格形式展示每个账号的完整 3D 皮肤预览
 */
@Composable
fun AccountSwitcher(
    modifier: Modifier = Modifier,
    currentAccount: Account? = AccountsManager.currentAccountFlow.value,
    onAccountSelected: (Account) -> Unit = {},
    showClose: Boolean = true,
) {
    val accounts = AccountsManager.accountsFlow.value

    // 卡片网格的固定列数（最多 3 列）
    val columns = if (accounts.size >= 3) 3 else accounts.size.coerceAtLeast(1)
    val cardWidth = if (columns >= 3) 120.dp else 160.dp
    val cardHeight = 120.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.9f)),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 账号卡片网格 - 使用单个 Column 实现网格布局
        if (accounts.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(accounts.size * (cardHeight + 16.dp).coerceAtLeast(300.dp)),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                accounts.forEach { account ->
                    AccountCard(
                        account = account,
                        currentAccount = currentAccount,
                        onSelect = onAccountSelected,
                        cardWidth = cardWidth,
                        cardHeight = cardHeight
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(all = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No saved accounts",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.7f)
                )
            }
        }
    }
}

/**
 * 单个账号卡片：显示完整 3D 皮肤预览 + 用户名 + 账号类型
 */
@Composable
fun AccountCard(
    modifier: Modifier = Modifier,
    account: Account,
    currentAccount: Account?,
    onSelect: (Account) -> Unit,
    cardWidth: Dp,
    cardHeight: Dp,
) {
    val isCurrent = currentAccount?.uniqueUUID == account.uniqueUUID
    val scale = remember { Animatable(initialValue = if (isCurrent) 1f else 0.95f) }
    LaunchedEffect(isCurrent) {
        scale.animateTo(
            targetValue = if (isCurrent) 1f else 0.95f,
            animationSpec = getAnimateTween()
        )
    }

    // 卡片点击：选中该账号并关闭切换器
    val onCardClick = {
        onSelect(account)
    }

    Card(
        modifier = Modifier
            .size(cardWidth, cardHeight)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clickable(onClick = onCardClick),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(if (isCurrent) 8.dp else 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.Black.copy(alpha = 0.6f),
            pressedContainerColor = Color.Black.copy(alpha = 0.8f)
        )
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .padding(all = 8.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Full-body 3D 皮肤预览
            SkinPreview3D(
                skinFile = account.getSkinFile().takeIf { it.exists() },
                capeFile = null,
                modelType = account.skinModelType,
                animation = ModelAnimation.NewIdle,
                azimuth = -35,
                pitch = 10,
                interactionEnabled = false,
                modifier = Modifier
                    .fillMaxSize()
                    .height(cardHeight * 0.6f)
            )

            // 用户名
            Text(
                modifier = Modifier
                    .wrapContentSize(align = Alignment.CenterHorizontally)
                    .padding(top = 4.dp),
                text = account.username,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1
            )

            // 账号类型标签
            Text(
                modifier = Modifier
                    .wrapContentSize(align = Alignment.CenterHorizontally)
                    .padding(top = 2.dp),
                text = getAccountTypeName(account),
                style = MaterialTheme.typography.bodySmall,
                color = when (isCurrent) {
                    true -> Color.Blue
                    false -> Color.Gray
                }
            )

            // 选中指示器
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(Color.Blue, MaterialTheme.shapes.small)
                )
            }
        }
    }
}
