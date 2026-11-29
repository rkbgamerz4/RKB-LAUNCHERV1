/*
 * RKB LAUNCHER - reference-style Instances screen (search / sort / loader filter / New / empty state).
 * Reuses Zalith's real instance list item and rename/copy/delete/export actions. GPLv3.
 */
package com.movtery.zalithlauncher.ui.screens.content

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.addons.modloader.ModLoader
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.VersionComparator
import com.movtery.zalithlauncher.game.version.installed.VersionType
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.ui.base.BaseScreen
import com.movtery.zalithlauncher.ui.screens.NormalNavKey
import com.movtery.zalithlauncher.ui.screens.content.elements.VersionItemLayout
import com.movtery.zalithlauncher.ui.screens.content.elements.VersionsOperation
import com.movtery.zalithlauncher.viewmodel.ErrorViewModel
import com.movtery.zalithlauncher.viewmodel.ScreenBackStackViewModel

private const val LOADER_ALL = "ALL"
private const val LOADER_VANILLA = "VANILLA"

@Composable
fun RkbInstancesScreen(
    backScreenViewModel: ScreenBackStackViewModel,
    navigateToVersions: (Version) -> Unit,
    navigateToExport: (Version) -> Unit,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val allVersions by VersionsManager.versions.collectAsStateWithLifecycle()
    val current by VersionsManager.currentVersion.collectAsStateWithLifecycle()

    var query by remember { mutableStateOf("") }
    var sort by remember { mutableIntStateOf(0) } // 0 default order, 1 name A-Z, 2 name Z-A
    var loaderChoice by remember { mutableStateOf(LOADER_ALL) }
    var resortKey by remember { mutableIntStateOf(0) }
    var operation by remember { mutableStateOf<VersionsOperation>(VersionsOperation.None) }

    LaunchedEffect(Unit) {
        if (!VersionsManager.isRefreshing.value) VersionsManager.refresh("RkbInstancesScreen")
    }

    val shown = remember(allVersions, query, sort, loaderChoice, resortKey) {
        allVersions
            .filter { v ->
                when (loaderChoice) {
                    LOADER_ALL -> true
                    LOADER_VANILLA -> v.versionType == VersionType.VANILLA
                    else -> v.getVersionInfo()?.loaderInfos?.any { it.loader.name == loaderChoice } == true
                }
            }
            .filter { v -> query.isBlank() || v.getVersionName().contains(query.trim(), ignoreCase = true) }
            .let { list ->
                when (sort) {
                    1 -> list.sortedBy { it.getVersionName().lowercase() }
                    2 -> list.sortedByDescending { it.getVersionName().lowercase() }
                    else -> list.sortedWith(VersionComparator)
                }
            }
    }

    BaseScreen(
        screenKey = NormalNavKey.VersionsManager,
        currentKey = backScreenViewModel.mainScreen.currentKey
    ) { _ ->
        VersionsOperation(
            versionsOperation = operation,
            updateVersionsOperation = { operation = it },
            submitError = submitError
        )

        var searchOpen by remember { mutableStateOf(false) }
        val searchFocus = remember { FocusRequester() }
        val glass = scheme.surface.copy(alpha = RkbTokens.GlassAlpha)

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Compact header: search icon in the left corner, tiny "+" in the right corner.
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (searchOpen) {
                    IconButton(onClick = { searchOpen = false; query = "" }, modifier = Modifier.size(36.dp)) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Close search")
                    }
                    Surface(
                        modifier = Modifier.weight(1f).height(36.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = glass,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) Text("Search instances", color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                                    cursorBrush = SolidColor(scheme.primary),
                                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocus)
                                )
                            }
                        }
                    }
                    LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
                } else {
                    IconButton(onClick = { searchOpen = true }, modifier = Modifier.size(36.dp)) {
                        Icon(painterResource(R.drawable.ic_search), contentDescription = "Search instances")
                    }
                    Text("Instances", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
                    RkbFilterMenu(
                        sort = sort, onSort = { sort = it },
                        loaderChoice = loaderChoice, onLoader = { loaderChoice = it }
                    )
                }
                FilledIconButton(
                    onClick = { backScreenViewModel.navigateToNewInstance() },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = "New instance", modifier = Modifier.size(20.dp))
                }
            }

            if (shown.isNotEmpty()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 300.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(shown, key = { it.toString() }) { version ->
                        VersionItemLayout(
                            modifier = Modifier.fillMaxWidth(),
                            version = version,
                            selected = version == current,
                            submitError = submitError,
                            influencedByBackground = false,
                            color = glass,
                            onSelected = {
                                if (version != current && !VersionsManager.saveVersion(version)) {
                                    operation = VersionsOperation.InvalidDelete(version)
                                }
                            },
                            onSettingsClick = { navigateToVersions(version) },
                            onRenameClick = { operation = VersionsOperation.Rename(version) },
                            onCopyClick = { operation = VersionsOperation.Copy(version) },
                            onExportClick = { navigateToExport(version) },
                            onDeleteClick = { operation = VersionsOperation.Delete(version) },
                            onPinned = { resortKey++ }
                        )
                    }
                }
            } else {
                RkbGlassCard(Modifier.fillMaxWidth()) {
                    if (allVersions.isEmpty()) {
                        Text("No instances yet", style = MaterialTheme.typography.titleMedium)
                        Text("Tap + to create your first Minecraft instance.", color = scheme.onSurfaceVariant)
                    } else {
                        Text("No matching instances", style = MaterialTheme.typography.titleMedium)
                        Text("Change the search text or the filter.", color = scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Single small filter button: sort order and loader filter in one menu. */
@Composable
private fun RkbFilterMenu(sort: Int, onSort: (Int) -> Unit, loaderChoice: String, onLoader: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val active = sort != 0 || loaderChoice != LOADER_ALL
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(36.dp)) {
            Icon(
                painterResource(R.drawable.ic_filter_alt_outlined), contentDescription = "Filter and sort",
                tint = if (active) MaterialTheme.colorScheme.primary else LocalContentColor.current
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf("Default order", "Name A-Z", "Name Z-A").forEachIndexed { i, label ->
                DropdownMenuItem(
                    text = { Text(label, fontWeight = if (sort == i) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { onSort(i); open = false }
                )
            }
            HorizontalDivider()
            val loaders = listOf("All loaders" to LOADER_ALL, "Vanilla" to LOADER_VANILLA) +
                ModLoader.entries.filter { it.isLoader }.map { it.displayName to it.name }
            loaders.forEach { (label, id) ->
                DropdownMenuItem(
                    text = { Text(label, fontWeight = if (loaderChoice == id) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { onLoader(id); open = false }
                )
            }
        }
    }
}
