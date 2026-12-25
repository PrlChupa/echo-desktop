package dev.echo.desktop

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.echo.player.data.QualityMode
import dev.echo.player.data.Track
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The parts of settings, each a page of its own with a picture beside it of what it changes. */
enum class SettingsSection(internal val icon: ImageVector) {
    Look(AppIcons.Palette), Player(AppIcons.Vinyl), Mini(AppIcons.SmallWindow), Sound(AppIcons.VolumeUp), Keys(AppIcons.Keyboard), Report(AppIcons.Report);

    internal val title: String
        get() = when (this) {
            Look -> S.appearance
            Player -> S.playerStyle
            Mini -> S.miniPlayer
            Sound -> S.playback
            Keys -> S.hotkeys
            Report -> S.reportProblem
        }

    /** What is chosen there now, so the list answers without being opened. */
    internal val summary: String?
        get() = when (this) {
            Look -> themeName(Ink.mode)
            Player -> styleName(PlayerLook.style)
            Mini -> miniName(Island.mode)
            Sound -> "${S.crossfade}: ${fadeName(TrackFade.seconds)}"
            Keys -> onOff(GlobalKeys.on)
            Report -> null
        }
}

private fun onOff(on: Boolean) = if (on) S.islandOn else S.islandOff
private fun styleName(style: PlayerStyle) = if (style == PlayerStyle.Vinyl) S.playerVinyl else S.playerClassic
private fun fadeName(seconds: Int) = if (seconds == 0) S.crossfadeOff else S.crossfadeSeconds(seconds)
private fun miniName(mode: MiniPlayer) = when (mode) {
    MiniPlayer.Island -> S.island
    MiniPlayer.Taskbar -> S.miniPlayerTaskbar
    MiniPlayer.Off -> S.islandOff
}

/** Settings: the list of its parts, the two choices too small for a page, and which Echo this is. */
@Composable
fun SettingsScreen(bottomInset: Dp = 0.dp, onOpen: (SettingsSection) -> Unit = {}) {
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
                Group(null) {
                    SettingsSection.entries.forEachIndexed { i, section ->
                        if (i > 0) Hairline()
                        SectionRow(section) { onOpen(section) }
                    }
                }

                Spacer(Modifier.height(20.dp))
                Group(null) {
                    SettingRow(S.language, null) { LanguagePicker() }
                    if (DISCORD_APP_ID.isNotBlank()) {
                        Hairline()
                        SettingRow(S.discord, S.discordHint) { OnOff(DiscordStatus.on, "discord") { DiscordStatus.on = it } }
                    }
                }

                Spacer(Modifier.height(20.dp))
                Group(null) {
                    About()
                    UpdateRows()
                }
            }
        }
        PageScrollbar(rememberScrollbarAdapter(scroll), bottomInset)
    }
}

/** One part in the list: what it is, what is chosen, and that it opens. */
@Composable
private fun SectionRow(section: SettingsSection, onOpen: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .hoverable(source)
            .background(if (hovered) Ink.Hover else Color.Transparent)
            .testTag("settings-${section.name}")
            .tappable(pressed = 0.99f, source = source, onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(Ink.SurfaceHigh), contentAlignment = Alignment.Center) {
            Icon(section.icon, null, Modifier.size(19.dp), tint = Ink.Accent)
        }
        Spacer(Modifier.width(14.dp))
        Text(section.title, style = MaterialTheme.typography.bodyLarge, color = Ink.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        section.summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted, maxLines = 1, modifier = Modifier.padding(start = 12.dp)) }
        Spacer(Modifier.width(8.dp))
        Icon(AppIcons.ChevronDown, null, Modifier.size(18.dp).rotate(-90f), tint = Ink.Faint)
    }
}

/** The narrowest page with room for the controls and the picture side by side. */
private val SideBySide = 900.dp

