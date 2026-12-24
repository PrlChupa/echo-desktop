package dev.echo.desktop

import dev.echo.player.data.QualityMode
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import java.awt.image.BufferedImage
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import dev.echo.player.sync.Account
import dev.echo.player.sync.CloudSync
import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The version of this build, written into the resources by the build script. */
object AppVersion {
    val name: String by lazy {
        runCatching {
            Thread.currentThread().contextClassLoader.getResourceAsStream("echo-version.txt")!!.use { it.readBytes().decodeToString().trim() }
        }.getOrDefault("?")
    }
}

/** Where every Echo for Windows is published. */
const val RELEASES_URL = "https://github.com/TomiRoba/echo-desktop/releases"

/**
 * The settings mark: three faders of a mixing desk. Settings by shape, sound by nature. Under the
 * mouse the knobs glide to a new mix, as if someone just touched the desk.
 */
@Composable
fun FadersIcon(tint: Color, active: Boolean, modifier: Modifier = Modifier) {
    val rest = floatArrayOf(0.30f, 0.70f, 0.45f)
    val moved = floatArrayOf(0.68f, 0.28f, 0.62f)
    val knobs = rest.indices.map { i ->
        animateFloatAsState(if (active) moved[i] else rest[i], Motion.lively(), label = "fader$i")
    }
    Canvas(modifier.size(18.dp)) {
        val stroke = 1.5.dp.toPx()
        val top = 2.dp.toPx()
        val bottom = size.height - 2.dp.toPx()
        val knob = Size(6.dp.toPx(), 3.5.dp.toPx())
        val xs = listOf(0.2f, 0.5f, 0.8f).map { it * size.width }
        xs.forEachIndexed { i, x ->
            val y = top + (bottom - top) * knobs[i].value
            val gap = knob.height / 2 + 1.5.dp.toPx()
            // The track, broken around the knob, so the knob reads as sitting on it.
            if (y - gap > top) drawLine(tint, Offset(x, top), Offset(x, y - gap), stroke, StrokeCap.Round)
            if (y + gap < bottom) drawLine(tint, Offset(x, y + gap), Offset(x, bottom), stroke, StrokeCap.Round)
            drawRoundRect(
                tint,
                topLeft = Offset(x - knob.width / 2, y - knob.height / 2),
                size = knob,
                cornerRadius = CornerRadius(knob.height / 2),
            )
        }
    }
}

/**
 * Apple's segmented control: a recessed capsule with a raised thumb that slides to the choice.
 * Every segment is equally wide.
 */
