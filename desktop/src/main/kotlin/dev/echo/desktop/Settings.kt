package dev.echo.desktop

import java.io.File
import java.util.Properties

/** Small things Echo remembers between launches, in a plain properties file. */
class Settings(private val file: File) {
    private val props = Properties().apply {
        runCatching { file.inputStream().use(::load) }
    }

    var volume: Int
        get() = props.getProperty("volume")?.toIntOrNull()?.coerceIn(0, 100) ?: 100
        set(value) {
            props.setProperty("volume", value.coerceIn(0, 100).toString())
            save()
        }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            file.outputStream().use { props.store(it, "Echo") }
        }
    }
}
