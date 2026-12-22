package dev.echo.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Library
import dev.echo.player.data.PlayStat
import dev.echo.player.sync.Account
import dev.echo.player.sync.CloudSync
import dev.echo.player.sync.LocalProfile
import dev.echo.player.sync.LocalProfileState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

/**
 * You: name and avatar (a file in the data folder). Saved by Main; signed in, kept in the
 * account as well (see [DeviceProfile]). Edits go through [rename], [newPicture] and
 * [removePicture], which note when they happened: the newest edit, here or elsewhere, wins.
 */
object Me {
    var name by mutableStateOf("")
    var avatar by mutableStateOf<String?>(null)
    /** Which picture [avatar] is: new with every picture, so devices know when theirs is out of date. */
    var avatarId by mutableStateOf<String?>(null)
    /** When the profile was last edited, on any device (ms); 0: not since profiles synced. */
    var changedAt by mutableStateOf(0L)

    /** Every edit made here, for the account to pick up. */
    val edits = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun rename(to: String) {
        if (to == name) return
        name = to
        edited()
    }

    fun newPicture(path: String) {
        Avatars.version++
        avatar = path
        avatarId = java.util.UUID.randomUUID().toString()
        edited()
    }

    fun removePicture() {
        avatar = null
        avatarId = null
        edited()
    }

    private fun edited() {
        changedAt = System.currentTimeMillis()
        edits.tryEmit(Unit)
    }
}

/** The profile as [CloudSync] sees it: [Me], with the picture as a file in [dir]. */
internal class DeviceProfile(private val dir: File) : LocalProfile {
    override val edits: kotlinx.coroutines.flow.Flow<Any?> = Me.edits

    override fun current() = LocalProfileState(Me.name, Me.avatar?.let { Me.avatarId }, Me.changedAt)

    override fun avatarForUpload(): ByteArray? {
        val file = Me.avatar?.let(::File)?.takeIf { it.isFile } ?: return null
        val image = Avatars.decode(file) ?: return null
        return Avatars.jpeg(image)
    }

    override fun adopt(name: String, avatarId: String?, avatar: ByteArray?, changedAt: Long) = onUi {
        Me.name = nameInput(name)
        when {
            avatarId == null -> {
                val old = Me.avatar
                Me.avatar = null
                old?.let(::File)?.takeIf { it.name == Avatars.FILE }?.delete()
            }
            avatar != null -> Avatars.decode(avatar)?.let { image ->
                val saved = Avatars.save(Avatars.square(image), dir)
                Avatars.version++
                Me.avatar = saved.absolutePath
            }
        }
        Me.avatarId = if (Me.avatar == null) null else avatarId
        Me.changedAt = changedAt
    }

    override fun startFrom(name: String?, picture: ByteArray?) = onUi {
        if (name != null && Me.name.isBlank()) Me.rename(nameInput(name))
        val image = picture?.let(Avatars::decode)
        if (image != null && Me.avatar == null) Me.newPicture(Avatars.save(Avatars.square(image), dir).absolutePath)
    }

    /** The profile is Compose state: changed on the UI thread, waited for here. */
    private fun onUi(block: () -> Unit) {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) block()
        else javax.swing.SwingUtilities.invokeAndWait(block)
    }
}

/** The longest name the field takes. */
internal const val NAME_MAX = 32

/** The letter that stands for [name] when there is no picture: its first letter or digit, in capitals. */
internal fun initialOf(name: String): String? {
    var i = 0
    while (i < name.length) {
        val cp = name.codePointAt(i)
        if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp)).uppercase()
        i += Character.charCount(cp)
    }
    return null
}

/** What the name field keeps of what was typed or pasted: one line, at most [NAME_MAX] characters. */
internal fun nameInput(text: String): String = oneLine(text).trimStart().take(NAME_MAX)

/**
 * The avatar file: any picture you choose becomes a square [SIZE]-pixel PNG in the data folder,
 * so the original can move or vanish and the app never decodes a 20-megapixel photo for a 44 dp tile.
 *
 * Sharpness: shrinking is done by area averaging (every source pixel counts, so fine detail
 * turns into the right shade instead of jagged steps), both when the file is made and again
 * for the exact pixel size it is shown at, so the screen draws it 1:1 and never samples it down.
 */
