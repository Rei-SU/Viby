package space.ondavi.android

import android.os.Bundle
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

internal val catalogPathSaver = listSaver<List<CatalogEntry>, Bundle>(
    save = { path -> path.map { entry ->
        Bundle().apply {
            putString("id", entry.id)
            putString("kind", entry.kind.name)
            putString("title", entry.title)
            putString("subtitle", entry.subtitle)
            putString("artwork", entry.artwork?.toString())
            putString("params", entry.params)
            putString("focusedTrack", entry.focusedTrackId)
            entry.trackMetadata.json()?.let { putString("trackMetadata", it.toString()) }
        }
    } },
    restore = { path -> path.map { entry ->
        CatalogEntry(
            entry.getString("id").orEmpty(), CatalogKind.valueOf(entry.getString("kind").orEmpty()),
            entry.getString("title").orEmpty(), entry.getString("subtitle").orEmpty(),
            entry.getString("artwork")?.toUri(), entry.getString("params"),
            entry.getString("trackMetadata")?.let { JSONObject(it).trackMetadata() } ?: TrackMetadata(),
            entry.getString("focusedTrack")
        )
    } }
)

@Composable
@OptIn(UnstableApi::class)
internal fun CatalogSearch(
    query: String,
    onQuery: (String) -> Unit,
    kind: CatalogKind?,
    onKind: (CatalogKind?) -> Unit,
    quality: AudioQuality,
    onQuality: (AudioQuality) -> Unit,
    results: List<CatalogEntry>,
    searching: Boolean,
    status: String?,
    scroll: LazyListState,
    liked: Set<String>,
    loader: BitmapLoader,
    actions: LibraryActions,
    quick: Boolean,
    recents: List<String>,
    onClearRecents: () -> Unit,
    onSearch: (String) -> Unit,
    onUseResult: () -> Unit,
    onPlay: (Song) -> Unit,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpen: (CatalogEntry) -> Unit,
    loadCollection: suspend (CatalogEntry) -> CatalogPage,
    savedAlbums: Set<String>,
    onSaveAlbum: ((CatalogEntry, Boolean) -> Unit)?,
    modifier: Modifier
) {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val groups = remember(results) { results.groupBy(CatalogEntry::kind) }
    val songs = remember(groups) { groups[CatalogKind.Song].orEmpty().map(CatalogEntry::song) }
    val openResult = { entry: CatalogEntry ->
        focus.clearFocus()
        onUseResult()
        onOpen(entry)
    }
    val loadRelease = { entry: CatalogEntry, action: (CatalogPage) -> Unit ->
        focus.clearFocus()
        onUseResult()
        scope.launch {
            try {
                val page = loadCollection(entry)
                if (page.songs.isEmpty()) throw IOException("No tracks in release")
                action(page)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                Toast.makeText(context, "Couldn’t load this collection.", Toast.LENGTH_SHORT).show()
            }
        }
        Unit
    }
    val submit = {
        if (query.isNotBlank()) {
            focus.clearFocus()
            onSearch(query)
        }
    }
    val resultRow: @Composable (CatalogEntry, Boolean) -> Unit = { entry, top ->
        if (entry.kind == CatalogKind.Song) {
            val song = entry.song()
            SongRow(song, song.id in liked, loader, actions, {
                focus.clearFocus()
                onUseResult()
                if (top || quick) onPlay(song)
                else onPlaySongs(songs, songs.indexOfFirst { it.id == song.id }.coerceAtLeast(0))
            })
        } else {
            CatalogRow(entry, loader, trailing = if (entry.kind == CatalogKind.Album || entry.kind == CatalogKind.Playlist) {
                {
                    SearchReleaseMenu(
                        entry, actions, entry.id in savedAlbums, onSaveAlbum,
                        play = { onPlaySongs(it, 0) },
                        load = { loadRelease(entry, it) }
                    )
                }
            } else null) { openResult(entry) }
        }
    }
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = query, onValueChange = onQuery,
                label = { Text("Search music") },
                leadingIcon = { Icon(SearchIcon, null, Modifier.size(20.dp)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedBorderColor = MaterialTheme.colorScheme.outline,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier.weight(1f)
            )
            Button(onClick = submit, enabled = query.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Search")
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            (listOf(null) + searchKinds).forEach { filter ->
                FilterChip(
                    selected = filter == kind,
                    onClick = { onKind(filter) },
                    label = { Text(filter?.label ?: "All") },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onSurface
                    )
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = { onQuality(if (quality == AudioQuality.Best) AudioQuality.DataSaver else AudioQuality.Best) }
            ) {
                Text(
                    if (quality == AudioQuality.Best) "Quality · Best" else "Quality · Data Saver",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        GlassDivider(Modifier.padding(horizontal = 20.dp))
        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(state = scroll, contentPadding = PaddingValues(bottom = 10.dp)) {
            if (query.isBlank() && recents.isNotEmpty()) {
                item("recents") {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent searches", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = onClearRecents) { Text("Clear") }
                    }
                }
                items(recents, key = { "recent:$it" }) { term ->
                    ListItem(
                        headlineContent = { Text(term) },
                        modifier = Modifier.clickable {
                            focus.clearFocus()
                            onSearch(term)
                        }
                    )
                }
                return@LazyColumn
            }
            if (status != null) item {
                Text(status, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            }
            if (results.isNotEmpty() && quick) item("quick") {
                Text("Quick results", Modifier.padding(20.dp, 10.dp), style = MaterialTheme.typography.titleMedium)
            }
            if (kind == null) {
                val top = results.firstOrNull()
                if (!quick && top != null) item("top") {
                    Text("Top result", Modifier.padding(20.dp, 10.dp), style = MaterialTheme.typography.titleMedium)
                    resultRow(top, true)
                }
                for (category in searchKinds) {
                    val entries = groups[category].orEmpty().filterNot { !quick && it == top }
                    if (entries.isEmpty()) continue
                    val count = if (quick) 3 else 6
                    item(category.name) {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(category.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (entries.size > count) TextButton(onClick = {
                                focus.clearFocus()
                                onKind(category)
                                onSearch(query)
                            }) { Text("Show all") }
                        }
                    }
                    items(entries.take(count), key = { "${category.name}:${it.id}" }) { resultRow(it, false) }
                }
            } else {
                items(if (quick) results.take(8) else results, key = CatalogEntry::id) { resultRow(it, false) }
            }
        }
    }
}

@Composable
private fun SearchReleaseMenu(
    entry: CatalogEntry,
    actions: LibraryActions,
    saved: Boolean,
    onSave: ((CatalogEntry, Boolean) -> Unit)?,
    play: (List<Song>) -> Unit,
    load: ((CatalogPage) -> Unit) -> Unit
) {
    val album = entry.kind == CatalogKind.Album
    val downloads = actions.downloads
    val group = DownloadGroup(
        if (album) DownloadKind.Album else DownloadKind.Playlist,
        entry.id, entry.title, entry.subtitle, entry.artwork, downloads.quality, emptyList()
    )
    val existing = downloads.existing(group)
    TrackMenu { close ->
        DropdownMenuItem(text = { Text("Play") }, onClick = { close(); load { play(it.songs) } })
        DropdownMenuItem(text = { Text("Play next") }, onClick = { close(); load { actions.enqueueSongs(it.songs, true) } })
        DropdownMenuItem(text = { Text("Add to queue") }, onClick = { close(); load { actions.enqueueSongs(it.songs, false) } })
        DropdownMenuItem(text = { Text("Add all to playlist") }, onClick = { close(); load { actions.addSongsToPlaylist(it.songs) } })
        if (album && onSave != null) DropdownMenuItem(
            text = { Text(if (saved) "Remove saved album" else "Save album") },
            onClick = { close(); onSave(entry, !saved) }
        )
        if (downloads.supported) DropdownMenuItem(
            text = { Text(if (existing == null) "Download" else "View download") },
            enabled = downloads.enabled(group),
            onClick = {
                close()
                if (existing != null) downloads.open(existing.id)
                else load { page ->
                    downloads.request(group.copy(
                        title = page.entry.title, subtitle = page.entry.subtitle,
                        artwork = page.entry.artwork ?: entry.artwork, songs = page.songs
                    ))
                }
            }
        )
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun CatalogRow(
    entry: CatalogEntry, loader: BitmapLoader, trailing: (@Composable () -> Unit)? = null, onOpen: () -> Unit
) {
    ListItem(
        modifier = Modifier.clickable(onClickLabel = "Open ${entry.title}", onClick = onOpen),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Artwork(
                entry.artwork, loader, Modifier.size(48.dp),
                if (entry.kind == CatalogKind.Artist) CircleShape else RoundedCornerShape(9.dp)
            )
        },
        headlineContent = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingContent = trailing,
        supportingContent = entry.subtitle.takeIf(String::isNotBlank)?.let { subtitle ->
            { Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    )
}

@Composable
@OptIn(UnstableApi::class)
internal fun CatalogLinkLookup(
    entry: CatalogEntry,
    music: MusicSource,
    loader: BitmapLoader,
    onBack: () -> Unit,
    onResolve: (CatalogEntry, CatalogPage?) -> Unit,
    modifier: Modifier
) {
    var matches by remember(entry) { mutableStateOf<List<CatalogEntry>?>(null) }
    var failed by remember(entry) { mutableStateOf(false) }
    var attempt by remember(entry) { mutableIntStateOf(0) }
    LaunchedEffect(entry, music, attempt) {
        failed = false
        try {
            if (entry.kind == CatalogKind.TrackRelease) {
                val focus = music.findTrackRelease(entry.song())
                if (focus == null) onResolve(entry.copy(kind = CatalogKind.Song), null)
                else onResolve(focus.page.entry.copy(focusedTrackId = focus.songId), focus.page)
            } else {
                val artists = music.search(entry.title, CatalogKind.Artist)
                val exact = artists.filter { artistIdentity(it.title) == artistIdentity(entry.title) }
                if (exact.size == 1) onResolve(exact.single(), null)
                else matches = exact.ifEmpty { artists }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        }
    }
    Column(modifier) {
        OndaviBackButton(onBack, Modifier.padding(horizontal = 10.dp))
        Text(entry.title, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
        val found = matches
        when {
            failed -> {
                Text("Couldn’t load catalog results.", Modifier.padding(horizontal = 20.dp))
                TextButton(onClick = { attempt++ }, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Retry") }
                if (entry.kind == CatalogKind.TrackRelease) TextButton(
                    onClick = { onResolve(entry.copy(kind = CatalogKind.Song), null) },
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text("Open song details") }
            }
            found == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            found.isEmpty() -> Text("No matching artists found.", Modifier.padding(horizontal = 20.dp))
            else -> LazyColumn {
                items(found, key = CatalogEntry::id) { artist -> CatalogRow(artist, loader) { onResolve(artist, null) } }
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
internal fun CatalogDetails(
    entry: CatalogEntry,
    load: suspend (CatalogEntry) -> CatalogPage,
    saved: Boolean,
    canSave: Boolean,
    liked: Set<String>,
    loader: BitmapLoader,
    actions: LibraryActions,
    onBack: () -> Unit,
    onOpen: (CatalogEntry) -> Unit,
    onSave: (CatalogEntry, Boolean) -> Unit,
    onPlay: (List<Song>, Int, Boolean) -> Unit,
    onPlayArtist: ((CatalogEntry, List<Song>) -> Unit)?,
    onEnqueue: (List<Song>) -> Unit,
    modifier: Modifier
) {
    var page by remember(entry) { mutableStateOf<CatalogPage?>(null) }
    var error by remember(entry) { mutableStateOf<String?>(null) }
    var attempt by remember(entry) { mutableIntStateOf(0) }
    LaunchedEffect(entry, attempt) {
        error = null
        try {
            page = load(entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = when (failure) {
                is MusicSourceException -> failure.message
                is IOException -> "Check your connection and try again."
                else -> null
            } ?: "Couldn’t open this page."
        }
    }
    val header = page?.entry ?: entry
    val songs = page?.songs.orEmpty()
    val shelves = page?.shelves.orEmpty()
    val artists = page?.artists.orEmpty()
    val isCollection = entry.kind == CatalogKind.Album || entry.kind == CatalogKind.Playlist
    val isDiscography = entry.kind == CatalogKind.Discography
    var releaseFilter by rememberSaveable(entry.id, entry.params) { mutableStateOf("All releases") }
    var grid by rememberSaveable(entry.id, entry.params) { mutableStateOf(false) }
    val scroll = key(entry.id, entry.params) { rememberLazyListState() }
    LaunchedEffect(entry.focusedTrackId, page) {
        val id = entry.focusedTrackId ?: return@LaunchedEffect
        val index = songs.indexOfFirst { it.id == id }
        // The album header and collection actions occupy the first two items.
        if (isCollection && index >= 0) scroll.scrollToItem(index + 2)
    }
    Column(modifier) {
        OndaviBackButton(onBack, Modifier.padding(horizontal = 10.dp))
        if (page == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(state = scroll, contentPadding = PaddingValues(bottom = 10.dp)) {
            item("header") {
                GlassPanel(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)) {
                    ArtworkAtmosphere(header.artwork, loader, Modifier.matchParentSize())
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            if (!isDiscography && entry.kind != CatalogKind.Mood) {
                                Artwork(
                                    header.artwork, loader, Modifier.size(94.dp),
                                    if (entry.kind == CatalogKind.Artist) CircleShape else RoundedCornerShape(12.dp)
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    header.title, style = MaterialTheme.typography.headlineSmall,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis
                                )
                                if (artists.isNotEmpty()) {
                                    val credit = artists.joinToString(", ", transform = CatalogLink::title)
                                    val rest = header.subtitle.removePrefix(credit).removePrefix(" · ").trim()
                                    ArtistCredits(credit, artists, actions.openCatalog, maxLines = 3, suffix = rest)
                                } else if (header.subtitle.isNotBlank()) {
                                    Text(
                                        header.subtitle, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                                if (isCollection && songs.isNotEmpty()) {
                                    Text(
                                        count(songs.size, "track"), style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        if (isCollection) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (entry.kind == CatalogKind.Album && canSave) {
                                    OutlinedButton(
                                        onClick = { onSave(header, !saved) },
                                        border = BorderStroke(1.dp, GlassEdge)
                                    ) {
                                        Text(if (saved) "Remove saved album" else "Save album")
                                    }
                                }
                                val album = entry.kind == CatalogKind.Album
                                val offline = actions.downloads
                                CollectionDownloadButton(
                                    DownloadGroup(
                                        if (album) DownloadKind.Album else DownloadKind.Playlist,
                                        header.id, header.title, header.subtitle, header.artwork, offline.quality, songs
                                    ),
                                    offline, if (album) "Download album" else "Download playlist"
                                )
                                if (songs.isNotEmpty()) TrackMenu { close -> CollectionQueueActions(songs, actions, close) }
                            }
                        }
                        if (entry.kind == CatalogKind.Artist) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (shelves.isNotEmpty() && onPlayArtist != null) {
                                    Button(onClick = { onPlayArtist(header, songs) }) { Text("Play all") }
                                }
                                if (songs.isNotEmpty()) {
                                    OutlinedButton(enabled = songs.any(actions.playable), onClick = { onPlay(songs, 0, false) }) {
                                        Text("Play top songs")
                                    }
                                    actions.startRadio?.let { start ->
                                        OutlinedButton(onClick = { start(songs.first()) }) { Text("Start radio") }
                                    }
                                }
                                if (shelves.isNotEmpty()) OutlinedButton(onClick = {
                                    onOpen(CatalogEntry(header.id, CatalogKind.Discography, "Discography", header.title))
                                }) { Text("View discography") }
                            }
                        }
                    }
                }
            }
            error?.let { message ->
                item("error") {
                    Text(message, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                    TextButton(onClick = { attempt++ }, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Retry") }
                }
            }
            if (isCollection && songs.isNotEmpty()) item("collection-actions") {
                val playable = songs.any(actions.playable)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(enabled = playable, onClick = { onPlay(songs, 0, false) }) { Text("Play all") }
                    OutlinedButton(
                        enabled = playable, onClick = { onPlay(songs, 0, true) },
                        border = BorderStroke(1.dp, GlassEdge)
                    ) { Text("Shuffle") }
                    OutlinedButton(
                        enabled = playable, onClick = { onEnqueue(songs) },
                        border = BorderStroke(1.dp, GlassEdge)
                    ) { Text("Add to queue") }
                }
            }
            if (entry.kind == CatalogKind.Artist && songs.isNotEmpty()) item("top-songs") {
                Text("Top songs", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
            }
            items(songs.size, key = { "song-$it" }) { index ->
                val song = songs[index]
                SongRow(
                    song, song.id in liked, loader, actions, { onPlay(songs, index, false) },
                    trackNumber = if (entry.kind == CatalogKind.Album) index + 1 else null,
                    linkTitle = entry.kind != CatalogKind.Album,
                    highlighted = song.id == entry.focusedTrackId
                )
            }
            if (isDiscography && shelves.isNotEmpty()) {
                val releases = (if (releaseFilter == "All releases") shelves else shelves.filter { it.title == releaseFilter })
                    .discographyReleases()
                item("discography-filters") {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (shelves.size > 1) (listOf("All releases") + shelves.map(ReleaseShelf::title)).distinct().forEach { label ->
                            FilterChip(selected = releaseFilter == label, onClick = { releaseFilter = label }, label = { Text(label) })
                        }
                        OutlinedButton(onClick = { grid = !grid }) { Text(if (grid) "List view" else "Grid view") }
                    }
                }
                if (grid) {
                    items(releases.chunked(2), key = { "grid-${it.first().id}" }) { pair ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            pair.forEach { release -> CatalogCard(release, loader, Modifier.weight(1f)) { onOpen(release) } }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else items(releases, key = { "release-${it.id}" }) { CatalogRow(it, loader) { onOpen(it) } }
            } else {
                shelves.forEachIndexed { index, shelf ->
                    item("shelf-$index") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                shelf.title, Modifier.weight(1f).padding(vertical = 10.dp),
                                style = MaterialTheme.typography.titleLarge
                            )
                            shelf.more?.let { more -> TextButton(onClick = { onOpen(more) }) { Text("View all") } }
                        }
                        LazyRow(
                            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(shelf.releases, key = CatalogEntry::id) { release ->
                                CatalogCard(release, loader) { onOpen(release) }
                            }
                        }
                    }
                }
            }
            page?.discoveryShelves?.forEachIndexed { index, shelf ->
                item("discovery-$index") {
                    DiscoveryRail(
                        shelf, loader, onOpen = onOpen,
                        onPlay = { items, position -> onPlay(items, position, false) }, horizontalPadding = 20
                    )
                }
            }
            if (page != null && songs.isEmpty() && shelves.all { it.releases.isEmpty() } &&
                page?.discoveryShelves.orEmpty().isEmpty()
            ) item("empty") {
                Text("Nothing available here yet.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun CatalogCard(
    entry: CatalogEntry, loader: BitmapLoader, modifier: Modifier = Modifier.width(130.dp), onOpen: () -> Unit
) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Open ${entry.title}", onClick = onOpen),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Artwork(entry.artwork, loader, Modifier.fillMaxWidth().aspectRatio(1f), RoundedCornerShape(12.dp))
        Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (entry.subtitle.isNotBlank()) Text(
            entry.subtitle, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis
        )
    }
}
