package dev.echo.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The app's side of [Updater]: the checks in the background, "Later", the download job and the
 * notice. Main.kt sets [updater]; without one (tests, previews) nothing about updates shows.
 */
object Updates {
    var updater: Updater? by mutableStateOf(null)
    /** Check by itself on start and every few hours (a setting). */
    var auto by mutableStateOf(true)
    var snooze by mutableStateOf(UpdateSnooze.None)
    /** Bumped every minute, so a snooze that ran out shows the notice again. */
    var clock by mutableLongStateOf(System.currentTimeMillis())
    /** Called once the installer is running: Echo saves and exits, so the installer finds it gone. */
    var quit: () -> Unit = {}

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val none = MutableStateFlow<UpdateStatus>(UpdateStatus.Unknown)

    val status: StateFlow<UpdateStatus> get() = updater?.status ?: none

    fun checkNow() {
        val u = updater ?: return
        scope.launch { u.check(manual = true) }
    }

    fun install(release: Release) {
        val u = updater ?: return
        if (job?.isActive == true) return
        job = scope.launch {
            u.installLatest(release)
            if (u.status.value is UpdateStatus.Installing && !InstalledEcho.dryRun) {
                // Give the installer a moment to show its window before Echo's goes.
                delay(800)
                quit()
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun later(release: Release) {
        snooze = UpdateSnooze.of(release, System.currentTimeMillis())
    }

    /** Starts the checks: soon after start (not in the way of the first screen), then every few hours. */
    suspend fun runChecks() {
        delay(15_000)
        while (true) {
            if (auto) updater?.check()
            clock = System.currentTimeMillis()
            var waited = 0L
            while (waited < Updater.CHECK_EVERY_MS) {
                delay(60_000)
                waited += 60_000
                clock = System.currentTimeMillis()
            }
        }
    }

    fun openPage(release: Release?) {
        val url = release?.page ?: RELEASES_URL
        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
    }
}

/** The release to tell about in the notice, or null: none, hidden by "Later", or busy elsewhere. */
@Composable
private fun noticeRelease(): Release? {
    val status by Updates.status.collectAsState()
    val s = status as? UpdateStatus.Available ?: return null
    return s.release.takeUnless { Updates.snooze.hides(it, Updates.clock) }
}

/** Is there something new to show: a dot on the settings icon. */
@Composable
fun updateDot(): Boolean = noticeRelease() != null

/**
 * A quiet glass card at the top of the window when a new version is out. It never blocks
 * anything: "Later" puts it away for a day (or until an even newer version).
 */
@Composable
fun UpdateNotice(modifier: Modifier = Modifier) {
    val release = noticeRelease()
    var last by androidx.compose.runtime.remember { mutableStateOf<Release?>(null) }
    if (release != null) last = release
    AnimatedVisibility(
        release != null,
        modifier = modifier.padding(top = 16.dp),
        enter = slideInVertically(Motion.lively()) { -it * 2 } + fadeIn(Motion.quick()),
        exit = slideOutVertically(Motion.smooth()) { -it * 2 } + fadeOut(Motion.quick()),
    ) {
        val r = last ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(22.dp)
        Row(
            Modifier
                .widthIn(max = 620.dp)
                .shadow(16.dp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
                .glass(shape)
                .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                .testTag("update-notice"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                S.updateAvailable(r.version.toString()),
                style = MaterialTheme.typography.titleSmall,
                color = Ink.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (Updates.updater?.canInstall == true) {
                    CapsuleButton(S.updateNow, primary = true, modifier = Modifier.testTag("update-notice-install")) { Updates.install(r) }
                }
                CapsuleButton(S.whatsNew, modifier = Modifier.testTag("update-notice-page")) { Updates.openPage(r) }
                CapsuleButton(S.updateLater, modifier = Modifier.testTag("update-notice-later")) { Updates.later(r) }
            }
        }
    }
}

/**
 * In "About": whether this is the latest version, the download as it goes, and the setting for
 * checking by itself.
 */
@Composable
internal fun UpdateRows() {
    val updater = Updates.updater ?: return
    val status by updater.status.collectAsState()
    Hairline()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp).testTag("update-row")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(
                    when (val s = status) {
                        UpdateStatus.Unknown -> S.updatesTitle
                        UpdateStatus.Checking -> S.updateChecking
                        UpdateStatus.UpToDate -> S.updateLatest
                        UpdateStatus.CheckFailed -> S.updateCheckFailed
                        is UpdateStatus.Available -> S.updateAvailable(s.release.version.toString())
                        is UpdateStatus.Downloading -> S.updateDownloading(percent(s.done, s.total))
                        is UpdateStatus.Installing -> S.updateStarting
                        is UpdateStatus.Failed -> S.updateAvailable(s.release.version.toString())
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = Ink.Text,
                    modifier = Modifier.testTag("update-status"),
                )
                val hint = when (val s = status) {
                    is UpdateStatus.Failed -> when (s.problem) {
                        UpdateProblem.Network -> S.updateDownloadFailed
                        UpdateProblem.NoDigest -> S.updateNoChecksum
                        UpdateProblem.Mismatch -> S.updateBadFile
                        UpdateProblem.WrongSource -> S.updateBadFile
                        UpdateProblem.Launch -> S.updateLaunchFailed
                    }
                    is UpdateStatus.Available -> if (!updater.canInstall) S.updateManual else null
                    else -> null
                }
                if (hint != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status is UpdateStatus.Failed) Ink.Error else Ink.Faint,
                        modifier = Modifier.testTag("update-hint"),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (val s = status) {
                    is UpdateStatus.Available, is UpdateStatus.Failed -> {
                        val r = (s as? UpdateStatus.Available)?.release ?: (s as UpdateStatus.Failed).release
                        if (updater.canInstall) {
                            CapsuleButton(S.updateNow, primary = true, modifier = Modifier.testTag("update-install")) {
                                updater.dismissProblem()
                                Updates.install(r)
                            }
                        }
                        CapsuleButton(S.whatsNew, modifier = Modifier.testTag("update-page")) { Updates.openPage(r) }
                    }
                    is UpdateStatus.Downloading -> CapsuleButton(S.cancel, modifier = Modifier.testTag("update-cancel")) { Updates.cancel() }
                    is UpdateStatus.Installing -> Unit
                    else -> CapsuleButton(
                        S.checkUpdates,
                        enabled = status != UpdateStatus.Checking,
                        modifier = Modifier.testTag("update-check"),
                    ) { Updates.checkNow() }
                }
            }
        }
        val downloading = status as? UpdateStatus.Downloading
        if (downloading != null) {
            Spacer(Modifier.height(12.dp))
            ProgressLine(fraction(downloading.done, downloading.total))
        }
    }
    Hairline()
    SettingRow(S.autoUpdates, S.autoUpdatesHint) {
        SegmentedControl(
            options = listOf(false, true),
            selected = Updates.auto,
            label = { if (it) S.islandOn else S.islandOff },
            onSelect = { Updates.auto = it },
            modifier = Modifier.width(240.dp),
            tag = "autoUpdates",
        )
    }
}

@Composable
private fun ProgressLine(value: Float) {
    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Ink.SurfaceHigh).testTag("update-progress")) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(Ink.Text))
    }
}

private fun fraction(done: Long, total: Long) = if (total > 0) done.toFloat() / total else 0f

private fun percent(done: Long, total: Long) = (fraction(done, total) * 100).toInt().coerceIn(0, 100)

/** The little dot on the settings icon when a new version waits. */
@Composable
fun UpdateBadge(modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(Ink.Text)
            .testTag("update-dot"),
    )
}
