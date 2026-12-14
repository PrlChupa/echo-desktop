package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.echo.player.sync.CloudSync

/** You, on this computer: name and avatar (a file in the data folder). Saved by Main. */
object Me {
    var name by mutableStateOf("")
    var avatar by mutableStateOf<String?>(null)
}

/** Your avatar, round: the picture you chose, or the first letter of your name. */
@Composable
fun ProfileAvatar(size: Dp, hovered: Boolean = false) {
    // TODO(profile agent)
    Box(Modifier.size(size).clip(CircleShape).background(Ink.SurfaceHigh))
}

/** Your profile: avatar, name and the account. */
@Composable
fun ProfileScreen(bottomInset: Dp = 0.dp, cloud: CloudSync? = null, login: Login? = null) {
    // TODO(profile agent)
}
