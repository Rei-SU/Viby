package space.ondavi.android

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
    modifier: Modifier,
    moods: List<CatalogEntry>
) {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val selectedFilter = remember { BringIntoViewRequester() }
    LaunchedEffect(kind) {
        selectedFilter.bringIntoView()
    }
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
        TextField(
            value = query, onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth().padding(
                start = OndaviSpace.screen, top = OndaviSpace.medium, end = OndaviSpace.screen
            ).semantics { contentDescription = "Search music" },
            textStyle = OndaviType.row, shape = OndaviShape.card, singleLine = true,
            placeholder = { Text("Search music", style = OndaviType.row) },
            leadingIcon = { Icon(SearchIcon, null, tint = OndaviColor.muted) },
            trailingIcon = { OndaviIconButton(SearchSubmitIcon, "Search", submit, enabled = query.isNotBlank()) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = OndaviColor.elevated,
                unfocusedContainerColor = OndaviColor.raised,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedPlaceholderColor = OndaviColor.muted,
                unfocusedPlaceholderColor = OndaviColor.muted
            )
        )
        Row(
            Modifier.fillMaxWidth().padding(start = OndaviSpace.screen, end = OndaviSpace.medium, top = OndaviSpace.half),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
            ) {
                for (filter in listOf(null) + searchKinds) {
                    BrowseFilter(
                        filter?.label ?: "All", filter == kind, { onKind(filter) },
                        if (filter == kind) Modifier.bringIntoViewRequester(selectedFilter) else Modifier
                    )
                }
            }
            val qualityLabel = if (quality == AudioQuality.Best) "Best" else "Data Saver"
            Row(
                Modifier.heightIn(min = OndaviSpace.touch).clip(OndaviShape.control)
                    .background(OndaviColor.raised)
                    .semantics { contentDescription = "Quality · $qualityLabel" }
                    .ondaviClickable(role = Role.Button) {
                        onQuality(if (quality == AudioQuality.Best) AudioQuality.DataSaver else AudioQuality.Best)
                    }.padding(horizontal = OndaviSpace.small),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OndaviSpace.half)
            ) {
                Icon(BrowseQualityIcon, null, Modifier.size(OndaviSpace.smallIcon), tint = OndaviColor.muted)
                Text(qualityLabel, style = OndaviType.caption)
            }
        }
        GlassDivider(Modifier.padding(horizontal = OndaviSpace.screen))
        if (searching && results.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(state = scroll, contentPadding = PaddingValues(top = OndaviSpace.small, bottom = OndaviSpace.medium)) {
            if (query.isBlank() && moods.isNotEmpty()) {
                item("browse-moods") {
                    MoodRail(moods, stacked = true) {
                        focus.clearFocus()
                        onOpen(it)
                    }
                }
            }
            if (query.isBlank() && recents.isNotEmpty()) {
                item("recents") {
                    CatalogSectionHeading("Recent searches", "Clear", onClearRecents)
                }
                items(recents, key = { "recent:$it" }) { term ->
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = {
                            Icon(RecentSearchIcon, null, Modifier.size(OndaviSpace.icon), tint = OndaviColor.muted)
                        },
                        headlineContent = { Text(term, style = OndaviType.row) },
                        modifier = Modifier.ondaviClickable {
                            focus.clearFocus()
                            onSearch(term)
                        }
                    )
                }
                return@LazyColumn
            }
            if (searching && results.isEmpty()) item("loading-search") {
                OndaviSkeleton("Searching music", Modifier.padding(OndaviSpace.screen))
            }
            if (!searching && status != null) item("search-status") {
                OndaviMessage(
                    status, "", SearchIcon,
                    error = !status.startsWith("No ")
                )
            }
            if (results.isNotEmpty() && quick) item("quick") {
                Text(
                    "Quick results", Modifier.padding(horizontal = OndaviSpace.screen, vertical = OndaviSpace.small),
                    style = OndaviType.secondary, color = OndaviColor.muted
                )
            }
            if (kind == null) {
                val top = results.firstOrNull()
                if (!quick && top != null) item("top") {
                    CatalogSectionHeading("Top result")
                    resultRow(top, true)
                }
                for (category in searchKinds) {
                    val entries = groups[category].orEmpty().filterNot { !quick && it == top }
                    if (entries.isEmpty()) continue
                    val count = if (quick) 3 else 6
                    item(category.name) {
                        CatalogSectionHeading(
                            category.label,
                            "Show all",
                            if (entries.size > count) ({
                                focus.clearFocus()
                                onKind(category)
                                onSearch(query)
                            }) else null
                        )
                    }
                    items(entries.take(count), key = { "${category.name}:${it.id}" }) { resultRow(it, false) }
                }
            } else {
                items(if (quick) results.take(8) else results, key = CatalogEntry::id) { resultRow(it, false) }
            }
        }
    }
}

