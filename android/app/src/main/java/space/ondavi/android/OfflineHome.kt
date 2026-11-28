package space.ondavi.android

import android.text.format.Formatter
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi

@Composable
@OptIn(UnstableApi::class)
internal fun OfflineHome(
    state: OfflineState,
    network: NetworkState,
    history: List<ListeningEntry>,
    loader: BitmapLoader,
    actions: LibraryActions,
    liked: Set<String>,
    playerReady: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onManage: () -> Unit,
    onOpenGroup: (String) -> Unit,
    onGoOnline: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val available = remember(state.groups, state.transfers) {
        state.groups.mapNotNull { group ->
            state.downloaded(group).takeIf(List<Song>::isNotEmpty)?.let { group to it }
        }
    }
    val songs = remember(available) { available.flatMap { it.second }.distinctBy(Song::id) }
    val recent = remember(history, songs) {
        val saved = songs.associateBy(Song::id)
        history.mapNotNull { saved[it.song.id] }.distinctBy(Song::id).take(5)
    }
    val standalone = remember(available) {
        available.filter { (group, _) -> group.kind == DownloadKind.Song }.flatMap { it.second }.distinctBy(Song::id)
    }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item("offline-heading") {
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Offline Home", style = MaterialTheme.typography.headlineMedium)
                    Text(if (network.forcedOffline) "Offline mode is on" else "No internet connection")
                    if (songs.isNotEmpty()) {
                        Text("${count(songs.size, "downloaded song")} · ${Formatter.formatShortFileSize(context, state.bytes)} used",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (songs.isNotEmpty()) Button(enabled = playerReady, onClick = { onPlay(songs, 0) }) {
                            Text("Play downloads")
                        }
                        OutlinedButton(onClick = onManage) { Text("Manage downloads") }
                        if (network.forcedOffline) OutlinedButton(onClick = onGoOnline) { Text("Go online") }
                    }
                }
            }
        }
        if (songs.isEmpty()) item("offline-empty") {
            val message = when {
                state.unavailable -> "Couldn’t open downloads."
                !state.ready -> "Loading downloads…"
                else -> "Nothing downloaded yet. Save music while online to listen here."
            }
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (recent.isNotEmpty()) item("offline-recent") {
            Text("Continue listening", style = MaterialTheme.typography.titleLarge)
        }
        items(recent, key = { "recent-${it.id}" }) { song ->
            SongRow(song, song.id in liked, loader, actions, { onPlay(recent, recent.indexOf(song)) })
        }
        for (kind in listOf(DownloadKind.Album, DownloadKind.Playlist)) {
            val groups = available.filter { (group, _) ->
                group.kind == kind || (kind == DownloadKind.Playlist && group.kind == DownloadKind.LocalPlaylist)
            }
            if (groups.isEmpty()) continue
            item("heading-${kind.name}") {
                Text(if (kind == DownloadKind.Album) "Albums" else "Playlists", style = MaterialTheme.typography.titleLarge)
            }
            items(groups, key = { it.first.id }) { (group, tracks) ->
                ListItem(
                    modifier = Modifier.clickable { onOpenGroup(group.id) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Artwork(group.artwork, loader, Modifier.size(48.dp)) },
                    headlineContent = { Text(group.title) },
                    supportingContent = { Text(count(tracks.size, "downloaded song")) }
                )
            }
        }
        if (standalone.isNotEmpty()) item("offline-songs") {
            Text("Songs", style = MaterialTheme.typography.titleLarge)
        }
        items(standalone, key = { "song-${it.id}" }) { song ->
            SongRow(song, song.id in liked, loader, actions, { onPlay(standalone, standalone.indexOf(song)) })
        }
    }
}
