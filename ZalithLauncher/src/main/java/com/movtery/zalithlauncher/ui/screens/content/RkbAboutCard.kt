/*
 * RKB LAUNCHER - About header (reference: About screen).
 * Only real data is shown: version and package come from BuildConfig / the running app, the features
 * list names things the launcher really does, and the only links are the two official RKB links.
 * The upstream credits and open-source licenses stay below this block in the existing About screen
 * (required by the GPLv3 attribution terms).
 */
package com.movtery.zalithlauncher.ui.screens.content

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.BuildConfig
import com.movtery.zalithlauncher.R

private const val DISCORD_URL = "https://discord.gg/sZHZ3KS2EV"
private const val YOUTUBE_URL = "https://youtube.com/@rkblauncher?si=S7KjI74OPglaU6FZ"

@Composable
fun RkbAboutCard(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val open: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }

    val brand: @Composable (Modifier) -> Unit = { mod ->
        RkbGlassCard(mod) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.rkb_logo), "ORBIT Launcher", Modifier.height(52.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("ORBIT Launcher", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                    Text("Play \u2022 Explore \u2022 Enjoy", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                }
            }
            Text(
                "A Minecraft: Java Edition launcher for Android, built on Zalith Launcher 2.",
                style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant
            )
            Text("Made by RKB Studio", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
        }
    }
    val info: @Composable (Modifier) -> Unit = { mod ->
        RkbGlassCard(mod) {
            Text("App Information", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            listOf(
                "App Name" to "ORBIT Launcher",
                "Version" to BuildConfig.VERSION_NAME,
                "Version code" to BuildConfig.VERSION_CODE.toString(),
                "Package" to context.packageName,
                "Platform" to "Android ${android.os.Build.VERSION.RELEASE}"
            ).forEach { (k, v) ->
                Row(Modifier.fillMaxWidth()) {
                    Text(k, Modifier.width(96.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    Text(v, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                }
            }
        }
    }
    val features: @Composable (Modifier) -> Unit = { mod ->
        RkbGlassCard(mod) {
            Text("Features", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            listOf(
                "Microsoft, Ely.by and offline accounts",
                "Vanilla, Fabric, Forge, NeoForge and Quilt",
                "Mods, modpacks, resource packs, shaders and worlds",
                "Pojav controls compatibility",
                "Discord Rich Presence",
                "Custom backgrounds"
            ).forEach { Text("\u2713  $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
    val links: @Composable (Modifier) -> Unit = { mod ->
        RkbGlassCard(mod) {
            Text("Quick Links", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            RkbLinkRow("Join Our Discord", "Get support & updates") { open(DISCORD_URL) }
            RkbLinkRow("Visit Our YouTube", "Watch tutorials & more") { open(YOUTUBE_URL) }
        }
    }
    val team: @Composable (Modifier) -> Unit = { mod ->
        RkbGlassCard(mod) {
            Text("Our Team", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("RKB Studio", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text("Developer & Creator", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            Text("Thanks for using ORBIT Launcher!", style = MaterialTheme.typography.bodySmall)
        }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth >= 720.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    brand(Modifier.fillMaxWidth()); team(Modifier.fillMaxWidth())
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    info(Modifier.fillMaxWidth()); features(Modifier.fillMaxWidth())
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    links(Modifier.fillMaxWidth())
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                brand(Modifier.fillMaxWidth()); links(Modifier.fillMaxWidth()); info(Modifier.fillMaxWidth())
                features(Modifier.fillMaxWidth()); team(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun RkbLinkRow(title: String, subtitle: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainerHigh.copy(alpha = 0.5f)
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            Text("\u203A", style = MaterialTheme.typography.headlineSmall, color = scheme.primary)
        }
    }
}