@Composable
fun <T> SegmentedControl(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
) {
    val index = options.indexOf(selected).coerceAtLeast(0)
    val position by animateFloatAsState(index.toFloat(), Motion.smooth(), label = "segment")
    val light = Ink.palette.light
    BoxWithConstraints(
        modifier
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Ink.SurfaceHigh)
            .padding(2.dp),
    ) {
        val segment = maxWidth / options.size
        Box(
            Modifier
                .offset(x = segment * position)
                .width(segment)
                .fillMaxHeight()
                .shadow(if (light) 2.dp else 0.dp, RoundedCornerShape(7.dp))
                .clip(RoundedCornerShape(7.dp))
                .background(if (light) Ink.Background else Ink.SurfaceHighest),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEach { option ->
                val chosen = option == selected
                Box(
                    Modifier
                        .width(segment)
                        .fillMaxHeight()
                        .then(if (tag != null) Modifier.testTag("$tag-${options.indexOf(option)}") else Modifier)
                        .tappable(pressed = 0.97f, source = remember { MutableInteractionSource() }) { onSelect(option) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(option),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (chosen) FontWeight.Medium else FontWeight.Normal,
                        color = if (chosen) Ink.Text else Ink.Muted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** The themes with a colour of their own, each as a small player: its ground, its text and its accent. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ColorThemes() {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ThemeMode.entries.filter { it >= ThemeMode.Forest }.forEach { mode ->
            val p = Ink.paletteOf(mode)
            val chosen = Ink.mode == mode
            Column(
                Modifier.width(76.dp).testTag("theme-${mode.name}").tappable(pressed = 0.95f) { Ink.mode = mode },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(
                    Modifier.size(76.dp, 52.dp).clip(RoundedCornerShape(10.dp)).background(p.background)
                        .border(if (chosen) 2.dp else 1.dp, if (chosen) Ink.Accent else Ink.Hairline, RoundedCornerShape(10.dp)),
                ) {
                    // The record at the left edge, two lines of text, the time.
                    val r = 17.dp.toPx()
                    val at = Offset(12.dp.toPx(), size.height / 2)
                    drawCircle(p.accent, r, at)
                    drawCircle(p.background, 3.dp.toPx(), at)
                    fun line(y: Float, to: Float, color: Color) =
                        drawLine(color, Offset(38.dp.toPx(), y.dp.toPx()), Offset(to.dp.toPx(), y.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                    line(18f, 62f, p.text)
                    line(26f, 54f, p.faint)
                    line(35f, 48f, p.accent)
                }
                Spacer(Modifier.height(6.dp))
                Text(themeName(mode), style = MaterialTheme.typography.bodySmall, color = if (chosen) Ink.Text else Ink.Muted, maxLines = 1)
            }
        }
    }
}

/** Settings: the account, the theme, the language, and which Echo this is. */
@Composable
fun SettingsScreen(bottomInset: Dp = 0.dp, player: Player? = null) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .smoothWheel(scroll)
                .verticalScroll(scroll)
                .padding(start = PagePadding, end = PagePadding, bottom = bottomInset + 32.dp),
        ) {
            Column(Modifier.widthIn(max = 640.dp)) {
                LargeTitle(S.settings)

                Group(S.appearance) {
                    SettingRow(S.theme, S.themeHint) {
                        SegmentedControl(
                            options = listOf(ThemeMode.Dark, ThemeMode.Light, ThemeMode.System),
                            selected = Ink.mode,
                            label = { themeName(it) },
                            onSelect = { Ink.mode = it },
                            modifier = Modifier.width(360.dp),
                            tag = "theme",
                        )
                    }
                    ColorThemes()
                    Hairline()
                    SettingRow(S.liveBackground, S.liveBackgroundHint) {
                        SegmentedControl(
                            options = listOf(false, true),
                            selected = Scenery.on,
                            label = { if (it) S.islandOn else S.islandOff },
                            onSelect = { Scenery.on = it },
                            modifier = Modifier.width(240.dp),
                            tag = "live-background",
                        )
                    }
                    Hairline()
                    SettingRow(S.graphics, S.graphicsHint) {
                        SegmentedControl(
                            options = listOf(false, true),
                            selected = Graphics.lite,
                            label = { if (it) S.graphicsLite else S.graphicsFull },
                            onSelect = { Graphics.lite = it },
                            modifier = Modifier.width(240.dp),
                            tag = "graphics",
                        )
                    }
                    Hairline()
                    SettingRow(S.playerStyle, S.playerStyleHint) {
                        SegmentedControl(
                            options = PlayerStyle.entries,
                            selected = PlayerLook.style,
                            label = { if (it == PlayerStyle.Vinyl) S.playerVinyl else S.playerClassic },
                            onSelect = { PlayerLook.style = it },
                            modifier = Modifier.width(240.dp),
                            tag = "player-style",
                        )
                    }
                    Hairline()
                    SettingRow(S.miniPlayer, S.miniPlayerHint) {
                        SegmentedControl(
                            options = MiniPlayer.entries,
                            selected = Island.mode,
                            label = {
                                when (it) {
                                    MiniPlayer.Island -> S.island
                                    MiniPlayer.Taskbar -> S.miniPlayerTaskbar
                                    MiniPlayer.Off -> S.islandOff
                                }
                            },
                            onSelect = { Island.mode = it },
                            modifier = Modifier.width(400.dp),
                            tag = "island",
                        )
                    }
                    Hairline()
                    if (Island.mode == MiniPlayer.Taskbar) {
                        SettingRow(S.taskbarSide, S.taskbarSideHint) {
                            SegmentedControl(
                                options = TaskbarSide.entries,
                                selected = Island.taskbarSide,
                                label = { if (it == TaskbarSide.Left) S.taskbarLeft else S.taskbarRight },
                                onSelect = { Island.taskbarSide = it },
                                modifier = Modifier.width(240.dp),
                                tag = "taskbar-side",
                            )
                        }
                        Hairline()
                        SettingRow(S.otherMedia, S.otherMediaHint) {
                            SegmentedControl(
                                options = listOf(false, true),
                                selected = Island.otherMedia,
                                label = { if (it) S.islandOn else S.islandOff },
                                onSelect = { Island.otherMedia = it },
                                modifier = Modifier.width(240.dp),
                                tag = "other-media",
                            )
                        }
                        Hairline()
                    }
                    if (DISCORD_APP_ID.isNotBlank()) {
                        SettingRow(S.discord, S.discordHint) {
                            SegmentedControl(
                                options = listOf(false, true),
                                selected = DiscordStatus.on,
                                label = { if (it) S.islandOn else S.islandOff },
                                onSelect = { DiscordStatus.on = it },
                                modifier = Modifier.width(240.dp),
                                tag = "discord",
                            )
                        }
                        Hairline()
                    }
                    SettingRow(S.language, null) { LanguagePicker() }
                    Hairline()
                    BackdropRow()
                }

                Spacer(Modifier.height(28.dp))
                Group(S.playback) {
                    SettingRow(S.crossfade, S.crossfadeHint) {
                        SegmentedControl(
                            options = TrackFade.choices,
                            selected = TrackFade.seconds,
                            label = { if (it == 0) S.crossfadeOff else S.crossfadeSeconds(it) },
                            onSelect = { TrackFade.seconds = it },
                            modifier = Modifier.width(320.dp),
                            tag = "crossfade",
                        )
                    }
                    Hairline()
                    SettingRow(S.audioQuality, S.audioQualityHint) {
                        SegmentedControl(
                            options = QualityMode.entries,
                            selected = SoundQuality.mode,
                            label = {
                                when (it) {
                                    QualityMode.Auto -> S.qualityAuto
                                    QualityMode.High -> S.qualityHigh
                                    QualityMode.Economy -> S.qualityEconomy
                                }
                            },
                            onSelect = { SoundQuality.mode = it },
                            modifier = Modifier.width(320.dp),
                            tag = "audioQuality",
                        )
                    }
                }

                Spacer(Modifier.height(28.dp))
                HotkeySettings()

                Spacer(Modifier.height(28.dp))
                Group(S.help) { ReportProblem(player) }

                Spacer(Modifier.height(28.dp))
                Group(S.about) {
                    About()
                    UpdateRows()
                }
            }
        }
        PageScrollbar(rememberScrollbarAdapter(scroll), bottomInset)
    }
}

/** A titled card of rows, like a grouped list on Apple platforms. */
@Composable
internal fun Group(title: String, content: @Composable () -> Unit) {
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

@Composable
internal fun SettingRow(title: String, hint: String?, control: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Ink.Text)
            if (hint != null) {
                Spacer(Modifier.height(2.dp))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = Ink.Faint)
            }
        }
        control()
    }
}

