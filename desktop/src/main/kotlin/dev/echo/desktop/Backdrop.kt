package dev.echo.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkImage
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.max
import kotlin.math.roundToInt

/** The picture behind the app: a file in the data folder, or null for plain. Saved by Main. */
object BackdropImage {
    var path by mutableStateOf<String?>(null)

    /** Bumped when a new picture replaces one with the same name (backdrop.jpg over backdrop.jpg). */
    internal var revision by mutableIntStateOf(0)

    /** Whether a picture is actually on screen: set, found and decoded. The rail turns see-through then. */
    var showing by mutableStateOf(false)
        internal set
}

/** Keeping the chosen picture in the data folder, as backdrop.<ext>, one at a time. */
internal object BackdropFiles {
    val extensions = listOf("jpg", "jpeg", "png", "webp", "bmp")

    fun isPicture(file: File) = file.extension.lowercase() in extensions

    /** Copies [source] into [dir] as backdrop.<ext>, removing the previous one. Returns the copy. */
    fun install(source: File, dir: File): File {
        dir.mkdirs()
        val ext = source.extension.lowercase().ifEmpty { "jpg" }
        // Through a temporary file first: the source may be the current backdrop itself.
        val temp = File(dir, "backdrop.tmp")
        Files.copy(source.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING)
        clear(dir)
        val target = File(dir, "backdrop.$ext")
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return target
    }

    /** Deletes every backdrop.* in [dir]. */
    fun clear(dir: File) {
        dir.listFiles { f -> f.isFile && f.nameWithoutExtension == "backdrop" && f.extension != "tmp" }
            ?.forEach { it.delete() }
    }
}

/** Decoded pictures, once per file: a big photo takes a moment and some memory, so only the last one is kept. */
internal object BackdropDecoder {
    /** Long side, in pixels: enough for a 2K window; a 48 MP photo would be ten times more memory for nothing. */
    const val MAX_SIDE = 2560

    private var cached: Pair<String, ImageBitmap>? = null

    private fun keyOf(file: File) = "${file.absolutePath}|${file.lastModified()}|${file.length()}"

    /** What's already decoded for [path], without waiting. */
    @Synchronized
    fun peek(path: String?): ImageBitmap? {
        if (path == null) return null
        val c = cached ?: return null
        return c.second.takeIf { c.first == keyOf(File(path)) }
    }

    /** Decodes [path], or gives the copy from last time. Slow: call off the main thread. */
    fun load(path: String?): ImageBitmap? {
        if (path == null) return null
        peek(path)?.let { return it }
        val file = File(path)
        val bitmap = decode(file) ?: return null
        remember(file, bitmap)
        return bitmap
    }

    @Synchronized
    fun remember(file: File, bitmap: ImageBitmap) {
        cached = keyOf(file) to bitmap
    }

    /** The picture in [file], no larger than [maxSide] on its long side; null if it's missing or not a picture. */
    fun decode(file: File, maxSide: Int = MAX_SIDE): ImageBitmap? = runCatching {
        if (!file.isFile) return null
        val image = SkImage.makeFromEncoded(file.readBytes())
        try {
            val w = image.width
            val h = image.height
            if (w <= 0 || h <= 0) return null
            val scale = minOf(1f, maxSide.toFloat() / max(w, h))
            val tw = max(1, (w * scale).roundToInt())
            val th = max(1, (h * scale).roundToInt())
            val bitmap = Bitmap()
            bitmap.allocN32Pixels(tw, th, true)
            Canvas(bitmap).use { canvas ->
                canvas.drawImageRect(
                    image,
                    Rect.makeWH(w.toFloat(), h.toFloat()),
                    Rect.makeWH(tw.toFloat(), th.toFloat()),
                    FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                    null,
                    true,
                )
            }
            bitmap.setImmutable()
            bitmap.asComposeImageBitmap()
        } finally {
            image.close()
        }
    }.getOrNull()
}