/** One part of settings: its controls, and beside them (above, in a narrow window) what they change. */
@Composable
fun SettingsSectionScreen(section: SettingsSection, state: PlayerState, player: Player?, onBack: () -> Unit, bottomInset: Dp = 0.dp) {
    val scroll = rememberScrollState()
    var looked by remember { mutableStateOf(HotkeyAction.PlayPause) }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("settings-page")) {
        val wide = maxWidth >= SideBySide
        val preview: (@Composable (Modifier) -> Unit)? = when (section) {
            SettingsSection.Look -> { m -> LookPreview(m) }
            SettingsSection.Player -> { m -> PlayerPreview(state, m) }
            SettingsSection.Mini -> { m -> MiniPreview(state, m) }
            SettingsSection.Sound -> { m -> FadePreview(m) }
            SettingsSection.Keys -> { m -> KeysPreview(looked, m) }
            SettingsSection.Report -> null
        }
        Row(Modifier.fillMaxSize().padding(horizontal = PagePadding), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(
                Modifier
                    .then(if (preview == null || !wide) Modifier.widthIn(max = 640.dp) else Modifier.weight(1f, fill = false).widthIn(max = 600.dp))
                    .fillMaxHeight()
                    .smoothWheel(scroll)
                    .verticalScroll(scroll)
                    .padding(bottom = bottomInset + 32.dp),
            ) {
                IconAction(AppIcons.Back, S.back, modifier = Modifier.padding(top = 20.dp), tint = Ink.Text, onClick = onBack)
                Text(section.title, style = MaterialTheme.typography.headlineLarge, color = Ink.Text, modifier = Modifier.padding(top = 12.dp, bottom = 20.dp))
                if (preview != null && !wide) {
                    preview(Modifier.fillMaxWidth().height(260.dp))
                    Spacer(Modifier.height(20.dp))
                }
                when (section) {
                    SettingsSection.Look -> LookSettings()
                    SettingsSection.Player -> PlayerSettings()
                    SettingsSection.Mini -> MiniSettings()
                    SettingsSection.Sound -> SoundSettings()
                    SettingsSection.Keys -> HotkeySettings { looked = it }
                    SettingsSection.Report -> Group(null) { ReportProblem(player) }
                }
            }
            if (preview != null && wide) {
                // Stays in place while the controls scroll, level with the first of them.
                Column(Modifier.weight(1f).widthIn(max = 640.dp).padding(top = 124.dp)) {
                    preview(Modifier.fillMaxWidth().height(360.dp))
                    Text(S.preview, style = MaterialTheme.typography.bodySmall, color = Ink.Faint, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
                }
            }
        }
        PageScrollbar(rememberScrollbarAdapter(scroll), bottomInset)
    }
}

// ---- The controls ----

@Composable
private fun OnOff(on: Boolean, tag: String, onSelect: (Boolean) -> Unit) = SegmentedControl(
    options = listOf(false, true), selected = on, label = { onOff(it) }, onSelect = onSelect, modifier = Modifier.width(180.dp), tag = tag,
)

/** A choice too wide to stand beside its name: it takes the line below. */
@Composable
private fun <T> ChoiceRow(title: String, hint: String?, options: List<T>, selected: T, label: @Composable (T) -> String, tag: String, onSelect: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = Ink.Text)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = Ink.Faint, modifier = Modifier.padding(top = 2.dp))
        SegmentedControl(options, selected, label, onSelect, Modifier.padding(top = 12.dp).fillMaxWidth(), tag)
    }
}

@Composable
private fun LookSettings() = Group(null) {
    ChoiceRow(S.theme, S.themeHint, listOf(ThemeMode.Dark, ThemeMode.Light, ThemeMode.System), Ink.mode, { themeName(it) }, "theme") { Ink.mode = it }
    ColorThemes()
    Hairline()
    SettingRow(S.appIcon, S.appIconHint) {
        OnOff(ThemeIcon.choice == null, "app-icon-auto") { ThemeIcon.choice = if (it) null else ThemeIcon.current }
    }
    IconChoices()
    Hairline()
    SettingRow(S.liveBackground, S.liveBackgroundHint) { OnOff(Scenery.on, "live-background") { Scenery.on = it } }
    Hairline()
    BackdropRow()
    Hairline()
    ChoiceRow(S.graphics, S.graphicsHint, listOf(false, true), Graphics.lite, { if (it) S.graphicsLite else S.graphicsFull }, "graphics") { Graphics.lite = it }
}

@Composable
private fun PlayerSettings() = Group(null) {
    ChoiceRow(S.playerStyle, S.playerStyleHint, PlayerStyle.entries, PlayerLook.style, { styleName(it) }, "player-style") { PlayerLook.style = it }
}

