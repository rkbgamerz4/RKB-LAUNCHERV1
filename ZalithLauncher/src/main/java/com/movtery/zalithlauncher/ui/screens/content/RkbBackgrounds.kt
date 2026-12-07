/*
 * RKB LAUNCHER - Background manager.
 *
 * The selection is stored in AllSettings.homeWallpaper (survives restarts):
 *   ""                -> the default RKB background
 *   "builtin:<id>"    -> one of the bundled backgrounds (assets/rkb_backgrounds)
 *   "/abs/path/file"  -> an imported image/GIF/video copied into the app's private storage
 * A selection that points to a missing file falls back to the default and is cleared.
 */
package com.movtery.zalithlauncher.ui.screens.content

import android.content.Context
import android.graphics.BitmapFactory
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.setting.AllSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object RkbBackgrounds {
    /** [focusX]/[focusY] in -1..1: which part of the picture stays visible when it has to be cropped. */
    data class Builtin(val id: String, val label: String, val asset: String, val focusX: Float, val focusY: Float)

    const val DEFAULT_ID = "default"
    private const val PREFIX = "builtin:"
    private const val LEGACY_PREFIX = "rkb_home_wallpaper_"
    private val VIDEO_OR_ANIMATED = setOf("mp4", "webm", "mkv", "3gp", "mov", "gif")

    val builtins = listOf(
        Builtin(DEFAULT_ID, "Default", "default.jpg", 0.15f, -0.2f),
        Builtin("scene", "Overworld", "scene.jpg", 0f, 0.35f),
        Builtin("lake", "Lake", "lake.jpg", 0f, 0.1f),
        Builtin("bee", "Bee", "bee.jpg", 0f, -0.45f),
        Builtin("village", "Village", "village.jpg", 0f, -0.2f),
        Builtin("sunset", "Sunset", "sunset.jpg", 0f, -0.25f),
    )

    sealed interface Source {
        data class Asset(val item: Builtin) : Source
        data class UserFile(val file: File) : Source
    }

    fun valueFor(item: Builtin) = if (item.id == DEFAULT_ID) "" else PREFIX + item.id
    fun valueFor(file: File) = file.absolutePath

    private fun defaultItem() = builtins.first { it.id == DEFAULT_ID }

    /** Resolves a stored setting to something drawable; never throws, never returns a missing file. */
    fun resolve(setting: String): Source = when {
        setting.isBlank() -> Source.Asset(defaultItem())
        setting.startsWith(PREFIX) ->
            builtins.firstOrNull { it.id == setting.removePrefix(PREFIX) }?.let { Source.Asset(it) } ?: Source.Asset(defaultItem())
        else -> File(setting).takeIf { it.isFile && it.length() > 0 }?.let { Source.UserFile(it) } ?: Source.Asset(defaultItem())
    }

    /** True when the stored value points to something that no longer exists. */
    fun isStale(setting: String): Boolean = when {
        setting.isBlank() -> false
        setting.startsWith(PREFIX) -> builtins.none { it.id == setting.removePrefix(PREFIX) }
        else -> !File(setting).isFile
    }

    fun importDir(context: Context): File = File(context.filesDir, "rkb_backgrounds").apply { mkdirs() }

    /** Imported backgrounds, newest first (includes ones saved by the previous single-wallpaper feature). */
    fun listImported(context: Context): List<File> {
        val current = importDir(context).listFiles().orEmpty().filter { it.isFile }
        val legacy = context.filesDir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(LEGACY_PREFIX) }
        return (current + legacy).sortedByDescending { it.lastModified() }
    }

    fun isVideoOrAnimated(file: File) = file.extension.lowercase() in VIDEO_OR_ANIMATED

    fun importFrom(context: Context, uri: android.net.Uri): File? = runCatching {
        val mime = context.contentResolver.getType(uri)
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "jpg"
        val dest = File(importDir(context), "bg_" + System.currentTimeMillis() + "." + ext)
        val input = context.contentResolver.openInputStream(uri) ?: error("cannot open file")
        input.use { ins -> dest.outputStream().use { out -> ins.copyTo(out) } }
        if (dest.length() == 0L) { dest.delete(); null } else dest
    }.getOrNull()

    fun delete(file: File) { runCatching { file.delete() } }

    /** Decodes a bundled image, optionally down-sampled so that its longest side is >= [maxSide]. */
    fun decodeAsset(context: Context, name: String, maxSide: Int = 0): ImageBitmap? = runCatching {
        val opts = BitmapFactory.Options()
        if (maxSide > 0) {
            opts.inJustDecodeBounds = true
            context.assets.open("rkb_backgrounds/$name").use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxSide) sample *= 2
            opts.inJustDecodeBounds = false
            opts.inSampleSize = sample
        }
        context.assets.open("rkb_backgrounds/$name").use { BitmapFactory.decodeStream(it, null, opts) }?.asImageBitmap()
    }.getOrNull()

    fun decodeFile(file: File, maxSide: Int): ImageBitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.absolutePath, o2)?.asImageBitmap()
    }.getOrNull()
}

