package space.ondavi.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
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
    OndaviAction(
        if (actions.existing(group) == null) label else "View download",
        { actions.choose(group) }, primary = false, enabled = actions.enabled(group)
    )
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
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = OndaviSpace.screen, end = OndaviSpace.screen, bottom = OndaviSpace.screen),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
    ) {
        item("heading") { UtilityHeader(group?.title ?: "Downloads", onBack) }
        if (state.unavailable) {
            item("error") { UtilityNotice("Couldn’t open downloads.", error = true) }
        } else if (!state.ready) {
            item("loading") { OndaviSkeleton("Loading downloads") }
        } else if (group == null) {
            val (playable, remaining) = state.groups.partition { state.downloaded(it).isNotEmpty() }
            if (state.groups.isEmpty()) item("empty") {
                OndaviMessage("No downloads yet", "Download a song, album, or playlist to listen offline.", DownloadsIcon)
            }
            if (playable.isNotEmpty()) item("playable-heading") { BrowseSectionTitle("Available offline") }
            items(playable, key = DownloadGroup::id) { entry ->
                DownloadRow(entry.title, state.summary(entry), onOpen = { onOpen(entry.id) }, artwork = {
                    Artwork(entry.artwork, loader, Modifier.size(OndaviSpace.artwork))
                }) { Icon(DownloadChevron, null, Modifier.size(OndaviSpace.smallIcon), tint = OndaviColor.muted) }
            }
            if (remaining.isNotEmpty() || state.paused || state.forcedOffline || state.groups.any(state::allowsCancel)) {
                item("transfers") {
                    Column(
                        Modifier.padding(top = OndaviSpace.medium),
                        verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
                    ) {
                        BrowseSectionTitle("Transfers")
                        if (state.forcedOffline) UtilityNotice("Transfers are paused in Offline mode.")
                        if (state.paused || state.groups.any(state::allowsCancel)) {
                            OndaviAction(
                                if (state.paused) "Resume downloads" else "Pause downloads",
                                { onPaused(!state.paused) }, primary = false
                            )
                        }
                    }
                }
                items(remaining, key = DownloadGroup::id) { entry ->
                    DownloadRow(entry.title, state.summary(entry), onOpen = { onOpen(entry.id) }, artwork = {
                        Artwork(entry.artwork, loader, Modifier.size(OndaviSpace.artwork))
                    }) { Icon(DownloadChevron, null, Modifier.size(OndaviSpace.smallIcon), tint = OndaviColor.muted) }
                }
            }
            item("settings") {
                Column(
                    Modifier.padding(top = OndaviSpace.medium),
                    verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
                ) {
                    BrowseSectionTitle("Download settings")
                    UtilityPanel {
                        Text("${Formatter.formatShortFileSize(context, state.bytes)} used", style = OndaviType.row)
                        Row(
                            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
                        ) {
                            Text("Unmetered networks only", Modifier.weight(1f), style = OndaviType.body)
                            OndaviToggle(state.unmeteredOnly, onUnmeteredOnly, "Unmetered networks only")
                        }
                        if (Build.VERSION.SDK_INT >= 33 && !notificationsAllowed) {
                            OndaviAction("Enable download notifications", primary = false, onClick = {
                                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            })
                        }
                    }
                }
            }
        } else {
            val available = state.downloaded(group)
            val trackStates = group.tracks.keys.map { state.transfers[it] }
            val active = state.allowsCancel(group)
            val retry = group.cancelled || trackStates.any { it?.stage == DownloadStage.Failed }
            item("download-header") {
                UtilityPanel {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
                    ) {
                        Artwork(group.artwork, loader, Modifier.size(OndaviSpace.row))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)) {
                            if (group.subtitle.isNotBlank()) Text(group.subtitle, style = OndaviType.row)
                            Text(state.summary(group), style = OndaviType.body)
                            Text(
                                if (group.quality == AudioQuality.Best) "Best quality" else "Data Saver",
                                style = OndaviType.secondary, color = OndaviColor.muted
                            )
                        }
                    }
                    if (available.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                            OndaviAction(
                                if (group.kind == DownloadKind.Song) "Play" else "Play all",
                                { onPlay(available, 0, false, group.quality) }, enabled = playerReady
                            )
                            if (available.size > 1) OndaviAction(
                                "Shuffle", { onPlay(available, 0, true, group.quality) },
                                primary = false, enabled = playerReady
                            )
                        }
                    }
                    if (active) {
                        val fractions = trackStates.map { it?.progress?.coerceIn(0f, 1f) ?: 0f }
                        val indeterminate = trackStates.any { it?.stage == DownloadStage.Downloading && it.progress < 0 }
                        if (indeterminate) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else OndaviProgress(fractions.average().toFloat(), state.summary(group))
                    }
                    GlassDivider()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                        if (retry) OndaviAction(
                            "Retry download", { onRetry(group) }, enabled = canRequest, primary = false
                        )
                        if (active) TextButton(onClick = { onCancel(group) }) { Text("Cancel download") }
                        TextButton(onClick = { onRemove(group) }) { Text("Remove download", color = OndaviColor.danger) }
                    }
                }
            }
            item("tracks-heading") { BrowseSectionTitle("Tracks", Modifier.padding(top = OndaviSpace.medium)) }
            items(group.songs.size, key = { it }) { index ->
                val song = group.songs[index]
                val track = state.transfers[downloadKey(song, group.quality)]
                val canPlay = playerReady && track?.stage == DownloadStage.Saved
                DownloadRow(
                    song.title, state.trackStatus(group, track), enabled = canPlay, actionLabel = "Play ${song.title}",
                    failed = track?.stage == DownloadStage.Failed, onOpen = {
                        val availableIndex = group.songs.take(index).count {
                            state.transfers[downloadKey(it, group.quality)]?.stage == DownloadStage.Saved
                        }
                        onPlay(available, availableIndex, false, group.quality)
                    },
                    artwork = { Artwork(song.artwork, loader, Modifier.size(OndaviSpace.artwork)) }
                ) {
                    if (onOpenTrack != null) TrackMenu { close -> TrackNavigationMenu(song, onOpenTrack, close) }
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    title: String,
    status: String,
    onOpen: () -> Unit,
    enabled: Boolean = true,
    actionLabel: String? = null,
    failed: Boolean = false,
    artwork: @Composable () -> Unit,
    trailing: @Composable () -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = OndaviSpace.row).clip(OndaviShape.artwork)
                .clickable(enabled = enabled, onClickLabel = actionLabel, role = Role.Button, onClick = onOpen)
                .padding(vertical = OndaviSpace.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
        ) {
            artwork()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)) {
                Text(title, style = OndaviType.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(status, style = OndaviType.secondary, color = if (failed) OndaviColor.danger else OndaviColor.muted)
            }
        }
        trailing()
    }
}

private val DownloadsIcon = playerIcon("Downloads", "M12 3v13m-4-4 4 4 4-4 M5 17v3h14v-3", filled = false)
private val DownloadChevron = playerIcon("Open download", "M9 5l7 7-7 7", filled = false)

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
