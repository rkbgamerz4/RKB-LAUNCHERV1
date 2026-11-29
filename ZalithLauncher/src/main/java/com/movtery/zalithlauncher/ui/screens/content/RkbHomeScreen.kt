/*
 * RKB LAUNCHER - reference-style Home (wallpaper banner, version picker, PLAY, RAM/renderer card).
 * Based on Zalith Launcher 2 (GPLv3).
 */
package com.movtery.zalithlauncher.ui.screens.content

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Shadow
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.movtery.zalithlauncher.R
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.setting.AllSettings
import com.movtery.zalithlauncher.utils.platform.getFreeMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun RkbHomeScreen(
    onPlay: () -> Unit,
    onOpenVersions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val version = VersionsManager.currentVersion.collectAsState().value
    val info = version?.getVersionInfo()
    val loaderName = info?.primaryLoader?.loader?.displayName?.takeIf { it.isNotBlank() }
    val mcVersion = info?.minecraftVersion
    // Light text shadow instead of a dark overlay: the background picture stays fully visible.
    val textShadow = Shadow(Color(0xAA000000), Offset(0f, 2f), 8f)

    // The background itself is drawn once, behind every screen (RkbBackdrop).
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Text(
                text = buildAnnotatedString {
                    if (mcVersion != null) {
                        append(mcVersion)
                        if (loaderName != null) {
                            append(" ")
                            withStyle(SpanStyle(color = scheme.primary)) { append(loaderName) }
                        }
                    } else append("No instance")
                },
                style = MaterialTheme.typography.headlineMedium.copy(shadow = textShadow),
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = version?.getVersionName() ?: "Open Instances to choose or create one",
                style = MaterialTheme.typography.bodyMedium.copy(shadow = textShadow),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onPlay,
                    modifier = Modifier.widthIn(min = 140.dp, max = 190.dp).height(44.dp),
                    shape = RoundedCornerShape(22.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_play_arrow_filled), null, Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Launch", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                }
                OutlinedIconButton(
                    onClick = onOpenVersions,
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = IconButtonDefaults.outlinedIconButtonColors(containerColor = Color.White.copy(alpha = 0.16f)),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f))
                ) {
                    Icon(painterResource(R.drawable.ic_settings_filled), contentDescription = "Choose or manage instance", tint = Color.White)
                }
            }
        }
    }
}
