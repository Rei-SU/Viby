package space.ondavi.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi

internal const val DOWNLOADS = "downloads"

internal class DownloadActions(
    val state: OfflineState,
    val quality: AudioQuality,
    val supported: Boolean,
    val canRequest: Boolean,
    val request: (DownloadGroup) -> Unit,
    val open: (String) -> Unit
) {
    fun enabled(group: DownloadGroup): Boolean =
        state.ready && !state.unavailable && (canRequest || existing(group) != null)

    fun song(song: Song) = DownloadGroup(
        DownloadKind.Song, song.id, song.title, song.artist, song.artwork, quality, listOf(song)
    )

    fun saved(song: Song): Boolean = !song.isLocal && state.savedQuality(song, quality) != null

    fun existing(group: DownloadGroup): DownloadGroup? = state.groups.firstOrNull { it.id == group.id }

    fun choose(group: DownloadGroup) {
        if (existing(group) == null) request(group) else open(group.id)
    }
}

@Composable
internal fun DownloadSongMenu(song: Song, actions: DownloadActions, close: () -> Unit) {
    if (!actions.supported || !catalogSongId.matches(song.id)) return
    val group = actions.song(song)
    DropdownMenuItem(
        text = { Text(if (actions.existing(group) == null) "Download song" else "View download") },
        enabled = actions.enabled(group),
        onClick = {
            close()
            actions.choose(group)
        }
    )
}