/** Draws a background source filling [modifier]; bundled images keep their focal point when cropped. */
@Composable
fun RkbBackgroundImage(source: RkbBackgrounds.Source, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    when (source) {
        is RkbBackgrounds.Source.Asset -> {
            val bmp by produceState<ImageBitmap?>(null, source.item.asset) {
                value = withContext(Dispatchers.IO) { RkbBackgrounds.decodeAsset(context, source.item.asset) }
            }
            bmp?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    modifier = modifier,
                    contentScale = ContentScale.Crop,
                    alignment = BiasAlignment(source.item.focusX, source.item.focusY),
                    filterQuality = FilterQuality.High
                )
            }
        }
        is RkbBackgrounds.Source.UserFile -> RkbWallpaperView(file = source.file, modifier = modifier)
    }
}

@Composable
private fun RkbBackgroundThumb(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(96.dp).clickable(onClick = onClick)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = scheme.surfaceContainerHigh.copy(alpha = 0.5f),
            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) scheme.primary else scheme.outline.copy(alpha = 0.4f))
        ) {
            Box(Modifier.size(96.dp, 60.dp).clip(RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { content() }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Settings card: pick a built-in background, import a new one, reuse an earlier import. */
@Composable
fun RkbBackgroundManagerCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val setting = AllSettings.homeWallpaper.state
    val selected = RkbBackgrounds.resolve(setting)
    var refresh by remember { mutableIntStateOf(0) }
    val imported = remember(refresh, setting) { RkbBackgrounds.listImported(context) }
    var importFailed by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val file = withContext(Dispatchers.IO) { RkbBackgrounds.importFrom(context, uri) }
            importFailed = file == null
            if (file != null) { AllSettings.homeWallpaper.save(RkbBackgrounds.valueFor(file)); refresh++ }
        }
    }

    RkbGlassCard(modifier.fillMaxWidth()) {
        Text("Background", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Pick a built-in background or import your own image, GIF or video. Your choice is kept after restarting.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RkbBackgrounds.builtins.forEach { item ->
                val isSel = selected is RkbBackgrounds.Source.Asset && selected.item.id == item.id
                RkbBackgroundThumb(item.label, isSel, { AllSettings.homeWallpaper.save(RkbBackgrounds.valueFor(item)) }) {
                    val bmp by produceState<ImageBitmap?>(null, item.asset) {
                        value = withContext(Dispatchers.IO) { RkbBackgrounds.decodeAsset(context, item.asset, 240) }
                    }
                    bmp?.let {
                        Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                            alignment = BiasAlignment(item.focusX, item.focusY))
                    }
                }
            }
            imported.forEach { file ->
                val isSel = selected is RkbBackgrounds.Source.UserFile && selected.file == file
                RkbBackgroundThumb("Imported", isSel, { AllSettings.homeWallpaper.save(RkbBackgrounds.valueFor(file)) }) {
                    if (RkbBackgrounds.isVideoOrAnimated(file)) {
                        Text(file.extension.uppercase(), style = MaterialTheme.typography.labelLarge)
                    } else {
                        val bmp by produceState<ImageBitmap?>(null, file.absolutePath) {
                            value = withContext(Dispatchers.IO) { RkbBackgrounds.decodeFile(file, 240) }
                        }
                        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    }
                }
            }
            RkbBackgroundThumb("Import", false, {
                importFailed = false
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            }) { Text("+", style = MaterialTheme.typography.headlineMedium) }
        }
        if (importFailed) {
            Text("That file could not be imported.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (selected is RkbBackgrounds.Source.UserFile) {
            OutlinedButton(onClick = {
                RkbBackgrounds.delete(selected.file)
                AllSettings.homeWallpaper.reset()
                refresh++
            }) { Text("Remove this imported background") }
        }
    }
}
