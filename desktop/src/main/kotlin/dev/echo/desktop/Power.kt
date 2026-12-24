package dev.echo.desktop

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer

/** Whether the computer should be spared: its battery is low, or Windows saves energy. */
internal object Power {
    /** What [read] found last. */
    @Volatile
    var saving = false
        private set

    fun read(): Boolean {
        saving = runCatching {
            val status = Memory(STATUS_BYTES)
            api.GetSystemPowerStatus(status) && spares(
                plugged = status.getByte(0).toInt() and 0xFF,
                percent = status.getByte(2).toInt() and 0xFF,
                saver = status.getByte(3).toInt() and 0xFF,
            )
        }.getOrDefault(false)
        return saving
    }

    /**
     * By what Windows tells. [plugged]: 0 on battery, 1 on the mains, 255 unknown. [percent]: 255 without a
     * battery. [saver]: 1 while the energy saver is on, by itself or by hand.
     */
    internal fun spares(plugged: Int, percent: Int, saver: Int): Boolean =
        saver == 1 || (plugged == 0 && percent <= LOW_PERCENT)

    private const val LOW_PERCENT = 20
    /** SYSTEM_POWER_STATUS: four bytes and two numbers. */
    private const val STATUS_BYTES = 12L

    private val api by lazy { Native.load("kernel32", PowerKernel32::class.java) }
}

private interface PowerKernel32 : Library {
    @Suppress("FunctionName")
    fun GetSystemPowerStatus(status: Pointer): Boolean
}