@Composable
internal fun Hairline() {
    Box(Modifier.padding(start = 20.dp).fillMaxWidth().height(1.dp).background(Ink.Hairline))
}

/** The mark, the name and the version; a quiet link to every release. */
@Composable
private fun About() {
    Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(Ink.Bright),
            contentAlignment = Alignment.Center,
        ) {
            val mark = Ink.Background
            Image(remember(mark) { EchoMarkPainter(mark) }, null, Modifier.size(32.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("Echo", style = MaterialTheme.typography.titleLarge, color = Ink.Text)
            Spacer(Modifier.height(2.dp))
            Text(
                S.version(AppVersion.name),
                style = MaterialTheme.typography.bodyMedium.merge(Figures),
                color = Ink.Muted,
                modifier = Modifier.testTag("version"),
            )
        }
        CapsuleButton(S.allVersions) {
            runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(RELEASES_URL)) }
        }
    }
}

/** The current language; a click lists all of them, each named in itself. */
@Composable
private fun LanguagePicker() {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .height(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Ink.SurfaceHigh)
                .testTag("language")
                .tappable(pressed = 0.97f) { open = true }
                .padding(start = 14.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(Lang.current.nativeName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Ink.Text)
            Spacer(Modifier.width(6.dp))
            Icon(AppIcons.ChevronDown, null, Modifier.size(18.dp), tint = Ink.Muted)
        }
        EchoMenu(open, onDismiss = { open = false }) {
            Language.entries.forEach { language ->
                MenuItem(
                    language.nativeName,
                    color = if (language == Lang.current) Ink.Text else Ink.Muted,
                    tag = "language-${language.code}",
                ) {
                    Lang.current = language
                    open = false
                }
            }
        }
    }
}

/**
 * "Something went wrong": a few words, a screenshot if there is one, and Echo adds what it knows
 * (version, system, recent errors). It goes out as a ready GitHub issue; the screenshot waits on
 * the clipboard, to be pasted there with Ctrl+V. Or the whole report is copied, to send anywhere.
 */
