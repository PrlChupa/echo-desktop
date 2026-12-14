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
import androidx.compose.foundation.shape.CircleShape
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

/** You, on this computer: name and avatar (a file in the data folder). Saved by Main. */
object Me {
    var name by mutableStateOf("")
    var avatar by mutableStateOf<String?>(null)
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
 * so the original can move or vanish and the app never decodes a 20-megapixel photo for a 44 dp circle.
 */
internal object Avatars {
    const val SIZE = 256
    const val FILE = "avatar.png"

    /** Bumped on every new picture, so one at the same path is read again. */
    var version by mutableIntStateOf(0)

    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    /** The pictures the file picker offers. */
    val extensions = listOf("jpg", "jpeg", "png", "webp", "bmp")

    /** Any picture Java or Skia can read (Skia covers WebP and CMYK JPEGs); null if neither can. */
    fun decode(file: File): BufferedImage? {
        runCatching { ImageIO.read(file) }.getOrNull()?.let { return it }
        return runCatching {
            val skia = org.jetbrains.skia.Image.makeFromEncoded(file.readBytes())
            skia.toComposeImageBitmap().toAwtImage()
        }.getOrNull()
    }

    /** The middle square of [src], scaled to [size]×[size]; halving first, so a big photo stays sharp. */
    fun square(src: BufferedImage, size: Int = SIZE): BufferedImage {
        val side = minOf(src.width, src.height)
        var image: BufferedImage = src.getSubimage((src.width - side) / 2, (src.height - side) / 2, side, side)
        var current = side
        while (current / 2 >= size) {
            current /= 2
            image = scaled(image, current)
        }
        return scaled(image, size)
    }

    private fun scaled(src: BufferedImage, size: Int): BufferedImage {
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

    /** The picture at [path] ready to draw, read once; null if it's gone or not a picture. */
    fun load(path: String, version: Int): ImageBitmap? {
        val key = "$version|$path"
        cache[key]?.let { return it }
        val file = File(path)
        if (!file.isFile) return null
        val bitmap = runCatching { org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull()
            ?: decode(file)?.toComposeImageBitmap()
            ?: return null
        // One avatar at a time: older versions only take memory.
        cache.keys.removeAll { it != key }
        cache[key] = bitmap
        return bitmap
    }

    /** Already read, so the first frame can show it without waiting. */
    fun cached(path: String, version: Int): ImageBitmap? = cache["$version|$path"]
}

/** The system's own file picker, for pictures; null if nothing was picked. Blocks while it's open. */
private fun choosePicture(title: String): File? {
    val owner = java.awt.Frame.getFrames().firstOrNull { it.isActive } ?: java.awt.Frame.getFrames().firstOrNull { it.isVisible }
    val dialog = java.awt.FileDialog(owner, title, java.awt.FileDialog.LOAD)
    // Windows filters by this pattern; elsewhere the filter does.
    dialog.file = Avatars.extensions.joinToString(";") { "*.$it" }
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in Avatars.extensions }
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, name)
}

/** Your avatar, round: the picture you chose, or the first letter of your name. */
@Composable
fun ProfileAvatar(size: Dp, hovered: Boolean = false) {
    val path = Me.avatar
    val version = Avatars.version
    val picture by produceState(path?.let { Avatars.cached(it, version) }, path, version) {
        value = path?.let { withContext(Dispatchers.IO) { Avatars.load(it, version) } }
    }
    val lift by animateFloatAsState(if (hovered) 1.04f else 1f, Motion.quick(), label = "avatarLift")
    val ring by animateColorAsState(
        if (hovered) Ink.Text.copy(alpha = 0.45f) else Ink.Text.copy(alpha = 0f), Motion.quick(), label = "avatarRing",
    )
    Box(
        Modifier
            .size(size)
            .graphicsLayer { scaleX = lift; scaleY = lift }
            .drawWithContent {
                drawContent()
                val stroke = 1.5.dp.toPx()
                drawCircle(ring, radius = this.size.minDimension / 2 + 2.dp.toPx(), style = Stroke(stroke))
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape).background(Ink.SurfaceHigh).testTag("avatar"),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = picture
            val letter = initialOf(Me.name)
            when {
                bitmap != null -> Image(
                    bitmap, null,
                    contentScale = ContentScale.Crop,
                    colorFilter = Grayscale,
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
fun ProfileScreen(library: Library, bottomInset: Dp = 0.dp, cloud: CloudSync? = null, login: Login? = null) {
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
                YourMusic(library)

                if (cloud != null && login != null) {
                    Spacer(Modifier.height(28.dp))
                    ProfileGroup(S.account) { ProfileAccount(cloud, login) }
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
                val file = choosePicture(S.profilePhotoTitle) ?: return@launch
                val saved = withContext(Dispatchers.IO) { runCatching { Avatars.import(file, dataDir()) }.getOrNull() }
                failed = saved == null
                if (saved != null) {
                    Avatars.version++
                    Me.avatar = saved.absolutePath
                }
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
                        Me.avatar = null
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
            onValueChange = { Me.name = nameInput(it) },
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

/** A few quiet numbers: listens, favorites, playlists, and whom you play most. */
@Composable
private fun YourMusic(library: Library) {
    val stats by library.stats.collectAsState()
    val favorites by library.favorites.collectAsState()
    val playlists by library.playlists.collectAsState()
    val summary = remember(stats) { listening(stats.values) }
    ProfileGroup(S.profileYourMusic) {
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp).testTag("profile-stats")) {
            Stat(summary.listens, S.profileListensWord(summary.listens), Modifier.weight(1f))
            Stat(favorites.size, S.profileFavoritesWord(favorites.size), Modifier.weight(1f))
            Stat(playlists.size, S.profilePlaylistsWord(playlists.size), Modifier.weight(1f))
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
                        Modifier.fillMaxWidth().height(36.dp).testTag("profile-artist"),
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

@Composable
private fun Stat(value: Int, label: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 20.dp)) {
        Text("$value", style = MaterialTheme.typography.headlineSmall.merge(Figures), color = Ink.Text)
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = Ink.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The account, without the address: signed in, only the state of the sync and the two actions;
 * signed out, the same way in as in Settings.
 */
@Composable
private fun ProfileAccount(cloud: CloudSync, login: Login) {
    val account by cloud.account.collectAsState()
    val scope = rememberCoroutineScope()
    when (val a = account) {
        is Account.SignedOut -> AccountCard(cloud, login)
        is Account.SignedIn -> Row(
            Modifier.fillMaxWidth().padding(20.dp).testTag("profile-account"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(S.signedIn, style = MaterialTheme.typography.bodyLarge, color = Ink.Text)
                Spacer(Modifier.height(2.dp))
                Text(
                    when {
                        a.syncing -> S.syncing
                        a.failed -> S.syncFailed
                        a.syncedAt != null -> S.syncedAt(
                            java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                                .format(java.time.Instant.ofEpochMilli(a.syncedAt!!).atZone(java.time.ZoneId.systemDefault())),
                        )
                        else -> S.syncWaiting
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.Faint,
                )
            }
            CapsuleButton(S.syncNow, enabled = !a.syncing) { scope.launch { cloud.syncNow() } }
            Spacer(Modifier.width(8.dp))
            CapsuleButton(S.signOut) {
                login.cancel()
                scope.launch { cloud.signOut() }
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