@Composable
private fun MiniSettings() = Group(null) {
    ChoiceRow(S.miniPlayer, S.miniPlayerHint, MiniPlayer.entries, Island.mode, { miniName(it) }, "island") { Island.mode = it }
    if (Island.mode == MiniPlayer.Taskbar) {
        Hairline()
        ChoiceRow(S.taskbarSide, S.taskbarSideHint, TaskbarSide.entries, Island.taskbarSide, { if (it == TaskbarSide.Left) S.taskbarLeft else S.taskbarRight }, "taskbar-side") { Island.taskbarSide = it }
        Hairline()
        SettingRow(S.otherMedia, S.otherMediaHint) { OnOff(Island.otherMedia, "other-media") { Island.otherMedia = it } }
    }
}

@Composable
private fun SoundSettings() = Group(null) {
    ChoiceRow(S.crossfade, S.crossfadeHint, TrackFade.choices, TrackFade.seconds, { fadeName(it) }, "crossfade") { TrackFade.seconds = it }
    Hairline()
    ChoiceRow(
        S.audioQuality, S.audioQualityHint, QualityMode.entries, SoundQuality.mode,
        {
            when (it) {
                QualityMode.Auto -> S.qualityAuto
                QualityMode.High -> S.qualityHigh
                QualityMode.Economy -> S.qualityEconomy
            }
        },
        "audioQuality",
    ) { SoundQuality.mode = it }
}

// ---- The pictures ----

private val PreviewShape = RoundedCornerShape(18.dp)

@Composable
private fun Modifier.previewFrame() = clip(PreviewShape).border(1.dp, Ink.Hairline, PreviewShape)

/** Everything inside [scale] times as large, so the real parts of Echo fit a small picture. */
@Composable
private fun Scaled(scale: Float, content: @Composable () -> Unit) {
    val now = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(now.density * scale, now.fontScale), content = content)
}

/** What plays now, or a song that stands for one. */
@Composable
private fun sampleOf(state: PlayerState): PlayerState =
    if (state.current != null) state
    else remember(Lang.current) { PlayerState(listOf(Track("preview", S.myWave, "Echo", 222, null)), 0, playing = true, positionMs = 83_000, lengthMs = 222_000) }

/** The window: its panel, the wave, a row of covers and the player, over the theme's own background. */
@Composable
private fun LookPreview(modifier: Modifier) {
    val picture by backdropBitmap()
    Box(modifier.previewFrame().background(Ink.Background).testTag("preview-look")) {
        val own = picture
        if (own != null) {
            Image(own, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(if (Ink.palette.light) Color.White.copy(alpha = 0.62f) else Color.Black.copy(alpha = 0.6f)))
        } else {
            Scene(Modifier.fillMaxSize())
        }
        val through = if (own != null || Scenery.shows()) 0.55f else 1f
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.width(44.dp).fillMaxHeight().background(Ink.Raised.copy(alpha = through)).padding(top = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                listOf(AppIcons.Wave, AppIcons.Search, AppIcons.Heart).forEachIndexed { i, icon ->
                    Icon(icon, null, Modifier.size(16.dp), tint = if (i == 0) Ink.Accent else Ink.Muted)
                }
            }
            Column(Modifier.weight(1f).padding(start = 18.dp, end = 18.dp, top = 18.dp)) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ink.Raised.copy(alpha = 0.85f)).padding(16.dp)) {
                    Text(S.myWave, style = MaterialTheme.typography.titleLarge, color = Ink.Text, maxLines = 1)
                    Row(
                        Modifier.padding(top = 10.dp).clip(CircleShape).background(Ink.Accent).padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { Icon(AppIcons.Play, null, Modifier.size(14.dp), tint = Ink.Background) }
                }
                Spacer(Modifier.height(16.dp))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val side = (maxWidth - 24.dp) / 3
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { repeat(3) { MixCover(it, null, minOf(side, 120.dp)) } }
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp).height(48.dp)
                .clip(RoundedCornerShape(12.dp)).background(Ink.SurfaceHigh).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Bar(74.dp, Ink.Text)
                Bar(48.dp, Ink.Faint)
            }
            Icon(AppIcons.Previous, null, Modifier.size(18.dp), tint = Ink.Text)
            Box(Modifier.padding(horizontal = 8.dp).size(28.dp).clip(CircleShape).background(Ink.Accent), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Pause, null, Modifier.size(16.dp), tint = Ink.Background)
            }
            Icon(AppIcons.Next, null, Modifier.size(18.dp), tint = Ink.Text)
            Spacer(Modifier.weight(1f))
        }
    }
}

