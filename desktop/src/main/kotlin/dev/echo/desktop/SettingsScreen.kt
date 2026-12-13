package dev.echo.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
const val RELEASES_URL = "https://github.com/PrlChupa/echo-desktop/releases"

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

/** Settings: the theme, the language, and which Echo this is. */
@Composable
fun SettingsScreen(bottomInset: Dp = 0.dp) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = PagePadding, end = PagePadding, bottom = bottomInset + 32.dp),
    ) {
        Column(Modifier.widthIn(max = 640.dp)) {
            LargeTitle(S.settings)

            Group(S.appearance) {
                SettingRow(S.theme, S.themeHint) {
                    SegmentedControl(
                        options = listOf(ThemeMode.Dark, ThemeMode.Light, ThemeMode.System),
                        selected = Ink.mode,
                        label = {
                            when (it) {
                                ThemeMode.Dark -> S.themeDark
                                ThemeMode.Light -> S.themeLight
                                ThemeMode.System -> S.themeSystem
                            }
                        },
                        onSelect = { Ink.mode = it },
                        modifier = Modifier.width(360.dp),
                        tag = "theme",
                    )
                }
                Hairline()
                SettingRow(S.language, null) {
                    SegmentedControl(
                        options = Language.entries,
                        selected = Lang.current,
                        label = { it.nativeName },
                        onSelect = { Lang.current = it },
                        modifier = Modifier.width(220.dp),
                        tag = "language",
                    )
                }
            }

            Spacer(Modifier.height(28.dp))
            Group(S.about) { About() }
        }
    }
}

/** A titled card of rows, like a grouped list on Apple platforms. */
@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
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
private fun SettingRow(title: String, hint: String?, control: @Composable () -> Unit) {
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
private fun Hairline() {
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
