package com.movtery.zalithlauncher.ui.screens.content.settings

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R

/** Set to the owner's invite link to show the Discord button; no link is configured in the project. */
private const val OWNER_DISCORD_URL = ""

@Composable
internal fun ArvexAboutHeader(
    modifier: Modifier = Modifier,
    openLicense: (raw: Int) -> Unit,
    openLink: (url: String) -> Unit
) {
    val context = LocalContext.current
    val version = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    val debug = remember(context) {
        context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                modifier = Modifier.weight(1f),
                text = buildAnnotatedString {
                    append("ABOUT ")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)) {
                        append("ARVEX")
                    }
                    append(" LAUNCHER")
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Pill("v$version")
        }
        BoxWithConstraints {
            if (maxWidth >= 520.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IdentityCard(Modifier.weight(0.42f), version, debug)
                    Credits(Modifier.weight(0.58f), openLicense, openLink)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    IdentityCard(Modifier.fillMaxWidth(), version, debug)
                    Credits(Modifier.fillMaxWidth(), openLicense, openLink)
                }
            }
        }
    }
}

@Composable
private fun IdentityCard(modifier: Modifier, version: String, debug: Boolean) {
    Panel(modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                modifier = Modifier.size(132.dp),
                painter = painterResource(R.drawable.arvex_icon_foreground),
                contentDescription = "ARVEX logo"
            )
            Text("ARVEX", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black)
            Text(
                "Launcher",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text("Play Minecraft. Your Way.", style = MaterialTheme.typography.bodyMedium)
            Panel(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Version", style = MaterialTheme.typography.labelMedium)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(version, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (debug) Pill("Debug")
                    }
                    Text(
                        "A modern, fast and lightweight Minecraft launcher for Android.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
private fun Credits(modifier: Modifier, openLicense: (Int) -> Unit, openLink: (String) -> Unit) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeading("01", "Owner & Lead Developer")
        Panel(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    modifier = Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)),
                    painter = painterResource(R.drawable.img_owner_rkb),
                    contentDescription = null
                )
                Column(Modifier.weight(1f)) {
                    Text("RKB_GAMERZ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "OWNER & LEAD DEVELOPER",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Building a better launcher for the Minecraft community.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (OWNER_DISCORD_URL.isNotEmpty()) {
                        OutlinedButton(onClick = { openLink(OWNER_DISCORD_URL) }) { Text("Discord") }
                    }
                }
            }
        }
        SectionHeading("02", "Open Source Attributions", "GPLv3")
        Attribution(
            icon = R.drawable.img_launcher,
            title = "Zalith Launcher 2",
            credit = "MovTery and contributors \u00b7 GPLv3",
            text = "The open-source launcher that ARVEX is based on.",
            onClick = { openLink("https://github.com/ZalithLauncher/ZalithLauncher2") }
        )
        Attribution(
            icon = R.drawable.img_minecraft,
            title = "PojavLauncher",
            credit = "PojavLauncher Team \u00b7 Boardwalk by zhuowei \u00b7 LGPLv3 (tap for license)",
            text = "Open-source Minecraft: Java Edition launcher for Android, built on the Boardwalk " +
                    "concept. ARVEX includes code derived from it.",
            onClick = { openLicense(R.raw.lgpl_3_license) }
        )
    }
}

@Composable
private fun Attribution(icon: Int, title: String, credit: String, text: String, onClick: () -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.clickable(onClick = onClick).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Image(modifier = Modifier.size(48.dp), painter = painterResource(icon), contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(credit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun ArvexAboutFooter(modifier: Modifier = Modifier) {
    Panel(modifier.fillMaxWidth()) {
        Text(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            text = "Made with \u2665 by ARVEX\nFor the Minecraft Community",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SectionHeading(number: String, title: String, trailing: String? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Pill(number)
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
        trailing?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun Pill(text: String) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
        Text(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            text = text,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun Panel(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        content = content
    )
}