internal object Avatars {
    /** Big enough for the 120 dp picture on a 200% screen. */
    const val SIZE = 512
    const val FILE = "avatar.png"

    /** Bumped on every new picture, so one at the same path is read again. */
    var version by mutableIntStateOf(0)

    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    /** The pictures the file picker offers. */
    val extensions = listOf("jpg", "jpeg", "png", "webp", "bmp")

    /** Any picture Java or Skia can read (Skia covers WebP and CMYK JPEGs); null if neither can. */
    fun decode(file: File): BufferedImage? = runCatching { decode(file.readBytes()) }.getOrNull()

    fun decode(bytes: ByteArray): BufferedImage? {
        runCatching { ImageIO.read(java.io.ByteArrayInputStream(bytes)) }.getOrNull()?.let { return it }
        return runCatching {
            val skia = org.jetbrains.skia.Image.makeFromEncoded(bytes)
            skia.toComposeImageBitmap().toAwtImage()
        }.getOrNull()
    }

    /**
     * [image] as a JPEG for the account: small enough to send (tens of KB at 512 px), sharp
     * enough to look the same. Transparent parts land on black, like the app's background.
     */
    fun jpeg(image: BufferedImage, quality: Float = 0.9f): ByteArray {
        val rgb = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
        val g = rgb.createGraphics()
        try {
            g.color = java.awt.Color.BLACK
            g.fillRect(0, 0, image.width, image.height)
            g.drawImage(image, 0, 0, null)
        } finally {
            g.dispose()
        }
        val writer = ImageIO.getImageWritersByFormatName("jpg").next()
        val out = java.io.ByteArrayOutputStream()
        try {
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                val params = writer.defaultWriteParam.apply {
                    compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality
                }
                writer.write(null, javax.imageio.IIOImage(rgb, null, null), params)
            }
        } finally {
            writer.dispose()
        }
        return out.toByteArray()
    }

    /**
     * The middle square of [src], scaled to [size]×[size]: shrunk by area averaging,
     * enlarged (a picture smaller than [size]) bicubically.
     */
    fun square(src: BufferedImage, size: Int = SIZE): BufferedImage {
        val side = minOf(src.width, src.height)
        val x0 = (src.width - side) / 2
        val y0 = (src.height - side) / 2
        return if (side >= size) shrink(src, x0, y0, side, size)
        else enlarge(src.getSubimage(x0, y0, side, side), size)
    }

    /**
     * The [side]-pixel square at ([x0], [y0]) of [src] averaged down to [size] pixels: each output
     * pixel is the mean of exactly the source area it covers (alpha-weighted), read one row at a time.
     */
    private fun shrink(src: BufferedImage, x0: Int, y0: Int, side: Int, size: Int): BufferedImage {
        // Where each source column or row lands: its first output cell and how much of it falls there;
        // the rest (a source pixel is never wider than an output one) falls in the next cell.
        val cell = IntArray(side)
        val first = FloatArray(side)
        for (s in 0 until side) {
            val start = s.toDouble() * size / side
            val end = (s + 1).toDouble() * size / side
            val o = start.toInt().coerceAtMost(size - 1)
            cell[s] = o
            first[s] = ((minOf(end, o + 1.0) - start) * side / size).toFloat()
        }
        // a, r·a, g·a, b·a and the weight, per output pixel.
        val acc = FloatArray(size * size * 5)
        val row = IntArray(side)
        for (sy in 0 until side) {
            src.getRGB(x0, y0 + sy, side, 1, row, 0, side)
            val oy = cell[sy]
            val wy0 = first[sy]
            val wy1 = 1f - wy0
            for (sx in 0 until side) {
                val argb = row[sx]
                val a = (argb ushr 24) / 255f
                val r = (argb shr 16 and 0xff) * a
                val g = (argb shr 8 and 0xff) * a
                val b = (argb and 0xff) * a
                val ox = cell[sx]
                val wx0 = first[sx]
                val wx1 = 1f - wx0
                add(acc, (oy * size + ox) * 5, wx0 * wy0, a, r, g, b)
                if (wx1 > 1e-6f && ox + 1 < size) add(acc, (oy * size + ox + 1) * 5, wx1 * wy0, a, r, g, b)
                if (wy1 > 1e-6f && oy + 1 < size) {
                    add(acc, ((oy + 1) * size + ox) * 5, wx0 * wy1, a, r, g, b)
                    if (wx1 > 1e-6f && ox + 1 < size) add(acc, ((oy + 1) * size + ox + 1) * 5, wx1 * wy1, a, r, g, b)
                }
            }
        }
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val pixels = IntArray(size * size)
        for (i in pixels.indices) {
            val k = i * 5
            val w = acc[k + 4]
            val a = if (w > 0f) acc[k] / w else 0f
            pixels[i] = if (a <= 0f) 0 else {
                fun ch(v: Float) = (v / w / a + 0.5f).toInt().coerceIn(0, 255)
                ((a * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24) or (ch(acc[k + 1]) shl 16) or (ch(acc[k + 2]) shl 8) or ch(acc[k + 3])
            }
        }
        out.setRGB(0, 0, size, size, pixels, 0, size)
        return out
    }

    private fun add(acc: FloatArray, k: Int, w: Float, a: Float, r: Float, g: Float, b: Float) {
        acc[k] += w * a
        acc[k + 1] += w * r
        acc[k + 2] += w * g
        acc[k + 3] += w * b
        acc[k + 4] += w
    }

    private fun enlarge(src: BufferedImage, size: Int): BufferedImage {
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.drawImage(src, 0, 0, size, size, null)
        } finally {
            g.dispose()
        }
        return out
    }

    /** Writes [image] as [FILE] in [dir], replacing the old one in one step. */
    fun save(image: BufferedImage, dir: File): File {
        dir.mkdirs()
        val target = File(dir, FILE)
        val tmp = File(dir, "$FILE.tmp")
        check(ImageIO.write(image, "png", tmp)) { "no PNG writer" }
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    }

    /** The picture at [source] as your avatar in [dir]; null if it isn't a picture. */
    fun import(source: File, dir: File): File? {
        val image = decode(source) ?: return null
        return save(square(image), dir)
    }

    /**
     * The picture at [path] ready to draw at [px]×[px] screen pixels, read once per size; null if it's
     * gone or not a picture. A file bigger than [px] (any 512 px one; a 256 px one from older versions
     * on a 100–125% screen) is averaged down to exactly [px], so it is drawn 1:1; a smaller one is
     * left as it is and enlarged smoothly when drawn.
     */
    fun load(path: String, version: Int, px: Int): ImageBitmap? {
        val key = key(path, version, px)
        cache[key]?.let { return it }
        val file = File(path)
        if (!file.isFile) return null
        val image = decode(file) ?: return null
        val bitmap = (if (px in 1 until minOf(image.width, image.height)) square(image, px) else image).toComposeImageBitmap()
        // One avatar at a time (at its few sizes): older ones only take memory.
        val owner = key(path, version, 0).substringBeforeLast('|')
        cache.keys.removeAll { it.substringBeforeLast('|') != owner }
        cache[key] = bitmap
        return bitmap
    }

    /** Already read, so the first frame can show it without waiting. */
    fun cached(path: String, version: Int, px: Int): ImageBitmap? = cache[key(path, version, px)]

    private fun key(path: String, version: Int, px: Int) = "$version|$path|$px"
}

