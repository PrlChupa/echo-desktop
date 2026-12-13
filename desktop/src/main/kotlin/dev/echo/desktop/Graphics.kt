package dev.echo.desktop

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether Echo's window can be seen right now. Endless animations (the wave, the bars by the
 * name) rest while it can't: minimized or in the tray, nobody is looking, and every frame they
 * asked for would still be drawn, blur and all.
 */
val LocalOnScreen = compositionLocalOf { true }

/**
 * How much the picture may cost. Light graphics are for weak computers: glass without the blur
 * (a calm solid pane instead) and fewer frames for what moves. Picked by itself on a weak machine,
 * and either way can be changed in the settings.
 */
object Graphics {
    var lite by mutableStateOf(false)

    /**
     * Four threads or fewer (a 2015 laptop's dual-core i5 shows as 4), or less than 6 GB of
     * memory: an older or a budget computer. Blur and smooth motion are what
     * such a machine feels first.
     */
    val weakMachine: Boolean by lazy { isWeak(Runtime.getRuntime().availableProcessors(), totalMemoryBytes()) }

    internal fun isWeak(cores: Int, memoryBytes: Long): Boolean =
        cores <= WEAK_CORES || (memoryBytes in 1 until WEAK_MEMORY_BYTES)

    private fun totalMemoryBytes(): Long = runCatching {
        (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize
    }.getOrDefault(0L)

    private const val WEAK_CORES = 4
    private const val WEAK_MEMORY_BYTES = 6L * 1024 * 1024 * 1024
}