@Composable
private fun ReportProblem(player: Player?) {
    var text by remember { mutableStateOf("") }
    var shot by remember { mutableStateOf<BufferedImage?>(null) }
    var showDetails by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    // Read again whenever it's looked at or sent, so it holds the latest errors.
    var asked by remember { mutableStateOf(0) }
    val diagnostics = remember(asked, showDetails, Lang.current) {
        Diagnostics.collect(player?.vlcVersion, player?.state?.value?.error)
    }

    Column(Modifier.fillMaxWidth().padding(20.dp)) {
        Text(S.reportProblem, style = MaterialTheme.typography.bodyLarge, color = Ink.Text)
        Spacer(Modifier.height(2.dp))
        Text(S.reportHint, style = MaterialTheme.typography.bodySmall, color = Ink.Faint)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; note = null },
            placeholder = { Text(S.reportPlaceholder, color = Ink.Faint) },
            minLines = 4,
            maxLines = 10,
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Ink.Muted,
                unfocusedBorderColor = Ink.SurfaceHighest,
                cursorColor = Ink.Text,
                focusedTextColor = Ink.Text,
                unfocusedTextColor = Ink.Text,
            ),
            modifier = Modifier.fillMaxWidth().testTag("report-text").textInput(),
        )

        Spacer(Modifier.height(12.dp))
        val current = shot
        if (current == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CapsuleButton(S.pasteScreenshot) {
                    val image = Clipboard.image()
                    if (image != null) shot = image
                    note = if (image == null) S.noImageInClipboard else null
                }
                CapsuleButton(S.chooseFile) {
                    chooseImage(S.chooseFile)?.let { shot = it; note = null }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val bitmap = remember(current) { current.toComposeImageBitmap() }
                Image(
                    bitmap, null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.height(64.dp).width(104.dp).clip(RoundedCornerShape(8.dp)).background(Ink.SurfaceHigh),
                )
                Spacer(Modifier.width(12.dp))
                Text(S.screenshotAttached, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted, modifier = Modifier.weight(1f))
                IconAction(AppIcons.Close, S.removeScreenshot, size = 32.dp, iconSize = 18.dp) { shot = null }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            if (showDetails) S.hideDetails else S.showDetails,
            style = MaterialTheme.typography.bodySmall,
            color = Ink.Muted,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).tappable(pressed = 0.98f) { showDetails = !showDetails }.padding(vertical = 4.dp),
        )
        AnimatedVisibility(showDetails, enter = fadeIn(Motion.quick()) + expandVertically(Motion.smooth()), exit = fadeOut(Motion.quick()) + shrinkVertically(Motion.smooth())) {
            SelectionContainer {
                Text(
                    // The code fences are for GitHub; here they'd only be noise.
                    diagnostics.asText().lines().filterNot { it == "```" }.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = Ink.Muted,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Ink.Surface)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                        .testTag("report-details"),
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Telegram first: most people have it, not everyone has GitHub.
            CapsuleButton(S.sendOnTelegram, primary = true, modifier = Modifier.testTag("report-telegram")) {
                asked++
                val report = Diagnostics.collect(player?.vlcVersion, player?.state?.value?.error)
                val message = telegramText(text, report)
                // The clipboard holds one thing: the screenshot if there is one (the text is in the
                // link), otherwise the text, in case Telegram doesn't fill it in.
                shot.let { if (it != null) Clipboard.putImage(it) else Clipboard.putText(message) }
                runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(telegramUrl(message))) }
                note = if (shot != null) S.sentTelegramWithScreenshot else S.sentTelegram
            }
            CapsuleButton(S.sendOnGitHub, modifier = Modifier.testTag("report-send")) {
                asked++
                val report = Diagnostics.collect(player?.vlcVersion, player?.state?.value?.error)
                val body = reportBody(text, report, withScreenshot = shot != null)
                shot?.let(Clipboard::putImage)
                runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(issueUrl(reportTitle(text), body))) }
                note = if (shot != null) S.sentWithScreenshot else S.sent
            }
            CapsuleButton(S.copyReport, modifier = Modifier.testTag("report-copy")) {
                asked++
                val report = Diagnostics.collect(player?.vlcVersion, player?.state?.value?.error)
                Clipboard.putText(reportTitle(text) + "\n\n" + reportBody(text, report, withScreenshot = false))
                note = S.copied
            }
        }
        note?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.Muted, modifier = Modifier.testTag("report-note"))
        }
    }
}

