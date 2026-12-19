package dev.echo.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.sun.jna.Platform
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class HotkeysTest {

    @After
    fun reset() {
        GlobalKeys.on = true
        GlobalKeys.bindings = HotkeyAction.defaults
        GlobalKeys.busy = emptySet()
        GlobalKeys.capturing = false
        Lang.current = Language.Ru
    }

    @Test
    fun combinationsAreWrittenAndReadBack() {
        val combo = KeyCombo("Space", ctrl = true, alt = true)
        assertEquals("Ctrl+Alt+Space", combo.toString())
        assertEquals(combo, KeyCombo.parse("Ctrl+Alt+Space"))
        assertEquals(KeyCombo("Right", ctrl = true, alt = true), KeyCombo.parse(" ctrl + ALT + right "))
        assertEquals("Ctrl+Alt+→", KeyCombo("Right", ctrl = true, alt = true).label)
        assertEquals(KeyCombo("Right", ctrl = true, alt = true), KeyCombo.parse("Ctrl+Alt+→"))
        assertEquals("Ctrl+Shift+Win+F5", KeyCombo.parse("Win+Shift+Ctrl+F5").toString())
        // Every default survives the trip.
        HotkeyAction.entries.forEach { assertEquals(it.default, KeyCombo.parse(it.default.toString())) }
    }

    @Test
    fun badCombinationsAreRefused() {
        assertNull(KeyCombo.parse(null))
        assertNull(KeyCombo.parse(""))
        assertNull(KeyCombo.parse("Space")) // no modifier
        assertNull(KeyCombo.parse("Shift+A")) // Shift alone is a capital letter
        assertNull(KeyCombo.parse("Ctrl+Alt")) // no key
        assertNull(KeyCombo.parse("Ctrl+Alt+Banana"))
        assertNull(KeyCombo.parse("Hyper+A"))
    }

    @Test
    fun theDefaultsAreAllDifferentAndValid() {
        val combos = HotkeyAction.entries.map { it.default }
        assertEquals(combos.size, combos.toSet().size)
        assertTrue(combos.all { it.valid && it.ctrl && it.alt && !it.shift && !it.win })
        // No letters: Ctrl+Alt+letter is AltGr+letter, a character on many layouts.
        assertTrue(combos.none { it.key.length == 1 && it.key[0].isLetter() })
    }

    @Test
    fun capturingReadsKeys() {
        assertEquals(Capture.Cancel, capture(27, ctrl = false, alt = false, shift = false, win = false))
        assertEquals(Capture.Clear, capture(8, ctrl = false, alt = false, shift = false, win = false))
        assertEquals(Capture.Clear, capture(127, ctrl = true, alt = false, shift = false, win = false))
        assertEquals(Capture.Waiting, capture(17, ctrl = true, alt = false, shift = false, win = false))
        assertEquals(Capture.Waiting, capture(18, ctrl = true, alt = true, shift = false, win = false))
        assertEquals(Capture.Invalid, capture(32, ctrl = false, alt = false, shift = false, win = false))
        assertEquals(Capture.Invalid, capture(32, ctrl = false, alt = false, shift = true, win = false))
        assertEquals(Capture.Invalid, capture(0xBA, ctrl = true, alt = true, shift = false, win = false)) // ; isn't offered
        assertEquals(
            Capture.Picked(KeyCombo("P", ctrl = true, alt = true)),
            capture('P'.code, ctrl = true, alt = true, shift = false, win = false),
        )
        assertEquals(
            Capture.Picked(KeyCombo("Insert", win = true)),
            capture(155, ctrl = false, alt = false, shift = false, win = true),
        )
    }

    @Test
    fun aCombinationBelongsToOneActionOnly() {
        val bindings = HotkeyAction.defaults
        val next = HotkeyAction.Next.default
        assertNull(bindings.assign(HotkeyAction.Like, next))
        assertEquals(HotkeyAction.Next, bindings.holder(next, HotkeyAction.Like))
        // Its own combination again is fine, so is a free one, so is none.
        assertEquals(bindings, bindings.assign(HotkeyAction.Next, next))
        val free = KeyCombo("F9", ctrl = true, alt = true)
        assertEquals(free, bindings.assign(HotkeyAction.Like, free)!![HotkeyAction.Like])
        val cleared = bindings.assign(HotkeyAction.Like, null)!!
        assertNull(cleared[HotkeyAction.Like])
        // A cleared one doesn't count as taken.
        assertEquals(HotkeyAction.Next.default, cleared.assign(HotkeyAction.Next, HotkeyAction.Next.default)!![HotkeyAction.Next])
    }

    /** Stands in for Windows: some combinations are held by "another program". */
    private class FakeRegistrar(val taken: Set<KeyCombo>) : HotkeyRegistrar {
        val held = mutableMapOf<Int, KeyCombo>()
        override fun register(id: Int, combo: KeyCombo, repeats: Boolean): Boolean {
            if (combo in taken || combo in held.values) return false
            held[id] = combo
            return true
        }
        override fun unregister(id: Int) {
            held.remove(id)
        }
    }

    @Test
    fun combinationsHeldElsewhereAreReported() {
        val registrar = FakeRegistrar(taken = setOf(HotkeyAction.Louder.default))
        val hotkeys = GlobalHotkeys(registrar)
        val busy = hotkeys.apply(HotkeyAction.defaults, on = true)
        assertEquals(setOf(HotkeyAction.Louder), busy)
        assertEquals(HotkeyAction.entries.size - 1, registrar.held.size)
        // The ids lead back to the actions.
        registrar.held.forEach { (id, combo) -> assertEquals(combo, GlobalHotkeys.actionOf(id)!!.default) }

        // Moved to a free combination: nothing busy, the old registrations are gone.
        val moved = HotkeyAction.defaults + (HotkeyAction.Louder to KeyCombo("PageUp", ctrl = true, alt = true))
        assertEquals(emptySet<HotkeyAction>(), hotkeys.apply(moved, on = true))
        assertEquals(moved.values.toSet(), registrar.held.values.toSet())

        // Cleared ones aren't registered; off registers nothing.
        val oneCleared = moved + (HotkeyAction.Like to null)
        hotkeys.apply(oneCleared, on = true)
        assertFalse(HotkeyAction.Like.default in registrar.held.values)
        assertEquals(emptySet<HotkeyAction>(), hotkeys.apply(oneCleared, on = false))
        assertTrue(registrar.held.isEmpty())

        hotkeys.apply(moved, on = true)
        hotkeys.close()
        assertTrue(registrar.held.isEmpty())
    }

    @Test
    fun hotkeysAreRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertTrue(Settings(file).globalHotkeys)
            assertEquals(HotkeyAction.defaults, Settings(file).hotkeys)

            val changed = HotkeyAction.defaults +
                (HotkeyAction.Like to KeyCombo("F8", ctrl = true, shift = true)) +
                (HotkeyAction.ShowHide to null)
            Settings(file).hotkeys = changed
            Settings(file).globalHotkeys = false
            assertEquals(changed, Settings(file).hotkeys)
            assertFalse(Settings(file).globalHotkeys)

            // Something unreadable in the file falls back to the default.
            file.appendText("\nhotkey.Next=Ctrl+Nonsense\n")
            assertEquals(HotkeyAction.Next.default, Settings(file).hotkeys[HotkeyAction.Next])
        } finally {
            file.delete()
        }
    }

    /** In settings: a click, new keys, and the action has them; a taken one is refused with a note. */
    @Test
    fun aCombinationIsPickedInSettings() = runDesktopComposeUiTest {
        Lang.current = Language.En
        setContent { EchoTheme { androidx.compose.foundation.layout.Column { HotkeySettings() } } }

        onNodeWithTag("hotkey-Like").performClick()
        waitForIdle()
        assertTrue(GlobalKeys.capturing)
        onNodeWithTag("hotkey-Like").performKeyInput {
            withKeyDown(Key.CtrlLeft) { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionRight) } }
        }
        waitForIdle()
        onNodeWithText(S.hotkeyTaken(S.hotkeyNext)).assertExists()
        assertEquals(HotkeyAction.Like.default, GlobalKeys.bindings[HotkeyAction.Like])

        onNodeWithTag("hotkey-Like").performKeyInput {
            withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.F8) } }
        }
        waitForIdle()
        assertEquals(KeyCombo("F8", ctrl = true, shift = true), GlobalKeys.bindings[HotkeyAction.Like])
        assertFalse(GlobalKeys.capturing)
        onNodeWithText("Ctrl+Shift+F8").assertExists()

        // Backspace clears it.
        onNodeWithTag("hotkey-Like").performClick()
        waitForIdle()
        onNodeWithTag("hotkey-Like").performKeyInput { pressKey(Key.Backspace) }
        waitForIdle()
        assertNull(GlobalKeys.bindings[HotkeyAction.Like])

        // Esc leaves it as it was.
        onNodeWithTag("hotkey-Next").performClick()
        waitForIdle()
        onNodeWithTag("hotkey-Next").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(HotkeyAction.Next.default, GlobalKeys.bindings[HotkeyAction.Next])
        assertFalse(GlobalKeys.capturing)
    }

    /** Windows itself: a combination registers, a second hold of it fails, and it comes free again. */
    @Test
    fun windowsRegistersAndReportsTakenCombinations() {
        assumeTrue(Platform.isWindows())
        val windows = WindowsHotkeys.start { } ?: error("no hotkey thread")
        try {
            val rare = KeyCombo("F11", ctrl = true, alt = true, shift = true)
            assumeTrue("held by another program", windows.register(901, rare, repeats = false))
            assertFalse(windows.register(902, rare, repeats = false))
            windows.unregister(901)
            assertTrue(windows.register(902, rare, repeats = false))
            windows.unregister(902)
        } finally {
            windows.close()
        }
    }
}
