package space.ondavi.android

import android.text.format.Formatter
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
    val side = Modifier.padding(horizontal = OndaviSpace.screen)
    LazyColumn(modifier, contentPadding = PaddingValues(vertical = OndaviSpace.medium),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.screen)
    ) {
        item("offline-heading") {
            Column(side, verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                Text("Offline Home", Modifier.semantics { heading() }, style = OndaviType.screen)
                Text(if (network.forcedOffline) "Offline mode is on" else "No internet connection",
                    color = OndaviColor.muted, style = OndaviType.body)
                if (songs.isNotEmpty()) {
                    Text("${count(songs.size, "downloaded song")} · ${Formatter.formatShortFileSize(context, state.bytes)} used",
                        color = OndaviColor.muted, style = OndaviType.secondary)
                    OndaviAction("Play downloads", { onPlay(songs, 0) }, enabled = playerReady)
                }
            }
        }
        if (recent.isNotEmpty()) item("offline-recent") {
            SongArtworkShelf("Continue listening", recent, liked, loader, actions, onPlay = { onPlay(recent, it) })
        }
        item("offline-actions") {
            FlowRow(side, horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                OndaviAction("Manage downloads", onManage, primary = false)
                if (network.forcedOffline) OndaviAction("Go online", onGoOnline, primary = false)
            }
        }
        if (songs.isEmpty()) item("offline-empty") {
            val message = when {
                state.unavailable -> "Couldn’t open downloads."
                !state.ready -> "Loading downloads…"
                else -> "Nothing downloaded yet. Save music while online to listen here."
            }
            Column(side, verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)) {
                Text(message, color = OndaviColor.muted, style = OndaviType.body)
                if (!state.unavailable && !state.ready) OndaviSkeleton("Loading downloads", rows = 2)
            }
        }
        for (kind in listOf(DownloadKind.Album, DownloadKind.Playlist)) {
            val groups = available.filter { (group, _) ->
                group.kind == kind || (kind == DownloadKind.Playlist && group.kind == DownloadKind.LocalPlaylist)
            }
            if (groups.isEmpty()) continue
            item("offline-${kind.name}") {
                Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                    BrowseSectionTitle(if (kind == DownloadKind.Album) "Albums" else "Playlists", side)
                    LibraryArtworkRail {
                        items(groups, key = { it.first.id }) { (group, tracks) ->
                            LibraryArtworkCard(group.title, count(tracks.size, "downloaded song"), group.artwork, loader,
                                onOpen = { onOpenGroup(group.id) })
                        }
                    }
                }
            }
        }
        if (standalone.isNotEmpty()) item("offline-songs") {
            BrowseSectionTitle("Songs", side)
        }
        itemsIndexed(standalone, key = { _, song -> "song-${song.id}" }) { index, song ->
            SongRow(song, song.id in liked, loader, actions, { onPlay(standalone, index) })
        }
    }
}
