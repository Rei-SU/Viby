package space.ondavi.android

import android.text.format.DateUtils
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val LIKED_SONGS = "liked"
internal const val LISTENING_HISTORY = "history"

internal class LibraryActions(
    val playable: (Song) -> Boolean,
    val toggleFavorite: (Song) -> Unit,
    val addSongsToPlaylist: (List<Song>) -> Unit,
    val enqueueSongs: (List<Song>, Boolean) -> Unit,
    val downloads: DownloadActions,
    val openCatalog: ((CatalogEntry) -> Unit)? = null,
    val startRadio: ((Song) -> Unit)? = null,
    val openTrackTarget: ((Song) -> Unit)? = null
) {
    fun addToPlaylist(song: Song) = addSongsToPlaylist(listOf(song))
    fun enqueue(song: Song, next: Boolean) = enqueueSongs(listOf(song), next)
}

@Composable
internal fun CollectionQueueActions(songs: List<Song>, actions: LibraryActions, close: () -> Unit, includeQueue: Boolean = false) {
    DropdownMenuItem(text = { Text("Play next") }, enabled = songs.any(actions.playable), onClick = {
        close()
        actions.enqueueSongs(songs, true)
    })
    if (includeQueue) DropdownMenuItem(text = { Text("Add to queue") }, enabled = songs.any(actions.playable), onClick = {
        close()
        actions.enqueueSongs(songs, false)
    })
    DropdownMenuItem(text = { Text("Add all to playlist") }, enabled = songs.isNotEmpty(), onClick = {
        close()
        actions.addSongsToPlaylist(songs)
    })
}

private val heartPath =
    "M20.8 4.6a5.5 5.5 0 0 0 -7.8 0L12 5.7l-1 -1.1a5.5 5.5 0 0 0 -7.8 7.8L12 21.2l8.8 -8.8a5.5 5.5 0 0 0 0 -7.8z"
private val emptyHeart = playerIcon("Like", heartPath, filled = false)
private val filledHeart = playerIcon("Liked", heartPath)