@Composable
internal fun CollectionDownloadButton(group: DownloadGroup, actions: DownloadActions, label: String) {
    if (!actions.supported || group.songs.none { catalogSongId.matches(it.id) }) return
    OutlinedButton(enabled = actions.enabled(group), onClick = { actions.choose(group) }) {
        Text(if (actions.existing(group) == null) label else "View download")
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun DownloadsScreen(
    state: OfflineState,
    canRequest: Boolean,
    group: DownloadGroup?,
    playerReady: Boolean,
    loader: BitmapLoader,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onPaused: (Boolean) -> Unit,
    onUnmeteredOnly: (Boolean) -> Unit,
    onCancel: (DownloadGroup) -> Unit,
    onRetry: (DownloadGroup) -> Unit,
    onRemove: (DownloadGroup) -> Unit,
    onPlay: (List<Song>, Int, Boolean, AudioQuality) -> Unit,
    modifier: Modifier = Modifier,
    onOpenTrack: ((CatalogEntry) -> Unit)? = null
) {
    val context = LocalContext.current
    var notificationsAllowed by remember(context) {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { notificationsAllowed = it }
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OndaviBackButton(onBack)
            Text(
                if (group == null) "Downloads" else group.title,
                Modifier.weight(1f).padding(horizontal = 8.dp),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.headlineSmall
            )
        }
        if (state.unavailable || !state.ready) {
            Text(
                if (state.unavailable) "Couldn’t open downloads." else "Loading downloads…",
                Modifier.padding(20.dp)
            )
            return@Column
        }
        if (group == null) {
            LazyColumn(contentPadding = PaddingValues(bottom = 12.dp)) {
                item("settings") {
                    GlassPanel(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(
                                "${Formatter.formatShortFileSize(context, state.bytes)} used",
                                style = MaterialTheme.typography.titleMedium
                            )
                            if (state.forcedOffline) Text(
                                "Transfers are paused in Offline mode.", color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Unmetered networks only", Modifier.weight(1f))
                                Switch(checked = state.unmeteredOnly, onCheckedChange = onUnmeteredOnly)
                            }
                            if (state.paused || state.groups.any(state::allowsCancel)) {
                                TextButton(onClick = { onPaused(!state.paused) }) {
                                    Text(if (state.paused) "Resume downloads" else "Pause downloads")
                                }
                            }
                            if (Build.VERSION.SDK_INT >= 33 && !notificationsAllowed) {
                                TextButton(onClick = {
                                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }) { Text("Enable download notifications") }
                            }
                        }
                    }
                    if (state.groups.isEmpty()) {
                        Text(
                            "Download a song, album, or playlist to listen offline.",
                            Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(state.groups, key = DownloadGroup::id) { entry ->
                    ListItem(
                        modifier = Modifier.clickable { onOpen(entry.id) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { Artwork(entry.artwork, loader, Modifier.size(48.dp)) },
                        headlineContent = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(state.summary(entry)) }
                    )
                }
            }
        } else {
            val available = state.downloaded(group)
            val trackStates = group.tracks.keys.map { state.transfers[it] }
            val active = state.allowsCancel(group)
            val retry = group.cancelled || trackStates.any { it?.stage == DownloadStage.Failed }
            LazyColumn(contentPadding = PaddingValues(bottom = 12.dp)) {
                item("download-header") {
                    GlassPanel(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Artwork(group.artwork, loader, Modifier.size(62.dp))
                                Column {
                                    if (group.subtitle.isNotBlank()) Text(group.subtitle)
                                    Text(state.summary(group), style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        if (group.quality == AudioQuality.Best) "Best quality" else "Data Saver",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                            if (active) {
                                val fractions = trackStates.map { it?.progress?.coerceIn(0f, 1f) ?: 0f }
                                val indeterminate = trackStates.any { it?.stage == DownloadStage.Downloading && it.progress < 0 }
                                if (indeterminate) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else LinearProgressIndicator(progress = { fractions.average().toFloat() }, Modifier.fillMaxWidth())
                            }
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (available.isNotEmpty()) {
                                    Button(
                                        enabled = playerReady,
                                        onClick = { onPlay(available, 0, false, group.quality) }
                                    ) { Text(if (group.kind == DownloadKind.Song) "Play" else "Play all") }
                                    if (available.size > 1) OutlinedButton(
                                        enabled = playerReady,
                                        onClick = { onPlay(available, 0, true, group.quality) }
                                    ) { Text("Shuffle") }
                                }
                                if (retry) OutlinedButton(enabled = canRequest, onClick = { onRetry(group) }) { Text("Retry download") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (active) TextButton(onClick = { onCancel(group) }) { Text("Cancel download") }
                                TextButton(onClick = { onRemove(group) }) { Text("Remove download") }
                            }
                        }
                    }
                }
                items(group.songs.size, key = { it }) { index ->
                    val song = group.songs[index]
                    val track = state.transfers[downloadKey(song, group.quality)]
                    val canPlay = playerReady && track?.stage == DownloadStage.Saved
                    ListItem(
                        modifier = Modifier.clickable(enabled = canPlay, onClickLabel = "Play ${song.title}") {
                            val availableIndex = group.songs.take(index).count {
                                state.transfers[downloadKey(it, group.quality)]?.stage == DownloadStage.Saved
                            }
                            onPlay(available, availableIndex, false, group.quality)
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { Artwork(song.artwork, loader, Modifier.size(42.dp)) },
                        headlineContent = { Text(song.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(state.trackStatus(group, track)) },
                        trailingContent = if (onOpenTrack == null) null else ({
                            TrackMenu { close -> TrackNavigationMenu(song, onOpenTrack, close) }
                        })
                    )
                }
            }
        }
    }
}

private fun OfflineState.summary(group: DownloadGroup): String {
    val complete = downloaded(group).size
    val status = when {
        complete == group.songs.size -> "Available offline"
        group.cancelled -> "Cancelled"
        paused -> "Paused"
        forcedOffline && allowsCancel(group) -> "Paused in Offline mode"
        waitingForNetwork && allowsCancel(group) -> if (unmeteredOnly) "Waiting for unmetered network" else "Waiting for connection"
        group.tracks.keys.any { transfers[it]?.stage == DownloadStage.Failed } -> "Download failed"
        else -> "Downloading"
    }
    return if (group.kind == DownloadKind.Song) status else "$complete/${group.songs.size} saved · $status"
}

private fun OfflineState.trackStatus(group: DownloadGroup, track: DownloadTransfer?): String = when (track?.stage) {
    DownloadStage.Saved -> "Downloaded"
    DownloadStage.Failed -> "Download failed"
    DownloadStage.Downloading -> if (track.progress >= 0) "${(track.progress * 100).toInt()}%" else "Downloading"
    DownloadStage.Removing -> "Removing…"
    else -> when {
        group.cancelled -> "Cancelled"
        paused -> "Paused"
        waitingForNetwork -> "Waiting for network"
        else -> "Queued"
    }
}
