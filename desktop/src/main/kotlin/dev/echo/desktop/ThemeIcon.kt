package dev.echo.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.res.loadXmlImageVector
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.xml.sax.InputSource
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Echo's own icon, one for each theme, with the same pictures as on Android: the window, the
 * taskbar and the shortcuts (see ShellLinks.kt) wear it.
 */
object ThemeIcon {
    /** The themes that have an icon. */
    val all: List<ThemeMode> = ThemeMode.entries - ThemeMode.System

    /** The icon picked in settings; null while it follows the theme. */
    var choice: ThemeMode? by mutableStateOf(null)

    val current: ThemeMode get() = of(choice, Ink.mode, Ink.systemLight)

    fun of(choice: ThemeMode?, theme: ThemeMode, systemLight: Boolean): ThemeMode = choice ?: recordOf(theme, systemLight)

    /** How the choice is kept: [AUTO] or the theme's name. Nothing kept means it follows the theme. */
    fun save(choice: ThemeMode?): String = choice?.name ?: AUTO
    fun load(kept: String?): ThemeMode? = all.find { it.name == kept }

    /** Every size Windows asks for: the title bar, the taskbar and the desktop at any display scale. */
    private val sizes = listOf(16, 20, 24, 32, 40, 48, 64, 128, 256)

    fun images(icon: ThemeMode): List<BufferedImage> = sizes.map { bitmap(icon, it).toAwtImage() }

    /** The icon as a file for shortcuts, drawn once and kept in [dir]. */
    fun file(icon: ThemeMode, dir: File): File {
        val file = File(dir, "${icon.name.lowercase()}-$DRAWING.ico")
        if (file.length() > 0) return file
        dir.mkdirs()
        val part = File(dir, "${file.name}.part")
        part.writeBytes(ico(icon))
        part.renameTo(file)
        return file
    }

    /** An .ico with a PNG for each size (Windows Vista and later). */
    internal fun ico(icon: ThemeMode): ByteArray {
        val pictures = sizes.map { png(bitmap(icon, it)) }
        val head = ByteBuffer.allocate(6 + 16 * sizes.size).order(ByteOrder.LITTLE_ENDIAN)
        head.putShort(0).putShort(1).putShort(sizes.size.toShort())
        var offset = head.capacity()
        sizes.zip(pictures).forEach { (size, png) ->
            val side = (if (size >= 256) 0 else size).toByte()
            head.put(side).put(side).put(0).put(0).putShort(1).putShort(32).putInt(png.size).putInt(offset)
            offset += png.size
        }
        return ByteArrayOutputStream().apply {
            write(head.array())
            pictures.forEach { write(it) }
        }.toByteArray()
    }

    private fun png(image: ImageBitmap): ByteArray =
        org.jetbrains.skia.Image.makeFromBitmap(image.asSkiaBitmap()).use { it.encodeToData()!!.bytes }

    private fun bitmap(icon: ThemeMode, px: Int): ImageBitmap {
        val image = ImageBitmap(px, px)
        val size = Size(px.toFloat(), px.toFloat())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), size) {
            with(ThemeIconPainter(icon)) { draw(size) }
        }
        return image
    }

    private const val AUTO = "Auto"

    /** Goes up when the pictures change: Windows remembers an icon by its file's name. */
    private const val DRAWING = 1
}

/** The icon of [icon]: what lies behind and the mark, on a rounded square from edge to edge. */
class ThemeIconPainter(private val icon: ThemeMode) : Painter() {
    override val intrinsicSize: Size get() = Size.Unspecified

    override fun DrawScope.onDraw() {
        val side = size.minDimension
        val corner = CornerRadius(side * 0.225f)
        val tile = Path().apply { addRoundRect(RoundRect(0f, 0f, side, side, corner)) }
        // The mark is 57 of the 108 units high, around (56.25, 54): it fills most of the tile, more when tiny.
        val scale = side * (if (side <= 32) 0.80f else 0.70f) / 57f
        clipPath(tile) {
            drawRect(if (icon == ThemeMode.Dark) Color(0xFF0C0C0D) else Color.White)
            withTransform({
                translate(side / 2 - 56.25f * scale, side / 2 - 54f * scale)
                scale(scale, scale, Offset.Zero)
            }) { layers(icon).forEach { it.draw(this) } }
        }
        // Black needs an edge on a dark desktop, white on a light one.
        val edge = when (icon) {
            ThemeMode.Dark -> Color.White.copy(alpha = 0.16f)
            ThemeMode.Light -> Color.Black.copy(alpha = 0.10f)
            else -> return
        }
        val line = maxOf(1f, side / 256)
        drawRoundRect(edge, Offset(line / 2, line / 2), Size(side - line, side - line), corner, Stroke(line))
    }

    override fun equals(other: Any?) = other is ThemeIconPainter && other.icon == icon
    override fun hashCode() = icon.hashCode()

    /** One shape of a picture, ready to draw. */
    private class Shape(private val of: VectorPath) {
        private val path = PathParser().addPathNodes(of.pathData).toPath()

        fun draw(scope: DrawScope) = with(scope) {
            of.fill?.let { drawPath(path, it, of.fillAlpha) }
            of.stroke?.let {
                drawPath(path, it, of.strokeAlpha, Stroke(of.strokeLineWidth, of.strokeLineMiter, of.strokeLineCap, of.strokeLineJoin))
            }
        }
    }

    private companion object {
        val read = java.util.concurrent.ConcurrentHashMap<ThemeMode, List<Shape>>()

        /** Android's own drawings (its icon_*.xml): Dark has only the mark. */
        fun layers(icon: ThemeMode): List<Shape> = read.getOrPut(icon) {
            listOf("back", "mark").flatMap { layer ->
                val name = "icons/${icon.name.lowercase()}_$layer.xml"
                val xml = ThemeIcon::class.java.classLoader.getResourceAsStream(name) ?: return@flatMap emptyList()
                xml.use { loadXmlImageVector(InputSource(it), Density(1f)) }.root.filterIsInstance<VectorPath>().map(::Shape)
            }
        }
    }
}
