package space.ondavi.android

import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateUtils
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
            modifier = Modifier.size(OndaviSpace.icon)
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
    highlighted: Boolean = false,
    secondaryDetail: String? = null
) {
    val playable = actions.playable(song)
    ListItem(
        modifier = Modifier.clip(OndaviShape.artwork)
            .ondaviClickable(enabled = playable, onClickLabel = "Play ${song.title}", onClick = onPlay),
        colors = ListItemDefaults.colors(
            containerColor = if (highlighted) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent
        ),
        leadingContent = {
            if (trackNumber == null) {
                LibraryCover(song.artwork, loader, Modifier.size(OndaviSpace.artwork))
            } else {
                Text(
                    trackNumber.toString(),
                    Modifier.width(OndaviSpace.screen),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        },
        headlineContent = { SongTitle(song, actions.openTrackTarget.takeIf { linkTitle }, style = OndaviType.row) },
        supportingContent = {
            SongSubtitle(song, subtitle, actions)
            if (secondaryDetail != null) Text(secondaryDetail, color = OndaviColor.muted, style = OndaviType.secondary)
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FavoriteButton(liked) { actions.toggleFavorite(song) }
                SongMenu(song, playable, actions, onPlay, onMoveUp, onMoveDown, onRemove)
            }
        }
    )
}

@Composable
private fun SongMenu(
    song: Song,
    playable: Boolean,
    actions: LibraryActions,
    onPlay: () -> Unit,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null
) {
    TrackMenu { close ->
        DropdownMenuItem(text = { Text("Play") }, enabled = playable, onClick = {
            close()
            onPlay()
        })
        DropdownMenuItem(text = { Text("Play next") }, enabled = playable, onClick = {
            close()
            actions.enqueue(song, true)
        })
        DropdownMenuItem(text = { Text("Add to queue") }, enabled = playable, onClick = {
            close()
            actions.enqueue(song, false)
        })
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

@Composable
private fun SongSubtitle(song: Song, subtitle: String, actions: LibraryActions) {
    val detail = if (actions.downloads.saved(song)) {
        listOf(subtitle, "Downloaded").filter(String::isNotBlank).joinToString(" · ")
    } else subtitle
    if (actions.openCatalog != null && song.metadata.artists.isNotEmpty() &&
        (subtitle == song.artist || subtitle.startsWith("${song.artist} · "))
    ) {
        val suffix = detail.removePrefix(song.artist).removePrefix(" · ")
        ProvideTextStyle(OndaviType.secondary) {
            ArtistCredits(song.artist, song.metadata.artists, actions.openCatalog, maxLines = 1, suffix = suffix)
        }
    } else if (detail.isNotBlank()) {
        Text(detail, color = OndaviColor.muted, style = OndaviType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SongTitle(
    song: Song,
    open: ((Song) -> Unit)?,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = 2
) {
    Text(
        song.title,
        modifier = if (open != null && catalogSongId.matches(song.id)) {
            Modifier.ondaviClickable(onClickLabel = "Open release for ${song.title}") { open(song) }
        } else Modifier,
        style = style,
        maxLines = maxLines,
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
    modifier: Modifier = Modifier,
    canOpenAudio: Boolean = true
) {
    val recent = library.history.distinctBy { it.song.id }.take(4).map(ListeningEntry::song)
    val shelves = discovery?.shelves.orEmpty().filter { it.entries.isNotEmpty() }
    val lead = shelves.firstOrNull()
    val side = Modifier.padding(horizontal = OndaviSpace.screen)
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(vertical = OndaviSpace.medium),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.screen)
    ) {
        if (!canSearch) item("open-audio") {
            BrowseActionTile("Open audio", BrowseFileIcon, OndaviColor.marine, onFindMusic,
                side.fillMaxWidth(), enabled = canOpenAudio)
        }
        if (lead != null || (canSearch && discovery == null)) item("discovery-lead") {
            when {
                lead != null -> DiscoveryRail(
                    lead, loader, onOpen = { actions.openCatalog?.invoke(it) }, onPlay = onPlayShelf,
                    horizontalPadding = OndaviSpace.screen, featured = true
                )
                discoveryFailed -> OndaviMessage(
                    "Couldn’t load discovery.", "", SearchIcon, side,
                    actionLabel = "Retry", onAction = retryDiscovery, error = true
                )
                else -> OndaviSkeleton("Loading discovery", side, rows = 1)
            }
        }
        item("recent") {
            if (recent.isEmpty()) {
                Column(side, verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                    BrowseSectionTitle("Recently played")
                    Text("Your recent plays will show up here.", color = OndaviColor.muted, style = OndaviType.body)
                    if (canSearch) OndaviAction("Find music", onFindMusic)
                }
            } else {
                SongArtworkShelf(
                    "Recently played", recent, favorites, loader, actions,
                    onPlay = { index -> onPlay(recent[index]) },
                    headingAction = { BrowseTrailingAction("View all") { onOpenCollection(LISTENING_HISTORY) } },
                    coverWidth = if (lead == null) OndaviSpace.homeCoverWidth else OndaviSpace.railCard
                )
            }
        }
        if (discovery != null && discovery.moods.isNotEmpty()) item("moods") {
            MoodRail(discovery.moods) { actions.openCatalog?.invoke(it) }
        }
        item("week") { WeeklyListening(library.history, actions.openCatalog, side) }
        item("liked") {
            Box(side.fillMaxWidth().background(OndaviColor.raised, OndaviShape.card)) {
                CollectionLink("Liked Songs", count(library.favorites.size, "song"), emptyHeart) {
                    onOpenCollection(LIKED_SONGS)
                }
            }
        }
        shelves.drop(1).forEachIndexed { index, shelf ->
            item("discovery-$index") {
                DiscoveryRail(shelf, loader, onOpen = { actions.openCatalog?.invoke(it) }, onPlay = onPlayShelf,
                    horizontalPadding = OndaviSpace.screen)
            }
        }
    }
}

@Composable
private fun WeeklyListening(history: List<ListeningEntry>, openCatalog: ((CatalogEntry) -> Unit)?, modifier: Modifier) {
    val now = System.currentTimeMillis()
    val sevenDays = now - 7 * 24 * 60 * 60 * 1_000L
    val weekly = history.filter { it.playedAt in sevenDays until now }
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
    Column(
        modifier.fillMaxWidth().background(OndaviColor.raised, OndaviShape.card).padding(OndaviSpace.medium),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
    ) {
        BrowseSectionTitle("Last 7 days")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
            ListeningStat(weekly.size.toString(), "Plays", Modifier.weight(1f))
            ListeningStat(tracks.toString(), "Tracks", Modifier.weight(1f))
            ListeningStat(if (listening > 0) elapsed(listening) else "—", "Listening time", Modifier.weight(1.5f))
        }
        if (artists.isNotEmpty()) {
            GlassDivider()
            Column {
                Text("Top artists", style = OndaviType.row)
                artists.forEach { (name, plays) ->
                    val artist = plays.firstNotNullOfOrNull { it.song.metadata.artists.firstOrNull() }
                    val link = if (artist != null && openCatalog != null) {
                        Modifier.heightIn(min = OndaviSpace.touch).ondaviClickable(onClickLabel = "Open $name") {
                            openCatalog(artist.entry(CatalogKind.Artist))
                        }
                    } else Modifier.padding(vertical = OndaviSpace.half)
                    val amount = plays.sumOf(ListeningEntry::summarySeconds) * 1_000L
                    Row(
                        link.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(name, Modifier.weight(1f), style = OndaviType.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (amount > 0) "${count(plays.size, "play")} · ${elapsed(amount)}" else count(plays.size, "play"),
                            style = OndaviType.secondary, color = OndaviColor.muted, textAlign = TextAlign.End)
                    }
                }
            }
        }
        if (busiestDay != null) {
            GlassDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                Text("Most active day", Modifier.weight(1f), color = OndaviColor.muted, style = OndaviType.body)
                Text(busiestDay, style = OndaviType.row, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun ListeningStat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = OndaviType.section)
        Text(label, color = OndaviColor.muted, style = OndaviType.secondary)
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
    onOpenAudio: () -> Unit,
    canOpenAudio: Boolean,
    modifier: Modifier = Modifier
) {
    val side = Modifier.padding(horizontal = OndaviSpace.screen)
    LazyColumn(modifier, contentPadding = PaddingValues(vertical = OndaviSpace.medium),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.screen)
    ) {
        item("shortcuts") {
            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)) {
                Column(side.fillMaxWidth().clip(OndaviShape.card).background(OndaviColor.raised)) {
                    CollectionLink("Liked Songs", count(library.favorites.size, "song"), emptyHeart) {
                        onOpenCollection(LIKED_SONGS)
                    }
                    GlassDivider(Modifier.padding(horizontal = OndaviSpace.medium))
                    CollectionLink("Listening History", count(library.history.size, "play"), HistoryIcon) {
                        onOpenCollection(LISTENING_HISTORY)
                    }
                    if (showDownloads) {
                        GlassDivider(Modifier.padding(horizontal = OndaviSpace.medium))
                        CollectionLink("Downloads", "Listen offline", DownloadIcon) { onOpenCollection(DOWNLOADS) }
                    }
                    GlassDivider(Modifier.padding(horizontal = OndaviSpace.medium))
                    CollectionLink("Open audio", null, BrowseFileIcon, enabled = canOpenAudio, onClick = onOpenAudio)
                }
            }
        }
        if (onOpenAlbum != null && library.albums.isNotEmpty()) {
            item("albums") {
                Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                    BrowseSectionTitle("Saved albums", side)
                    LibraryArtworkRail {
                        items(library.albums, key = CatalogEntry::id) { album ->
                            LibraryArtworkCard(album.title, album.subtitle, album.artwork, loader, onOpen = { onOpenAlbum(album) })
                        }
                    }
                }
            }
        }
        item("playlists") {
            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                BrowseSectionTitle("Playlists", side)
                Row(side.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                    BrowseActionTile(
                        "New playlist", NewPlaylistIcon, OndaviColor.violet, onCreatePlaylist,
                        Modifier.weight(1f)
                    )
                    if (onImportPlaylist != null) BrowseActionTile(
                        "Import playlist", ImportPlaylistIcon, OndaviColor.marine, onImportPlaylist,
                        Modifier.weight(1f)
                    )
                }
                if (library.playlists.isEmpty()) {
                    Text("Create a playlist to collect songs.", side, color = OndaviColor.muted, style = OndaviType.body)
                }
            }
        }
        items(library.playlists.chunked(2), key = { "playlist-row:" + it.first().id }) { row ->
            Row(side.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                row.forEach { playlist ->
                    OndaviMediaCard(
                        playlist.name, count(playlist.songs.size, "song"),
                        { onOpenCollection(playlist.id) }, Modifier.weight(1f)
                    ) {
                        LibraryCover(playlist.songs.coverArt(), loader, Modifier.fillMaxSize(), PlaylistIcon)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (onOpenAlbum != null && library.albums.isEmpty()) item("albums-empty") {
            Column(side, verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                BrowseSectionTitle("Saved albums")
                Text("Save an album from Search to find it here.", color = OndaviColor.muted, style = OndaviType.body)
            }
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
    val coverArt = songs.coverArt()
    val placeholder = when (id) {
        LIKED_SONGS -> emptyHeart
        LISTENING_HISTORY -> HistoryIcon
        else -> PlaylistIcon
    }
    val side = Modifier.padding(horizontal = OndaviSpace.screen)
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.medium),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OndaviBackButton(onBack, Modifier.heightIn(min = OndaviSpace.touch))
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
        LazyColumn(contentPadding = PaddingValues(bottom = OndaviSpace.medium)) {
            item("collection-heading") {
                val cover by rememberArtwork(coverArt, loader)
                Box(Modifier.fillMaxWidth()) {
                    OndaviArtworkWash(cover, Modifier.matchParentSize())
                    Column(
                        Modifier.fillMaxWidth().padding(OndaviSpace.screen),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
                    ) {
                        LibraryCover(cover, Modifier.widthIn(max = OndaviSpace.libraryCover).fillMaxWidth().aspectRatio(1f), placeholder)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(title, Modifier.semantics { heading() }, style = OndaviType.trackTitle, textAlign = TextAlign.Center)
                            Text(count(songs.size, if (isHistory) "play" else "song"), color = OndaviColor.muted,
                                style = OndaviType.body, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            if (songs.isEmpty()) item("collection-empty") {
                val message = when (id) {
                    LIKED_SONGS -> "Like a song from Search or Now Playing to keep it here."
                    LISTENING_HISTORY -> "Your plays will appear here."
                    else -> "Use a song’s menu to add it to this playlist."
                }
                Text(message, side.padding(vertical = OndaviSpace.medium), color = OndaviColor.muted, style = OndaviType.body)
            }
            if (!isHistory && songs.isNotEmpty()) item("collection-actions") {
                FlowRow(
                    side.fillMaxWidth().padding(bottom = OndaviSpace.medium),
                    horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
                ) {
                    val playable = songs.any(actions.playable)
                    OndaviAction("Play all", { onPlay(songs, 0, false) }, enabled = playable)
                    OndaviAction("Shuffle", { onPlay(songs, 0, true) }, primary = false, enabled = playable)
                    if (playlist != null || id == LIKED_SONGS) {
                        val offline = actions.downloads
                        CollectionDownloadButton(
                            DownloadGroup(
                                DownloadKind.LocalPlaylist, id, title, "",
                                songs.firstOrNull()?.artwork, offline.quality, songs
                            ), offline, if (id == LIKED_SONGS) "Download Liked Songs" else "Download playlist"
                        )
                    }
                }
            }
            itemsIndexed(songs, key = { index, song -> "collection-track-${if (isHistory) library.history[index].id else song.id}" }) { index, song ->
                val playedAt = if (isHistory) DateUtils.getRelativeTimeSpanString(
                    library.history[index].playedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                ).toString() else null
                SongRow(
                    song, song.id in favorites, loader, actions,
                    onPlay = { if (isHistory) onPlay(listOf(song), 0, false) else onPlay(songs, index, false) },
                    onMoveUp = if (playlist != null && index > 0) ({ onMove(song.id, -1) }) else null,
                    onMoveDown = if (playlist != null && index < songs.lastIndex) ({ onMove(song.id, 1) }) else null,
                    onRemove = if (playlist == null) null else ({ onRemove(song.id) }),
                    secondaryDetail = playedAt
                )
            }
        }
    }
}

@Composable
internal fun BrowseSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier.semantics { heading() }, style = OndaviType.section)
}

@Composable
internal fun LibraryArtworkRail(content: LazyListScope.() -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = OndaviSpace.screen),
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
        content = content
    )
}

@Composable
@OptIn(UnstableApi::class)
internal fun LibraryArtworkCard(
    title: String,
    subtitle: String,
    artwork: Uri?,
    loader: BitmapLoader,
    onOpen: () -> Unit,
    placeholder: ImageVector = DiscIcon
) {
    OndaviMediaCard(title, subtitle, onOpen, Modifier.width(OndaviSpace.railCard + OndaviSpace.medium)) {
        LibraryCover(artwork, loader, Modifier.fillMaxSize(), placeholder)
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun SongArtworkShelf(
    title: String,
    songs: List<Song>,
    favorites: Set<String>,
    loader: BitmapLoader,
    actions: LibraryActions,
    onPlay: (Int) -> Unit,
    headingAction: (@Composable () -> Unit)? = null,
    coverWidth: Dp = OndaviSpace.railCard
) {
    Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.screen),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrowseSectionTitle(title, Modifier.weight(1f))
            headingAction?.invoke()
        }
        LibraryArtworkRail {
            itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                val playable = actions.playable(song)
                val play = { onPlay(index) }
                Column(Modifier.width(coverWidth)) {
                    LibraryCover(
                        song.artwork, loader,
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(OndaviShape.artwork)
                            .semantics { contentDescription = song.title }
                            .ondaviClickable(enabled = playable, role = Role.Button, onClickLabel = "Play ${song.title}", onClick = play)
                    )
                    Column(Modifier.padding(top = OndaviSpace.small), verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)) {
                        SongTitle(song, actions.openTrackTarget, style = OndaviType.row, maxLines = 1)
                        SongSubtitle(song, song.artist, actions)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        FavoriteButton(song.id in favorites) { actions.toggleFavorite(song) }
                        SongMenu(song, playable, actions, play)
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun LibraryCover(uri: Uri?, loader: BitmapLoader, modifier: Modifier, placeholder: ImageVector = DiscIcon) {
    val cover by rememberArtwork(uri, loader)
    LibraryCover(cover, modifier, placeholder)
}

@Composable
private fun LibraryCover(cover: Bitmap?, modifier: Modifier, placeholder: ImageVector) {
    if (cover == null && placeholder != DiscIcon) {
        Box(modifier.clip(OndaviShape.artwork).background(OndaviColor.elevated), contentAlignment = Alignment.Center) {
            Icon(placeholder, null, Modifier.size(OndaviSpace.large), tint = OndaviColor.muted)
        }
    } else OndaviCover(cover, modifier)
}

@Composable
private fun CollectionLink(title: String, subtitle: String?, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clip(OndaviShape.small).ondaviClickable(enabled = enabled, role = Role.Button, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(
                Modifier.size(OndaviSpace.touch).background(OndaviColor.elevated, OndaviShape.small),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, Modifier.size(OndaviSpace.icon), tint = OndaviColor.text)
            }
        },
        headlineContent = { Text(title, style = OndaviType.row) },
        supportingContent = subtitle?.let { detail -> { Text(detail, color = OndaviColor.muted, style = OndaviType.secondary) } },
        trailingContent = {
            Icon(
                CollectionChevron, null, Modifier.size(OndaviSpace.smallIcon), tint = OndaviColor.muted
            )
        }
    )
}

internal fun count(number: Int, singular: String): String = "$number $singular${if (number == 1) "" else "s"}"

private fun List<Song>.coverArt(): Uri? = firstNotNullOfOrNull(Song::artwork)

private val CollectionChevron = playerIcon("Open collection", "M9 5l7 7-7 7", filled = false)
private val HistoryIcon = playerIcon("Listening History", "M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z M12 7v5l3 2", filled = false)
private val DownloadIcon = playerIcon("Download", "M12 4v12m-5-5 5 5 5-5M5 17v3h14v-3", filled = false)
private val PlaylistIcon = playerIcon("Playlist", "M4 5h16M4 10h16M4 15h8m3 4 5-4-5-4z", filled = false)
private val NewPlaylistIcon = playerIcon("New playlist", "M4 6h13M4 11h10M4 16h7m7-4v8m-4-4h8", filled = false)
private val ImportPlaylistIcon = playerIcon("Import playlist", "M4 17v3h16v-3M12 3v12m-4-4 4 4 4-4", filled = false)