/** The system's own file picker, for pictures; null if nothing was picked or it isn't one. */
private fun chooseImage(title: String): BufferedImage? = runCatching {
    val dialog = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.LOAD)
    dialog.file = "*.png;*.jpg;*.jpeg;*.bmp;*.gif"
    dialog.isVisible = true
    val name = dialog.file ?: return null
    javax.imageio.ImageIO.read(java.io.File(dialog.directory, name))
}.getOrNull()

/**
 * Optional sign-in. Signed out: two ways in, GitHub or a link by mail. Signed in: who, how the
 * sync is going, and a way out (the library stays here either way).
 */
@Composable
internal fun AccountCard(cloud: CloudSync, login: Login) {
    val account by cloud.account.collectAsState()
    val step by login.step.collectAsState()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(20.dp).testTag("account")) {
        when (val a = account) {
            is Account.SignedIn -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(a.email ?: S.signedIn, style = MaterialTheme.typography.bodyLarge, color = Ink.Text, modifier = Modifier.testTag("account-email"))
                        Spacer(Modifier.height(2.dp))
                        Text(
                            when {
                                a.syncing -> S.syncing
                                a.failed -> S.syncFailed
                                a.syncedAt != null -> S.syncedAt(clockTime(a.syncedAt!!))
                                else -> S.syncWaiting
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Ink.Faint,
                            modifier = Modifier.testTag("account-status"),
                        )
                    }
                    CapsuleButton(S.syncNow, enabled = !a.syncing, modifier = Modifier.testTag("account-sync")) {
                        scope.launch { cloud.syncNow() }
                    }
                    Spacer(Modifier.width(8.dp))
                    CapsuleButton(S.signOut, modifier = Modifier.testTag("account-signout")) {
                        login.cancel()
                        scope.launch { cloud.signOut() }
                    }
                }
            }
            is Account.SignedOut -> {
                Text(S.accountTitle, style = MaterialTheme.typography.bodyLarge, color = Ink.Text)
                Spacer(Modifier.height(2.dp))
                Text(if (a.expired) S.accountExpired else S.accountHint, style = MaterialTheme.typography.bodySmall, color = Ink.Faint)
                Spacer(Modifier.height(14.dp))
                SignIn(login, step)
            }
        }
    }
}

@Composable
private fun SignIn(login: Login, step: Login.Step) {
    var byMail by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    when (step) {
        is Login.Step.InBrowser, is Login.Step.LinkSent, is Login.Step.Finishing -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (step) {
                        is Login.Step.LinkSent -> S.linkSent(step.email)
                        is Login.Step.Finishing -> S.signingIn
                        else -> S.finishInBrowser
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink.Muted,
                    modifier = Modifier.weight(1f).padding(end = 16.dp).testTag("login-waiting"),
                )
                if (step !is Login.Step.Finishing) CapsuleButton(S.cancel) { login.cancel() }
            }
        }
        else -> {
            if (byMail) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val send = { if (email.contains('@')) login.withEmail(email) }
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it.trim() },
                        placeholder = { Text(S.emailPlaceholder, color = Ink.Faint) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Ink.Muted,
                            unfocusedBorderColor = Ink.SurfaceHighest,
                            cursorColor = Ink.Text,
                            focusedTextColor = Ink.Text,
                            unfocusedTextColor = Ink.Text,
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        modifier = Modifier.weight(1f).testTag("login-email").textInput(),
                    )
                    Spacer(Modifier.width(8.dp))
                    CapsuleButton(S.sendLink, primary = true, enabled = email.contains('@'), modifier = Modifier.testTag("login-send")) { send() }
                    Spacer(Modifier.width(8.dp))
                    CapsuleButton(S.cancel) { byMail = false }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CapsuleButton(S.signInGitHub, primary = true, modifier = Modifier.testTag("login-github")) { login.withGitHub() }
                    CapsuleButton(S.signInEmail, modifier = Modifier.testTag("login-mail")) { byMail = true }
                }
            }
            if (step is Login.Step.Failed) {
                Spacer(Modifier.height(10.dp))
                Text(S.loginFailed(step.reason), style = MaterialTheme.typography.bodySmall, color = Ink.Muted, modifier = Modifier.testTag("login-failed"))
            }
        }
    }
}

/** "21:40": the time of day, as this computer shows it. */
private fun clockTime(millis: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        .format(java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()))
