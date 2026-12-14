package dev.echo.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The picture behind the app: a file in the data folder, or null for plain. Saved by Main. */
object BackdropImage {
    var path by mutableStateOf<String?>(null)
}

/** Your own picture behind the whole app, if you chose one in Settings; nothing otherwise. */
@Composable
fun Backdrop() {
    // TODO(backdrop agent)
}

/** The Settings row: choose a picture, or go back to plain. */
@Composable
fun BackdropRow() {
    // TODO(backdrop agent)
}