/** The avatar's corner: 12 dp at the rail's 44 dp, like the tiles beside it; a sixth of the side when bigger. */
internal fun avatarCorner(size: Dp): Dp = maxOf(12.dp, size / 6)

/** Your avatar, a rounded square: the picture you chose, or the first letter of your name. */
@Composable
fun ProfileAvatar(size: Dp, hovered: Boolean = false) {
    val path = Me.avatar
    val version = Avatars.version
    // Read at exactly the pixels it covers, so it is drawn 1:1.
    val px = with(LocalDensity.current) { size.roundToPx() }
    val picture by produceState(path?.let { Avatars.cached(it, version, px) }, path, version, px) {
        value = path?.let { withContext(Dispatchers.IO) { Avatars.load(it, version, px) } }
    }
    val lift by animateFloatAsState(if (hovered) 1.04f else 1f, Motion.quick(), label = "avatarLift")
    val ring by animateColorAsState(
        if (hovered) Ink.Text.copy(alpha = 0.45f) else Ink.Text.copy(alpha = 0f), Motion.quick(), label = "avatarRing",
    )
    val corner = avatarCorner(size)
    Box(
        Modifier
            .size(size)
            .graphicsLayer { scaleX = lift; scaleY = lift }
            .drawWithContent {
                drawContent()
                // The ring follows the tile's shape, 2 dp outside it.
                val gap = 2.dp.toPx()
                val r = corner.toPx() + gap
                drawRoundRect(
                    ring,
                    topLeft = Offset(-gap, -gap),
                    size = Size(this.size.width + gap * 2, this.size.height + gap * 2),
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(1.5.dp.toPx()),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().clip(RoundedCornerShape(corner)).background(Ink.SurfaceHigh).testTag("avatar"),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = picture
            val letter = initialOf(Me.name)
            when {
                bitmap != null -> Image(
                    bitmap, null,
                    contentScale = ContentScale.Crop,
                    colorFilter = Grayscale,
                    filterQuality = FilterQuality.High,
                    modifier = Modifier.fillMaxSize().testTag("avatar-picture"),
                )
                letter != null -> {
                    val fontSize = with(LocalDensity.current) { (size * 0.42f).toSp() }
                    Text(
                        letter,
                        fontSize = fontSize,
                        fontWeight = FontWeight.Medium,
                        color = Ink.Text,
                        maxLines = 1,
                        modifier = Modifier.testTag("avatar-letter"),
                    )
                }
                else -> Icon(AppIcons.Person, null, Modifier.size(size * 0.5f).testTag("avatar-person"), tint = Ink.Muted)
            }
        }
    }
}

/** How much and whom you listen to, from the library's own counts. */
internal data class Listening(val listens: Int, val topArtists: List<Pair<String, Int>>)

internal fun listening(stats: Collection<PlayStat>, top: Int = 3): Listening {
    val byArtist = HashMap<String, Int>()
    var total = 0
    for (s in stats) {
        if (s.plays <= 0) continue
        total += s.plays
        val artist = s.track.artist.trim()
        if (artist.isNotEmpty()) byArtist[artist] = (byArtist[artist] ?: 0) + s.plays
    }
    val artists = byArtist.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
        .take(top)
        .map { it.key to it.value }
    return Listening(total, artists)
}

/** Your profile: avatar, name, what you listen to, and the account. */
@Composable
fun ProfileScreen(
    library: Library, bottomInset: Dp = 0.dp, cloud: CloudSync? = null, login: Login? = null,
    onRecap: () -> Unit = {},
    onArtist: (String) -> Unit = {},
) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .smoothWheel(scroll)
                .verticalScroll(scroll)
                .padding(start = PagePadding, end = PagePadding, bottom = bottomInset + 32.dp)
                .testTag("profile"),
        ) {
            Column(Modifier.widthIn(max = 640.dp)) {
                LargeTitle(S.profile)
                Identity()

                Spacer(Modifier.height(36.dp))
                YourMusic(library, onRecap, onArtist)

                if (cloud != null && login != null) {
                    Spacer(Modifier.height(28.dp))
                    ProfileGroup(S.account) { AccountCard(cloud, login) }
                }
            }
        }
        PageScrollbar(rememberScrollbarAdapter(scroll), bottomInset)
    }
}

