package dev.echo.desktop

import kotlinx.coroutines.suspendCancellableCoroutine
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File
import javax.swing.SwingUtilities
import kotlin.coroutines.resume

/**
 * The system's own open-file window for a picture; null if nothing was picked.
 *
 * The modal dialog runs its own event loop. Opened straight from a Compose click or coroutine,
 * that loop re-enters Compose's dispatcher and the app dies with "Fatal exception in coroutines
 * machinery". So it is shown from a fresh event of its own, outside Compose, and the caller
 * suspends until it closes; Echo keeps drawing behind it.
 */
suspend fun pickPicture(title: String, extensions: Collection<String>): File? =
    suspendCancellableCoroutine { done ->
        SwingUtilities.invokeLater {
            val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? Frame
                ?: Frame.getFrames().firstOrNull { it.isVisible }
            val dialog = FileDialog(owner, title, FileDialog.LOAD)
            // Windows filters by this pattern; other systems by the filter below.
            dialog.file = extensions.joinToString(";") { "*.$it" }
            dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in extensions }
            dialog.isMultipleMode = false
            val picked = try {
                dialog.isVisible = true
                val name = dialog.file
                val dir = dialog.directory
                if (name == null || dir == null) null
                else File(dir, name).takeIf { it.isFile && it.extension.lowercase() in extensions }
            } catch (e: Exception) {
                null
            } finally {
                dialog.dispose()
            }
            if (done.isActive) done.resume(picked)
        }
    }