@Composable
internal fun FavoriteButton(liked: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (liked) filledHeart else emptyHeart,
            contentDescription = if (liked) "Unlike song" else "Like song",
            tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(23.dp)
        )
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun SongRow(
    song: Song,
    liked: Boolean,
    loader: BitmapLoader,
    actions: LibraryActions,
    onPlay: () -> Unit,
    subtitle: String = song.artist,
    trackNumber: Int? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    linkTitle: Boolean = true,
    highlighted: Boolean = false
) {
    val playable = actions.playable(song)
    val details = if (actions.downloads.saved(song)) {
        listOf(subtitle, "Downloaded").filter(String::isNotBlank).joinToString(" · ")
    } else subtitle
    val canLinkCredits = actions.openCatalog != null && song.metadata.artists.isNotEmpty() &&
        (subtitle == song.artist || subtitle.startsWith("${song.artist} · "))
    ListItem(
        modifier = Modifier.clickable(enabled = playable, onClickLabel = "Play ${song.title}", onClick = onPlay),
        colors = ListItemDefaults.colors(
            containerColor = if (highlighted) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent
        ),
        leadingContent = {
            if (trackNumber == null) {
                Artwork(song.artwork, loader, Modifier.size(44.dp))
            } else {
                Text(
                    trackNumber.toString(),
                    Modifier.width(24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        },
        headlineContent = { SongTitle(song, actions.openTrackTarget.takeIf { linkTitle }) },
        supportingContent = details.takeIf(String::isNotBlank)?.let { label ->
            {
                if (canLinkCredits) {
                    val suffix = label.removePrefix(song.artist).removePrefix(" · ")
                    ArtistCredits(song.artist, song.metadata.artists, actions.openCatalog, maxLines = 1, suffix = suffix)
                } else Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FavoriteButton(liked) { actions.toggleFavorite(song) }
                TrackMenu { close ->
                    DropdownMenuItem(text = { Text("Play") }, enabled = playable, onClick = {
                        close()
                        onPlay()
                    })
                    DropdownMenuItem(
                        text = { Text("Play next") }, enabled = playable, onClick = {
                            close()
                            actions.enqueue(song, true)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Add to queue") }, enabled = playable, onClick = {
                            close()
                            actions.enqueue(song, false)
                        }
                    )
                    DropdownMenuItem(text = { Text("Add to playlist") }, onClick = {
                        close()
                        actions.addToPlaylist(song)
                    })
                    DownloadSongMenu(song, actions.downloads, close)
                    TrackNavigationMenu(song, actions.openCatalog, close, actions.startRadio)
                    if (onMoveUp != null) DropdownMenuItem(text = { Text("Move up") }, onClick = {
                        close()
                        onMoveUp()
                    })
                    if (onMoveDown != null) DropdownMenuItem(text = { Text("Move down") }, onClick = {
                        close()
                        onMoveDown()
                    })
                    if (onRemove != null) DropdownMenuItem(text = { Text("Remove from playlist") }, onClick = {
                        close()
                        onRemove()
                    })
                }
            }
        }
    )
}

@Composable
internal fun SongTitle(song: Song, open: ((Song) -> Unit)?) {
    Text(
        song.title,
        modifier = if (open != null && catalogSongId.matches(song.id)) {
            Modifier.clickable(onClickLabel = "Open release for ${song.title}") { open(song) }
        } else Modifier,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
@OptIn(UnstableApi::class)
internal fun HomeScreen(
    library: LibrarySnapshot,
    favorites: Set<String>,
    loader: BitmapLoader,
    actions: LibraryActions,
    onPlay: (Song) -> Unit,
    onPlayShelf: (List<Song>, Int) -> Unit,
    onOpenCollection: (String) -> Unit,
    onFindMusic: () -> Unit,
    canSearch: Boolean,
    discovery: DiscoveryHome?,
    discoveryFailed: Boolean,
    retryDiscovery: () -> Unit,
    modifier: Modifier = Modifier
) {
    val recent = library.history.distinctBy { it.song.id }.take(4)
    val now = System.currentTimeMillis()
    val sevenDays = now - 7 * 24 * 60 * 60 * 1_000L
    val weekly = library.history.filter { it.playedAt in sevenDays until now }
    val tracks = weekly.map { it.song.id }.distinct().size
    val artists = weekly.filter { it.song.artist.isNotBlank() || it.song.metadata.artists.isNotEmpty() }
        .groupBy { it.song.metadata.artists.firstOrNull()?.title ?: it.song.artist }
        .entries.sortedWith(compareByDescending<Map.Entry<String, List<ListeningEntry>>> {
            it.value.sumOf(ListeningEntry::summarySeconds)
        }.thenByDescending { it.value.size }).take(5)
    val dayFormatter = DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()).withZone(ZoneId.systemDefault())
    val busiestDay = weekly.groupBy { Instant.ofEpochMilli(it.playedAt).atZone(ZoneId.systemDefault()).toLocalDate() }
        .values.maxWithOrNull(compareBy<List<ListeningEntry>> { it.sumOf(ListeningEntry::summarySeconds) }.thenBy { it.size })
        ?.firstOrNull()?.let { dayFormatter.format(Instant.ofEpochMilli(it.playedAt)) }
    val listening = weekly.sumOf(ListeningEntry::summarySeconds) * 1_000L
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item("home-title") {
            Text("Home", style = MaterialTheme.typography.headlineLarge)
        }
        item("recent") {
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(bottom = 8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Recently played", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        if (recent.isNotEmpty()) {
                            TextButton(onClick = { onOpenCollection(LISTENING_HISTORY) }) { Text("View all") }
                        }
                    }
                    if (recent.isEmpty()) {
                        Column(
                            Modifier.padding(start = 18.dp, top = 10.dp, end = 18.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Your recent plays will show up here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(onClick = onFindMusic) { Text(if (canSearch) "Find music" else "Open audio") }
                        }
                    } else {
                        recent.forEach { entry ->
                            SongRow(entry.song, entry.song.id in favorites, loader, actions, { onPlay(entry.song) })
                        }
                    }
                }
            }
        }
        item("week") {
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Last 7 days", style = MaterialTheme.typography.titleLarge)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ListeningStat(weekly.size.toString(), "Plays", Modifier.weight(1f))
                        ListeningStat(tracks.toString(), "Tracks", Modifier.weight(1f))
                        ListeningStat(if (listening > 0) elapsed(listening) else "—", "Listening time", Modifier.weight(1.5f))
                    }
                    if (artists.isNotEmpty()) {
                        GlassDivider()
                        Text("Top artists", style = MaterialTheme.typography.titleMedium)
                        artists.forEach { (name, plays) ->
                            val artist = plays.firstNotNullOfOrNull { it.song.metadata.artists.firstOrNull() }
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    name, Modifier.weight(1f).then(
                                        if (artist != null && actions.openCatalog != null) Modifier.clickable {
                                            actions.openCatalog.invoke(artist.entry(CatalogKind.Artist))
                                        } else Modifier
                                    ), maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                val amount = plays.sumOf(ListeningEntry::summarySeconds) * 1_000L
                                Text(
                                    if (amount > 0) "${count(plays.size, "play")} · ${elapsed(amount)}"
                                    else count(plays.size, "play"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (busiestDay != null) {
                        GlassDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Most active day", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(busiestDay)
                        }
                    }
                }
            }
        }
        item("liked") {
            GlassPanel(Modifier.fillMaxWidth()) {
                CollectionLink("Liked Songs", count(library.favorites.size, "song"), emptyHeart) { onOpenCollection(LIKED_SONGS) }
            }
        }
        if (canSearch && discovery == null) item("discovery-status") {
            if (discoveryFailed) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Couldn’t load discovery.", Modifier.weight(1f))
                TextButton(onClick = retryDiscovery) { Text("Retry") }
            } else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (discovery != null && discovery.moods.isNotEmpty()) item("moods") {
            MoodRail(discovery.moods) { actions.openCatalog?.invoke(it) }
        }
        discovery?.shelves?.forEachIndexed { index, shelf ->
            item("discovery-$index") {
                DiscoveryRail(shelf, loader, onOpen = { actions.openCatalog?.invoke(it) }, onPlay = onPlayShelf)
            }
        }
    }
}

@Composable
private fun ListeningStat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun LibraryIndex(
    library: LibrarySnapshot,
    loader: BitmapLoader,
    onOpenCollection: (String) -> Unit,
    showDownloads: Boolean,
    onOpenAlbum: ((CatalogEntry) -> Unit)?,
    onCreatePlaylist: () -> Unit,
    onImportPlaylist: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 10.dp)) {
        item("heading") {
            Text("Library", Modifier.padding(horizontal = 20.dp, vertical = 18.dp), style = MaterialTheme.typography.headlineLarge)
            GlassPanel(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Column {
                    CollectionLink("Liked Songs", count(library.favorites.size, "song"), emptyHeart) { onOpenCollection(LIKED_SONGS) }
                    GlassDivider(Modifier.padding(horizontal = 16.dp))
                    CollectionLink("Listening History", count(library.history.size, "play"), HistoryIcon) { onOpenCollection(LISTENING_HISTORY) }
                    if (showDownloads) {
                        GlassDivider(Modifier.padding(horizontal = 16.dp))
                        CollectionLink("Downloads", "Listen offline", DownloadIcon) { onOpenCollection(DOWNLOADS) }
                    }
                }
            }
        }
        if (onOpenAlbum != null) {
            item("albums") {
                Text("Saved albums", Modifier.padding(start = 20.dp, top = 22.dp, end = 20.dp, bottom = 6.dp), style = MaterialTheme.typography.titleLarge)
                if (library.albums.isEmpty()) {
                    Text(
                        "Save an album from Search to find it here.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            items(library.albums, key = { "album-${it.id}" }) { album ->
                CatalogRow(album, loader) { onOpenAlbum(album) }
            }
        }
        item("playlists") {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, top = 10.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Playlists", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onCreatePlaylist) { Text("New playlist") }
            }
            if (library.playlists.isEmpty()) {
                Text(
                    "Create a playlist to collect songs.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium
                )
            }
            if (onImportPlaylist != null) {
                TextButton(onClick = onImportPlaylist, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Import playlist")
                }
            }
        }
        items(library.playlists, key = LocalPlaylist::id) { playlist ->
            CollectionLink(playlist.name, count(playlist.songs.size, "song")) { onOpenCollection(playlist.id) }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun LibraryCollection(
    id: String,
    library: LibrarySnapshot,
    favorites: Set<String>,
    loader: BitmapLoader,
    actions: LibraryActions,
    onBack: () -> Unit,
    onPlay: (List<Song>, Int, Boolean) -> Unit,
    onRename: (LocalPlaylist) -> Unit,
    onDelete: (LocalPlaylist) -> Unit,
    onMove: (String, Int) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val playlist = library.playlists.firstOrNull { it.id == id }
    val isHistory = id == LISTENING_HISTORY
    val title = when (id) {
        LIKED_SONGS -> "Liked Songs"
        LISTENING_HISTORY -> "Listening History"
        else -> playlist?.name ?: "Playlist"
    }
    val songs = when (id) {
        LIKED_SONGS -> library.favorites
        LISTENING_HISTORY -> library.history.map(ListeningEntry::song)
        else -> playlist?.songs.orEmpty()
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            OndaviBackButton(onBack)
            Text(title, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.headlineSmall)
            if (playlist != null || (!isHistory && songs.isNotEmpty())) TrackMenu { close ->
                if (songs.isNotEmpty()) CollectionQueueActions(songs, actions, close, includeQueue = true)
                if (playlist != null) {
                    DropdownMenuItem(text = { Text("Rename playlist") }, onClick = {
                        close()
                        onRename(playlist)
                    })
                    DropdownMenuItem(text = { Text("Delete playlist") }, onClick = {
                        close()
                        onDelete(playlist)
                    })
                }
            }
        }
        if (songs.isEmpty()) {
            val message = when (id) {
                LIKED_SONGS -> "Like a song from Search or Now Playing to keep it here."
                LISTENING_HISTORY -> "Your plays will appear here."
                else -> "Use a song’s menu to add it to this playlist."
            }
            Text(message, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        } else {
            if (!isHistory) Row(
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val playable = songs.any(actions.playable)
                Button(enabled = playable, onClick = { onPlay(songs, 0, false) }) { Text("Play all") }
                OutlinedButton(enabled = playable, onClick = { onPlay(songs, 0, true) }) { Text("Shuffle") }
            }
            if (playlist != null || id == LIKED_SONGS) {
                val offline = actions.downloads
                Row(Modifier.padding(horizontal = 20.dp)) {
                    CollectionDownloadButton(
                        DownloadGroup(
                            DownloadKind.LocalPlaylist, id, title, "",
                            songs.firstOrNull()?.artwork, offline.quality, songs
                        ),
                        offline, if (id == LIKED_SONGS) "Download Liked Songs" else "Download playlist"
                    )
                }
            }
            LazyColumn(contentPadding = PaddingValues(bottom = 10.dp)) {
                items(songs.size, key = { if (isHistory) library.history[it].id else songs[it].id }) { index ->
                    val song = songs[index]
                    val subtitle = if (isHistory) {
                        val relative = DateUtils.getRelativeTimeSpanString(
                            library.history[index].playedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                        ).toString()
                        listOf(song.artist, relative).filter(String::isNotBlank).joinToString(" · ")
                    } else song.artist
                    SongRow(
                        song, song.id in favorites, loader, actions,
                        onPlay = { if (isHistory) onPlay(listOf(song), 0, false) else onPlay(songs, index, false) },
                        subtitle = subtitle,
                        onMoveUp = if (playlist != null && index > 0) ({ onMove(song.id, -1) }) else null,
                        onMoveDown = if (playlist != null && index < songs.lastIndex) ({ onMove(song.id, 1) }) else null,
                        onRemove = if (playlist == null) null else ({ onRemove(song.id) })
                    )
                }
            }
        }
    }
}

@Composable
private fun CollectionLink(title: String, subtitle: String, icon: ImageVector? = null, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = icon?.let {
            {
                Box(
                    Modifier.size(38.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(it, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            Icon(
                CollectionChevron, null, Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    )
}

internal fun count(number: Int, singular: String): String = "$number $singular${if (number == 1) "" else "s"}"

private val CollectionChevron = playerIcon("Open collection", "M9 5l7 7-7 7", filled = false)
private val HistoryIcon = playerIcon("Listening History", "M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z M12 7v5l3 2", filled = false)
private val DownloadIcon = playerIcon("Download", "M12 4v12m-5-5 5 5 5-5M5 17v3h14v-3", filled = false)