/** The big avatar, the photo buttons and the name. */
@Composable
private fun Identity() {
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val pick: () -> Unit = pick@{
        if (busy) return@pick
        busy = true
        scope.launch {
            try {
                // The picker is modal: it keeps the window painting while it's open.
                val file = pickPicture(S.profilePhotoTitle, Avatars.extensions) ?: return@launch
                val saved = withContext(Dispatchers.IO) { runCatching { Avatars.import(file, dataDir()) }.getOrNull() }
                failed = saved == null
                if (saved != null) Me.newPicture(saved.absolutePath)
            } finally {
                busy = false
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val source = remember { MutableInteractionSource() }
        Box(Modifier.tappable(pressed = 0.97f, source = source, onClick = pick).testTag("profile-avatar")) {
            ProfileAvatar(120.dp, source.hovered())
        }
        Spacer(Modifier.width(28.dp))
        Column(Modifier.weight(1f)) {
            NameField(focus)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CapsuleButton(
                    if (Me.avatar == null) S.profilePhotoChoose else S.profilePhotoChange,
                    enabled = !busy,
                    modifier = Modifier.testTag("profile-photo"),
                    onClick = pick,
                )
                if (Me.avatar != null) {
                    CapsuleButton(S.profilePhotoRemove, modifier = Modifier.testTag("profile-photo-remove")) {
                        val old = Me.avatar
                        Me.removePicture()
                        failed = false
                        // Only our own copy goes; a picture elsewhere is left alone.
                        scope.launch(Dispatchers.IO) {
                            old?.let(::File)?.takeIf { it.name == Avatars.FILE }?.delete()
                        }
                    }
                }
            }
            if (failed) {
                Spacer(Modifier.height(10.dp))
                Text(S.profilePhotoFailed, style = MaterialTheme.typography.bodySmall, color = Ink.Muted, modifier = Modifier.testTag("profile-photo-failed"))
            }
        }
    }
}

/** Your name, edited in place: a quiet well that brightens its edge while typing. */
@Composable
private fun NameField(focus: FocusManager) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val border by animateColorAsState(if (focused) Ink.Muted.copy(alpha = 0.6f) else Ink.Hairline, Motion.quick(), label = "name-field")
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .height(46.dp)
            .clip(shape)
            .background(Ink.Raised)
            .border(1.dp, border, shape)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (Me.name.isEmpty()) Text(S.profileNameHint, style = MaterialTheme.typography.titleMedium, color = Ink.Faint)
        BasicTextField(
            value = Me.name,
            onValueChange = { Me.rename(nameInput(it)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.copy(color = Ink.Text),
            cursorBrush = SolidColor(Ink.Text),
            interactionSource = source,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().testTag("profile-name").textInput(),
        )
    }
}

/** How much you listen, one big figure, and whom you play most. */
@Composable
private fun YourMusic(library: Library, onRecap: () -> Unit, onArtist: (String) -> Unit) {
    val stats by library.stats.collectAsState()
    val summary = remember(stats) { listening(stats.values) }
    ProfileGroup(S.profileYourMusic) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp).testTag("profile-stats"),
        ) {
            Text(
                "${summary.listens}",
                style = MaterialTheme.typography.displaySmall.merge(Figures),
                color = Ink.Text,
                maxLines = 1,
                modifier = Modifier.alignByBaseline().testTag("profile-listens"),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                S.profileListensWord(summary.listens),
                style = MaterialTheme.typography.bodyLarge,
                color = Ink.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alignByBaseline(),
            )
            Spacer(Modifier.weight(1f))
            CapsuleButton(S.recap, modifier = Modifier.align(Alignment.CenterVertically).testTag("open-recap"), onClick = onRecap)
        }
        Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(Ink.Hairline))
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(S.profileTopArtists, style = MaterialTheme.typography.bodySmall, color = Ink.Faint)
            Spacer(Modifier.height(6.dp))
            if (summary.topArtists.isEmpty()) {
                Text(
                    S.profileNoListens,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink.Muted,
                    modifier = Modifier.padding(vertical = 6.dp).testTag("profile-no-listens"),
                )
            } else {
                summary.topArtists.forEachIndexed { i, (artist, plays) ->
                    Row(
                        Modifier.fillMaxWidth().height(36.dp).tappable(pressed = 0.99f) { onArtist(artist) }.testTag("profile-artist"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${i + 1}",
                            style = MaterialTheme.typography.bodyMedium.merge(Figures),
                            color = Ink.Faint,
                            modifier = Modifier.width(24.dp),
                        )
                        Text(
                            artist,
                            style = MaterialTheme.typography.bodyLarge,
                            color = Ink.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 16.dp),
                        )
                        Text(
                            "$plays ${S.profileListensWord(plays)}",
                            style = MaterialTheme.typography.bodySmall.merge(Figures),
                            color = Ink.Faint,
                        )
                    }
                }
            }
        }
    }
}

/** A titled card, like the groups in Settings. */
@Composable
private fun ProfileGroup(title: String, content: @Composable () -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = Ink.Muted,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Ink.Raised),
    ) { content() }
}