/** The decoded picture for the current choice; null while decoding, when plain, or if the file is gone. */
@Composable
private fun backdropBitmap(): State<ImageBitmap?> {
    val path = BackdropImage.path
    val revision = BackdropImage.revision
    return produceState(BackdropDecoder.peek(path), path, revision) {
        value = BackdropDecoder.peek(path) ?: withContext(Dispatchers.IO) { BackdropDecoder.load(path) }
    }
}

/** Your own picture behind the whole app, if you chose one in Settings; nothing otherwise. */
@Composable
fun Backdrop() {
    val bitmap by backdropBitmap()
    val showing = bitmap != null
    SideEffect { BackdropImage.showing = showing }
    val haze = LocalHaze.current
    val light = Ink.palette.light
    // Under the glass the picture blurs too: a source of its own, below the pages.
    // Plain (no picture) adds nothing for the glass to draw.
    Box(Modifier.fillMaxSize().then(if (haze != null && showing) Modifier.hazeSource(haze, zIndex = -1f) else Modifier)) {
        Crossfade(bitmap, animationSpec = tween(450), label = "backdrop") { picture ->
            if (picture != null) {
                Box(Modifier.fillMaxSize().testTag("backdrop")) {
                    Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    // A veil in the theme's color, so text reads on any photo.
                    Box(Modifier.fillMaxSize().background(if (light) Color.White.copy(alpha = 0.62f) else Color.Black.copy(alpha = 0.6f)))
                }
            }
        }
    }
}

/**
 * The system's own open-file window, for pictures. Shown from the UI thread: a modal AWT dialog
 * keeps the window's events flowing while it's open, so Echo goes on drawing behind it.
 */
private fun pickPicture(title: String): File? {
    val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? Frame
    val dialog = FileDialog(owner, title, FileDialog.LOAD)
    // Windows filters by this pattern; other systems by the filter below.
    dialog.file = BackdropFiles.extensions.joinToString(";") { "*.$it" }
    dialog.setFilenameFilter { _, name -> BackdropFiles.isPicture(File(name)) }
    dialog.isMultipleMode = false
    try {
        dialog.isVisible = true
        val name = dialog.file ?: return null
        val dir = dialog.directory ?: return null
        return File(dir, name).takeIf { it.isFile && BackdropFiles.isPicture(it) }
    } finally {
        dialog.dispose()
    }
}

/** The Settings row: choose a picture, or go back to plain. */
@Composable
fun BackdropRow() {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val bitmap by backdropBitmap()
    val path = BackdropImage.path
    SettingRow(S.backdropTitle, S.backdropHint) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            bitmap?.let {
                val shape = RoundedCornerShape(8.dp)
                Image(
                    it,
                    null,
                    Modifier.size(64.dp, 40.dp).clip(shape).border(1.dp, Ink.Hairline, shape).testTag("backdrop-thumb"),
                    contentScale = ContentScale.Crop,
                )
            }
            CapsuleButton(S.backdropChoose, enabled = !busy, modifier = Modifier.testTag("backdrop-choose")) {
                scope.launch {
                    val source = pickPicture(S.backdropPickTitle) ?: return@launch
                    busy = true
                    try {
                        val installed = withContext(Dispatchers.IO) {
                            // Decode first: a file that isn't a picture leaves the current one alone.
                            val picture = BackdropDecoder.decode(source) ?: return@withContext null
                            BackdropFiles.install(source, dataDir()).also { BackdropDecoder.remember(it, picture) }
                        }
                        if (installed != null) {
                            BackdropImage.revision++
                            BackdropImage.path = installed.absolutePath
                        }
                    } catch (_: Exception) {
                        // Couldn't copy (disk full, no access): nothing changes.
                    } finally {
                        busy = false
                    }
                }
            }
            if (path != null) {
                CapsuleButton(S.backdropRemove, modifier = Modifier.testTag("backdrop-remove")) {
                    BackdropImage.path = null
                    scope.launch(Dispatchers.IO) { runCatching { BackdropFiles.clear(dataDir()) } }
                }
            }
        }
    }
}
