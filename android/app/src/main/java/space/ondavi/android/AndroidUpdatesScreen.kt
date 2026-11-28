package space.ondavi.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val PROMPT_VERSION_LIMIT = 3

@Composable
internal fun AndroidUpdatesScreen(onBack: () -> Unit, modifier: Modifier = Modifier, offline: Boolean = false) {
    val context = LocalContext.current
    val client = remember(context) { AndroidUpdateClient(context) }
    val scope = rememberCoroutineScope()
    var checked by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var release by remember { mutableStateOf<AndroidRelease?>(null) }
    var apk by remember { mutableStateOf<AndroidUpdateClient.VerifiedApk?>(null) }
    var needsPermission by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<AndroidReleaseNotes>?>(null) }

    LaunchedEffect(context) {
        history = withContext(Dispatchers.IO) { AndroidReleaseHistory(context).all() }
    }

    fun runUpdate(status: String, action: suspend () -> Unit) {
        if (operation != null) return
        error = null
        operation = status
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.localizedMessage ?: "The Android update could not be completed."
            } finally {
                operation = null
            }
        }
    }

    fun open(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            error = "No app is available to open this action."
        } catch (_: SecurityException) {
            error = "Android blocked this action."
        }
    }

    Column(modifier.verticalScroll(rememberScrollState())) {
        UtilityHeader("Android updates", onBack, Modifier.padding(horizontal = OndaviSpace.medium))
        Column(
            Modifier.fillMaxWidth().padding(start = OndaviSpace.screen, end = OndaviSpace.screen, bottom = OndaviSpace.screen),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
        ) {
            UtilityPanel {
                Text("Installed version ${BuildConfig.VERSION_NAME}", style = OndaviType.row)
                if (!BuildConfig.DEBUG) {
                    if (offline) UtilityNotice("Turn off Offline mode to check for or download an update.")
                    OndaviAction(
                        "Check for updates",
                        enabled = operation == null && !offline,
                        primary = release == null,
                        onClick = {
                            checked = false
                            runUpdate("Checking for updates…") {
                                val available = client.findUpdate()
                                if (available != apk?.release) {
                                    apk = null
                                    needsPermission = false
                                }
                                release = available
                                checked = true
                            }
                        }
                    )
                    operation?.let { status ->
                        Text(status, style = OndaviType.body)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    error?.let { UtilityNotice(it, error = true) }
                    if (checked && release == null) UtilityNotice("Ondavi is up to date.")
                }
            }
            if (!BuildConfig.DEBUG) {
                release?.let { available ->
                    UtilityPanel {
                        BrowseSectionTitle("Version ${available.version.name} is available.")
                        val ready = apk
                        if (ready == null) {
                            OndaviAction(
                                "Download update",
                                enabled = operation == null && !offline,
                                onClick = { runUpdate("Downloading and verifying update…") { apk = client.download(available) } }
                            )
                        } else {
                            if (needsPermission) UtilityNotice(
                                "Allow Ondavi to install updates in Android Settings, then tap Install update again."
                            )
                            OndaviAction(
                                "Install update",
                                enabled = operation == null,
                                onClick = {
                                    runUpdate("Opening Android installer…") {
                                        if (client.canInstallUpdates()) {
                                            needsPermission = false
                                            val install = try {
                                                client.installIntent(ready)
                                            } catch (failure: IOException) {
                                                apk = null
                                                throw failure
                                            }
                                            open(install)
                                        } else {
                                            needsPermission = true
                                            open(client.allowUpdatesIntent())
                                        }
                                    }
                                }
                            )
                        }
                        TextButton(
                            enabled = !offline,
                            onClick = { open(Intent(Intent.ACTION_VIEW, Uri.parse(available.page))) }
                        ) { Text("Open release on GitHub") }
                    }
                }
            }
            OndaviAction(
                if (showHistory) "Hide release history" else "What's New",
                { showHistory = !showHistory }, primary = false
            )
            if (showHistory) {
                val entries = history
                when {
                    entries == null -> OndaviSkeleton("Loading Android release notes", rows = 2)
                    entries.isEmpty() -> UtilityNotice("No Android release notes are available.")
                    else -> UtilityPanel { AndroidNotesContent(entries) }
                }
            }
        }
    }
}

@Composable
internal fun AndroidWhatsNewPrompt() {
    val context = LocalContext.current
    val history = remember(context) { AndroidReleaseHistory(context) }
    var entries by remember(history) { mutableStateOf(emptyList<AndroidReleaseNotes>()) }
    LaunchedEffect(history) {
        if (!BuildConfig.DEBUG) entries = withContext(Dispatchers.IO) { history.unseen() }
    }
    if (entries.isEmpty()) return

    fun acknowledge() {
        history.acknowledge()
        entries = emptyList()
    }

    OndaviModal("What's New", ::acknowledge) {
        Column(
            Modifier.fillMaxWidth().padding(OndaviSpace.screen),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
        ) {
            BrowseSectionTitle("What's New")
            Column(
                Modifier.weight(1f, fill = false).heightIn(max = OndaviSpace.notesMaxHeight).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
            ) {
                AndroidNotesContent(entries.take(PROMPT_VERSION_LIMIT))
                val earlier = entries.size - PROMPT_VERSION_LIMIT
                if (earlier > 0) {
                    val versions = if (earlier == 1) "release" else "releases"
                    Text("$earlier earlier $versions in Settings under Android updates.", style = OndaviType.secondary, color = OndaviColor.muted)
                }
            }
            OndaviAction("Done", ::acknowledge)
        }
    }
}

@Composable
private fun AndroidNotesContent(entries: List<AndroidReleaseNotes>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)) {
        entries.forEachIndexed { index, entry ->
            if (index > 0) GlassDivider()
            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                BrowseSectionTitle("Version ${entry.version.name}")
                if (entry.date.isNotBlank()) Text(entry.date, style = OndaviType.secondary, color = OndaviColor.muted)
                entry.sections.forEach { section ->
                    Text(section.title, style = OndaviType.row)
                    section.items.forEach { item -> Text("• $item", style = OndaviType.body) }
                }
            }
        }
    }
}
