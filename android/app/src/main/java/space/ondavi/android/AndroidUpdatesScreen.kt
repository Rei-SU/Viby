package space.ondavi.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            OndaviBackButton(onBack, Modifier.padding(horizontal = 10.dp))
            Text("Android updates", style = MaterialTheme.typography.headlineSmall)
        }
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Installed version ${BuildConfig.VERSION_NAME}")
            if (!BuildConfig.DEBUG) {
                Button(
                    enabled = operation == null && !offline,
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
                ) { Text("Check for updates") }
                if (offline) Text("Turn off Offline mode to check for or download an update.")
                operation?.let { status ->
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(status)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (checked && release == null) Text("Ondavi is up to date.")

                release?.let { available ->
                    Text("Version ${available.version.name} is available.")
                    TextButton(
                        enabled = !offline,
                        onClick = { open(Intent(Intent.ACTION_VIEW, Uri.parse(available.page))) }
                    ) {
                        Text("Open release on GitHub")
                    }
                    val ready = apk
                    if (ready == null) {
                        Button(
                            enabled = operation == null && !offline,
                            onClick = { runUpdate("Downloading and verifying update…") { apk = client.download(available) } }
                        ) { Text("Download update") }
                    } else {
                        if (needsPermission) Text("Allow Ondavi to install updates in Android Settings, then tap Install update again.")
                        Button(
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
                        ) { Text("Install update") }
                    }
                }
            }
            TextButton(onClick = { showHistory = !showHistory }) {
                Text(if (showHistory) "Hide release history" else "What's New")
            }
            if (showHistory) {
                val entries = history
                when {
                    entries == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    entries.isEmpty() -> Text("No Android release notes are available.")
                    else -> AndroidNotesContent(entries)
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

    AlertDialog(
        onDismissRequest = ::acknowledge,
        title = { Text("What's New") },
        text = {
            Column(
                Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AndroidNotesContent(entries.take(PROMPT_VERSION_LIMIT))
                val earlier = entries.size - PROMPT_VERSION_LIMIT
                if (earlier > 0) {
                    val versions = if (earlier == 1) "release" else "releases"
                    Text("$earlier earlier $versions in Settings under Android updates.")
                }
            }
        },
        confirmButton = { TextButton(onClick = ::acknowledge) { Text("Done") } }
    )
}

@Composable
private fun AndroidNotesContent(entries: List<AndroidReleaseNotes>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        entries.forEach { entry ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Version ${entry.version.name}", style = MaterialTheme.typography.titleMedium)
                if (entry.date.isNotBlank()) Text(entry.date, style = MaterialTheme.typography.bodySmall)
                entry.sections.forEach { section ->
                    Text(section.title, style = MaterialTheme.typography.titleSmall)
                    section.items.forEach { item -> Text("• $item") }
                }
            }
        }
    }
}