/** A line of text too small to read. */
@Composable
private fun Bar(width: Dp, color: Color, height: Dp = 5.dp) = Box(Modifier.size(width, height).clip(CircleShape).background(color))

/** The full player in the picked look: the same record, or the cover with its bar. */
@Composable
private fun PlayerPreview(state: PlayerState, modifier: Modifier) {
    val sample = sampleOf(state)
    val track = sample.current ?: return
    val spin = rememberSpin(turning = true)
    BoxWithConstraints(modifier.previewFrame().background(Ink.Background).testTag("preview-player")) {
        val tall = maxHeight
        if (PlayerLook.style == PlayerStyle.Vinyl) {
            Smoke(track.id, spin::smoke, Modifier.fillMaxSize())
            Scene(Modifier.fillMaxSize())
            val radius = minOf(tall * 0.5f, maxWidth * 0.34f)
            val centerX = radius * 0.4f
            val arc = radius + 14.dp
            Clearing(centerX, tall / 2, arc, reach = 60.dp)
            Record(spin::angle, Modifier.absoluteOffset(centerX - radius, tall / 2 - radius).oversized(radius * 2), shadow = 20.dp)
            Canvas(Modifier.fillMaxSize()) {
                val r = arc.toPx()
                val at = Offset(centerX.toPx(), size.height / 2)
                val box = Offset(at.x - r, at.y - r)
                val stroke = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
                drawArc(Ink.Text.copy(alpha = 0.2f), ARC_HALF_DEG, -2 * ARC_HALF_DEG, false, box, Size(2 * r, 2 * r), style = stroke)
                drawArc(Ink.Accent, ARC_HALF_DEG, -0.8f * ARC_HALF_DEG, false, box, Size(2 * r, 2 * r), style = stroke)
                val a = arcDegrees(0.4f) * PI.toFloat() / 180f
                drawCircle(Ink.Accent, 4.5.dp.toPx(), Offset(at.x + r * cos(a), at.y + r * sin(a)))
            }
            Column(Modifier.absoluteOffset(x = centerX + arc + 26.dp).width((maxWidth - centerX - arc - 46.dp).coerceAtLeast(0.dp)).fillMaxHeight().padding(vertical = 34.dp)) {
                Names(track)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    listOf(0.62f, 0.9f, 0.74f, 0.5f).forEachIndexed { i, w ->
                        Box(Modifier.padding(vertical = 7.dp).fillMaxWidth(w).height(6.dp).clip(CircleShape).background(if (i == 1) Ink.Text else Ink.Text.copy(alpha = 0.22f)))
                    }
                }
                Buttons()
            }
        } else {
            Column(Modifier.fillMaxSize().padding(vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                val side = tall * 0.46f
                if (track.thumbnail == null) MixCover(0, null, side)
                else AsyncImage(track.thumbnail, null, Modifier.size(side).clip(RoundedCornerShape(12.dp)).background(Ink.Surface), contentScale = ContentScale.Crop, colorFilter = Ink.palette.cover)
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Names(track) }
                Box(Modifier.width(tall * 0.8f).height(4.dp).clip(CircleShape).background(Ink.Text.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxWidth(0.4f).fillMaxHeight().background(Ink.Accent))
                }
                Buttons()
            }
        }
    }
}