private val RecentSearchIcon =
    playerIcon("Recent search", "M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z M12 7v5l3 2", filled = false)
private val SearchSubmitIcon = playerIcon("Search", "M4 12h15m-6-6 6 6-6 6", filled = false)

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
    val artwork by rememberArtwork(entry.artwork, loader)
    val shape = if (entry.kind == CatalogKind.Artist) OndaviShape.control else OndaviShape.artwork
    ListItem(
        headlineContent = {
            Text(entry.title, style = OndaviType.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        modifier = Modifier.ondaviClickable(onClickLabel = "Open ${entry.title}", onClick = onOpen),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            OndaviCover(artwork, Modifier.size(OndaviSpace.artwork).clip(shape))
        },
        trailingContent = trailing,
        supportingContent = entry.subtitle.takeIf(String::isNotBlank)?.let { subtitle ->
            { Text(subtitle, style = OndaviType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
    val artwork by rememberArtwork(entry.artwork, loader)
    val artist = entry.kind == CatalogKind.Artist
    CatalogDetailLayout(entry.title, artwork, onBack, modifier) {
        item("header") {
            CatalogHero(entry.title, artwork, artworkSize = if (artist || entry.artwork != null) OndaviSpace.catalogLookupCover else null, portrait = artist) {
                CatalogSubtitle(entry.subtitle)
            }
        }
        val found = matches
        when {
            failed -> item("error") {
                CatalogStatus("Couldn’t load catalog results.", "Retry", { attempt++ })
                if (entry.kind == CatalogKind.TrackRelease) TextButton(
                    onClick = { onResolve(entry.copy(kind = CatalogKind.Song), null) },
                    modifier = Modifier.padding(horizontal = OndaviSpace.medium)
                ) { Text("Open song details") }
            }
            found == null -> item("loading") {
                OndaviSkeleton("Looking up ${entry.title}", Modifier.padding(OndaviSpace.screen))
            }
            found.isEmpty() -> item("empty") {
                CatalogStatus("No matching artists found.")
            }
            else -> {
                items(found, key = CatalogEntry::id) { artist -> CatalogRow(artist, loader) { onResolve(artist, null) } }
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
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
    val isArtist = entry.kind == CatalogKind.Artist
    val artwork by rememberArtwork(header.artwork ?: entry.artwork, loader)
    var releaseFilter by rememberSaveable(entry.id, entry.params) { mutableStateOf("All releases") }
    var grid by rememberSaveable(entry.id, entry.params) { mutableStateOf(false) }
    val scroll = key(entry.id, entry.params) { rememberLazyListState() }
    LaunchedEffect(entry.focusedTrackId, page) {
        val id = entry.focusedTrackId ?: return@LaunchedEffect
        val index = songs.indexOfFirst { it.id == id }
        // The hero and track heading occupy the first two items.
        if (isCollection && index >= 0) scroll.scrollToItem(index + 2)
    }
    CatalogDetailLayout(header.title, artwork, onBack, modifier, scroll) {
        item("header") {
            CatalogHero(
                header.title, artwork,
                artworkSize = when {
                    isCollection -> OndaviSpace.releaseCover
                    isArtist -> OndaviSpace.artistCover
                    else -> null
                },
                portrait = isArtist
            ) {
                if (artists.isNotEmpty()) {
                    val credit = artists.joinToString(", ", transform = CatalogLink::title)
                    val rest = header.subtitle.removePrefix(credit).removePrefix(" · ").trim()
                    ArtistCredits(credit, artists, actions.openCatalog, maxLines = 3, suffix = rest,
                        style = OndaviType.trackArtist)
                } else {
                    CatalogSubtitle(header.subtitle)
                }
                if (isCollection) {
                    CatalogCollectionActions(
                        header, songs, actions, saved, canSave, onSave, onPlay, onEnqueue
                    )
                }
                if (isArtist) {
                    CatalogArtistActions(header, songs, shelves, actions, onPlay, onPlayArtist, onOpen)
                }
            }
        }
        val failure = error
        if (failure != null) item("error") {
            CatalogStatus(failure, actionLabel = "Retry", onAction = { attempt++ })
        }
        if (page == null && failure == null) item("loading") {
            OndaviSkeleton("Loading ${header.title}", Modifier.padding(OndaviSpace.screen))
        }
        if (songs.isNotEmpty() && (isCollection || isArtist)) item("tracks") {
            CatalogSectionHeading(if (isArtist) "Top songs" else count(songs.size, "track"))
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
            if (shelves.size > 1) {
                item("discography-filters") {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = OndaviSpace.screen),
                        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
                    ) {
                        for (label in (listOf("All releases") + shelves.map(ReleaseShelf::title)).distinct()) {
                            OndaviChip(label, releaseFilter == label, { releaseFilter = label })
                        }
                    }
                }
            }
            item("discography-presentation") {
                CatalogSectionHeading(count(releases.size, "release"), if (grid) "List view" else "Grid view", { grid = !grid })
            }
            if (grid) {
                items(releases.chunked(2), key = { "grid-${it.first().id}" }) { pair ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.screen, vertical = OndaviSpace.small),
                        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
                    ) {
                        pair.forEach { release -> CatalogCard(release, loader, Modifier.weight(1f)) { onOpen(release) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else items(releases, key = { "release-${it.id}" }) { CatalogRow(it, loader) { onOpen(it) } }
        } else {
            shelves.forEachIndexed { index, shelf ->
                item("shelf-$index") {
                    CatalogSectionHeading(shelf.title, "View all", shelf.more?.let { more -> { onOpen(more) } })
                    LazyRow(
                        contentPadding = PaddingValues(
                            start = OndaviSpace.screen, end = OndaviSpace.screen, bottom = OndaviSpace.medium
                        ),
                        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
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
                    onPlay = { items, position -> onPlay(items, position, false) }, horizontalPadding = OndaviSpace.screen
                )
            }
        }
        if (page != null && songs.isEmpty() && shelves.all { it.releases.isEmpty() } &&
            page?.discoveryShelves.orEmpty().isEmpty()
        ) item("empty") {
            CatalogStatus("Nothing available here yet.")
        }
    }
}

@Composable
@kotlin.OptIn(ExperimentalLayoutApi::class)
private fun CatalogCollectionActions(
    entry: CatalogEntry,
    songs: List<Song>,
    actions: LibraryActions,
    saved: Boolean,
    canSave: Boolean,
    onSave: (CatalogEntry, Boolean) -> Unit,
    onPlay: (List<Song>, Int, Boolean) -> Unit,
    onEnqueue: (List<Song>) -> Unit
) {
    val playable = songs.any(actions.playable)
    val album = entry.kind == CatalogKind.Album
    if (songs.isNotEmpty()) {
        Row(
            Modifier.fillMaxWidth().padding(top = OndaviSpace.small),
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OndaviAction("Play all", { onPlay(songs, 0, false) }, Modifier.weight(1f), enabled = playable)
            OndaviAction("Shuffle", { onPlay(songs, 0, true) }, Modifier.weight(1f), primary = false, enabled = playable)
            TrackMenu { close -> CollectionQueueActions(songs, actions, close) }
        }
    }
    if ((album && canSave) || songs.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            if (songs.isNotEmpty()) {
                OndaviAction("Add to queue", { onEnqueue(songs) }, primary = false, enabled = playable)
            }
            if (album && canSave) {
                OndaviAction(if (saved) "Remove saved album" else "Save album", { onSave(entry, !saved) }, primary = false)
            }
            val downloads = actions.downloads
            CollectionDownloadButton(
                DownloadGroup(
                    if (album) DownloadKind.Album else DownloadKind.Playlist,
                    entry.id, entry.title, entry.subtitle, entry.artwork, downloads.quality, songs
                ),
                downloads, if (album) "Download album" else "Download playlist"
            )
        }
    }
}

@Composable
@kotlin.OptIn(ExperimentalLayoutApi::class)
private fun CatalogArtistActions(
    entry: CatalogEntry,
    songs: List<Song>,
    shelves: List<ReleaseShelf>,
    actions: LibraryActions,
    onPlay: (List<Song>, Int, Boolean) -> Unit,
    onPlayArtist: ((CatalogEntry, List<Song>) -> Unit)?,
    onOpen: (CatalogEntry) -> Unit
) {
    if (songs.isEmpty() && shelves.isEmpty()) return
    val playAll = onPlayArtist.takeIf { shelves.isNotEmpty() }
    FlowRow(
        Modifier.padding(top = OndaviSpace.small),
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)
    ) {
        if (playAll != null) {
            OndaviAction("Play all", { playAll(entry, songs) })
        }
        if (songs.isNotEmpty()) {
            OndaviAction(
                "Play top songs", { onPlay(songs, 0, false) },
                primary = playAll == null, enabled = songs.any(actions.playable)
            )
            actions.startRadio?.let { start ->
                OndaviAction("Start radio", { start(songs.first()) }, primary = false)
            }
        }
        if (shelves.isNotEmpty()) {
            OndaviAction("View discography", {
                onOpen(CatalogEntry(entry.id, CatalogKind.Discography, "Discography", entry.title))
            }, primary = false)
        }
    }
}

@Composable
internal fun CatalogDetailLayout(
    title: String,
    artwork: Bitmap?,
    onBack: () -> Unit,
    modifier: Modifier,
    scroll: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit
) {
    val showCompactTitle by remember(scroll) { derivedStateOf { scroll.firstVisibleItemIndex > 0 } }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.half)) {
            if (showCompactTitle) OndaviGlass(Modifier.matchParentSize(), artwork) {}
            Row(
                Modifier.fillMaxWidth().heightIn(min = OndaviSpace.touch).padding(end = OndaviSpace.medium),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
            ) {
                OndaviBackButton(onBack)
                if (showCompactTitle) {
                    Text(title, style = OndaviType.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        LazyColumn(state = scroll, contentPadding = PaddingValues(bottom = OndaviSpace.medium), content = content)
    }
}

@Composable
internal fun CatalogHero(
    title: String,
    artwork: Bitmap?,
    artworkSize: Dp?,
    portrait: Boolean = false,
    content: @Composable () -> Unit
) {
    Box(Modifier.fillMaxWidth()) {
        OndaviArtworkWash(artwork, Modifier.matchParentSize())
        Column(
            Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.screen, vertical = OndaviSpace.medium),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
        ) {
            if (artworkSize != null) {
                val shape = if (portrait) OndaviShape.control else OndaviShape.artwork
                OndaviCover(
                    artwork,
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = artworkSize)
                        .fillMaxWidth().aspectRatio(1f).clip(shape)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                Text(title, Modifier.semantics { heading() }, style = OndaviType.screen)
                content()
            }
        }
    }
}

@Composable
private fun CatalogSubtitle(text: String) {
    if (text.isNotBlank()) {
        Text(text, style = OndaviType.trackArtist, color = OndaviColor.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun CatalogSectionHeading(title: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = OndaviSpace.touch).padding(start = OndaviSpace.screen, end = OndaviSpace.medium),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = OndaviType.section)
        if (actionLabel != null && onAction != null) {
            TextButton(onAction) { Text(actionLabel, style = OndaviType.action) }
        }
    }
}

@Composable
internal fun CatalogStatus(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    OndaviMessage(message, "", DiscIcon, actionLabel = actionLabel, onAction = onAction, error = onAction != null)
}

@Composable
@OptIn(UnstableApi::class)
internal fun CatalogCard(
    entry: CatalogEntry, loader: BitmapLoader, modifier: Modifier = Modifier.width(OndaviSpace.railCard), onOpen: () -> Unit
) {
    val artwork by rememberArtwork(entry.artwork, loader)
    val shape = if (entry.kind == CatalogKind.Artist) OndaviShape.control else OndaviShape.artwork
    Column(
        modifier.clip(OndaviShape.artwork)
            .ondaviClickable(onClickLabel = "Open ${entry.title}", onClick = onOpen),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)
    ) {
        OndaviCover(artwork, Modifier.fillMaxWidth().aspectRatio(1f).clip(shape))
        Text(entry.title, style = OndaviType.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (entry.subtitle.isNotBlank()) Text(
            entry.subtitle, style = OndaviType.secondary, maxLines = 1, color = OndaviColor.muted, overflow = TextOverflow.Ellipsis
        )
    }
}