@Composable
private fun Names(track: Track) {
    Text(track.title, style = MaterialTheme.typography.titleMedium, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(track.artist, style = MaterialTheme.typography.bodySmall, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Buttons() = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
    Icon(AppIcons.Previous, null, Modifier.size(20.dp), tint = Ink.Text)
    Icon(AppIcons.Pause, null, Modifier.size(30.dp), tint = Ink.Accent)
    Icon(AppIcons.Next, null, Modifier.size(20.dp), tint = Ink.Text)
}

/** A screen with another app in front, and Echo where it stays: at the top edge or on the taskbar. */
@Composable
private fun MiniPreview(state: PlayerState, modifier: Modifier) {
    val sample = sampleOf(state)
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    BoxWithConstraints(
        modifier.previewFrame().hoverable(source).background(Brush.linearGradient(listOf(Color(0xFF6B7077), Color(0xFF34373C)))).testTag("preview-mini"),
    ) {
        val wide = maxWidth
        val bar = 40.dp
        // The other app: a page being read.
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = bar).width(wide * 0.62f).height(maxHeight * 0.56f)
                .shadow(14.dp, RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)).clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                .background(Color(0xFFECEDEF)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) { listOf(0.9f, 0.78f, 0.95f, 0.6f, 0.86f).forEach { Box(Modifier.fillMaxWidth(it).height(7.dp).clip(CircleShape).background(Color(0xFFB9BCC1))) } }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bar).background(Color(0xFF1C1D20))) {
            val left = Island.taskbarSide == TaskbarSide.Left
            Row(
                Modifier.align(if (Island.mode == MiniPlayer.Taskbar && left) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
            ) { repeat(4) { Box(Modifier.size(15.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = if (it == 0) 0.85f else 0.28f))) } }
            if (Island.mode == MiniPlayer.Taskbar) {
                Box(Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd)) {
                    Scaled(bar / 48.dp) { TaskbarPlayer(sample, light = false, {}, {}, {}, {}, Modifier.requiredSize(300.dp, 48.dp), alignEnd = !left) }
                }
            }
        }
        if (Island.mode == MiniPlayer.Island) {
            // As on the real screen, it opens under the mouse.
            val shape = if (hovered) IslandShape.Open else IslandShape.Rest
            val w by animateDpAsState(shape.width, Motion.sheet(), label = "w")
            val h by animateDpAsState(shape.height, Motion.sheet(), label = "h")
            val corner by animateDpAsState(shape.corner, Motion.sheet(), label = "corner")
            Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp)) {
                Scaled(minOf(1f, wide / 440.dp)) { IslandPill(sample, null, shape, w, h, corner, onOpen = {}) }
            }
        }
    }
}

/** The end of one song and the start of the next: apart, or one over the other for as long as is picked. */
@Composable
private fun FadePreview(modifier: Modifier) {
    val seconds by animateFloatAsState(TrackFade.seconds.toFloat(), Motion.smooth(), label = "fade")
    Column(modifier.previewFrame().background(Ink.Raised).padding(24.dp).testTag("preview-fade")) {
        Text(fadeName(TrackFade.seconds), style = MaterialTheme.typography.headlineMedium, color = Ink.Text)
        Canvas(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) {
            // The strip is 24 seconds long, the songs meet in its middle.
            val second = size.width / 24f
            val half = seconds / 2
            val step = 9.dp.toPx()
            val middle = size.height / 2
            val tall = size.height * 0.42f
            var x = step / 2
            var i = 0
            while (x < size.width) {
                val at = x / second - 12f
                fun loud(from: Float): Float = if (half < 0.05f) (if (from > 0) 1f else 0f) else ((from + half) / (2 * half)).coerceIn(0f, 1f)
                fun wave(seed: Int) = 0.35f + 0.65f * (0.5f + 0.5f * sin(i * 1.7f + seed) * cos(i * 0.63f + seed * 2f))
                val first = loud(-at) * wave(1)
                val next = loud(at) * wave(5)
                val w = 4.dp.toPx()
                if (first > 0.02f) drawRoundRect(Ink.Text.copy(alpha = 0.45f), Offset(x - w / 2, middle - 2.dp.toPx() - tall * first), Size(w, tall * first), CornerRadius(w / 2))
                if (next > 0.02f) drawRoundRect(Ink.Accent, Offset(x - w / 2, middle + 2.dp.toPx()), Size(w, tall * next), CornerRadius(w / 2))
                x += step
                i++
            }
        }
    }
}

/** The combination of the action under the mouse, as keys on a keyboard, and what it does. */
@Composable
private fun KeysPreview(action: HotkeyAction, modifier: Modifier) {
    val combo = GlobalKeys.bindings[action]
    Column(
        modifier.previewFrame().background(Ink.Raised).padding(24.dp).alpha(if (GlobalKeys.on) 1f else 0.4f).testTag("preview-keys"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val keys = combo?.label?.split("+") ?: listOf(S.hotkeyNone)
            keys.forEach { key ->
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Ink.SurfaceHighest).padding(bottom = 5.dp)) {
                    Box(
                        Modifier.widthIn(min = 64.dp).height(60.dp).clip(RoundedCornerShape(12.dp)).background(Ink.SurfaceHigh)
                            .border(1.dp, Ink.Hairline, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(key, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = Ink.Text, maxLines = 1) }
                }
            }
        }
        Text(action.title, style = MaterialTheme.typography.titleLarge, color = Ink.Text, modifier = Modifier.padding(top = 26.dp))
    }
}
