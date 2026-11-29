package space.ondavi.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PlaylistImportScreen(
    initialLink: String,
    online: Boolean,
    sources: PlaylistSources,
    search: suspend (String) -> List<CatalogEntry>,
    createPlaylist: suspend (String, List<Song>) -> String,
    onImported: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    var link by rememberSaveable { mutableStateOf(initialLink) }
    var name by rememberSaveable { mutableStateOf("") }
    var source by remember { mutableStateOf<ImportedPlaylist?>(null) }
    var matches by remember { mutableStateOf<List<PlaylistMatch>?>(null) }
    var selected by remember { mutableStateOf(emptyMap<Int, Song>()) }
    var reviewOnly by rememberSaveable { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf<Int?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var completed by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val playlist = source
    val rows = matches
    val reviewReady = !busy && playlist != null && rows != null
    val chosen = remember(selected) { selected.toSortedMap().values.distinctBy(Song::id) }
    LaunchedEffect(reviewReady) {
        if (reviewReady) scroll.requestScrollToItem(0)
    }

    fun resetReview() {
        source = null
        matches = null
        selected = emptyMap()
        reviewOnly = false
        showLink = false
        completed = 0
    }

    fun loadPlaylist() {
        val input = link
        resetReview()
        error = null
        busy = true
        work = scope.launch {
            try {
                val result = sources.resolve(input)
                source = result
                name = result.title.take(80)
                val resultRows = withContext(Dispatchers.Default) {
                    matchPlaylist(result, search) { completed = it }
                }
                matches = resultRows
                selected = resultRows.mapIndexedNotNull { index, row ->
                    row.candidates.firstOrNull()?.takeIf { row.status == MatchStatus.Matched }
                        ?.let { index to it }
                }.toMap()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                resetReview()
                error = when (failure) {
                    is PlaylistImportException, is MusicSourceException -> failure.message
                    else -> "Couldn’t load that playlist. Check the link and your connection."
                }
            } finally {
                if (kotlin.coroutines.coroutineContext[Job]?.isCancelled != true) busy = false
            }
        }
    }

    LaunchedEffect(online) {
        if (!online && busy) {
            work?.cancel()
            busy = false
            resetReview()
            error = "Go online to load and match a playlist."
        }
    }
    BackHandler(enabled = saving) {}

    LazyColumn(
        modifier.fillMaxWidth(),
        state = scroll,
        contentPadding = PaddingValues(start = OndaviSpace.screen, end = OndaviSpace.screen, bottom = OndaviSpace.screen),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
    ) {
        item("heading") {
            UtilityHeader("Import playlist", { if (!saving) onBack() })
        }
        error?.let { item("error") { UtilityNotice(it, error = true) } }
        if (busy) {
            item("matching") {
                UtilityPanel {
                    val total = playlist?.tracks?.size
                    val status = if (total == null) "Loading playlist…" else "Matching $completed of $total songs"
                    BrowseSectionTitle(status)
                    if (total == null || total == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else OndaviProgress(completed.toFloat() / total, status)
                    OndaviAction("Cancel import", primary = false, onClick = {
                        work?.cancel()
                        busy = false
                        resetReview()
                    })
                }
            }
        } else if (playlist != null && rows != null) {
            val pending = rows.indices.count { rows[it].status == MatchStatus.Review && it !in selected }
            val missing = rows.count { it.status == MatchStatus.Missing }
            item("review") {
                UtilityPanel {
                    BrowseSectionTitle("Review tracks")
                    Text(playlist.service.label + " · " + count(rows.size, "source song"), style = OndaviType.body)
                    Text("$pending to review · $missing without a match", style = OndaviType.body, color = OndaviColor.muted)
                    if (playlist.limited) {
                        UtilityNotice(
                            if (playlist.total > rows.size) "The service returned ${rows.size} of ${playlist.total} playlist entries."
                            else "The service supplied a playlist preview. More tracks may be available in the original."
                        )
                    }
                    UtilityField(name, { name = it.take(80) }, "Playlist name", enabled = !saving)
                    Text(count(chosen.size, "song") + " selected", style = OndaviType.row)
                    OndaviAction(
                        if (saving) "Saving…" else "Create playlist",
                        enabled = chosen.isNotEmpty() && !saving,
                        onClick = {
                            val title = name.trim().ifEmpty { playlist.title }
                            val tracks = chosen
                            saving = true
                            error = null
                            scope.launch {
                                try {
                                    onImported(createPlaylist(title, tracks))
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    error = "Couldn’t save the playlist. Try again."
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    )
                }
            }
        }
        if (!busy) item("link") {
            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                if (rows == null) {
                    Text(
                        "Paste a public playlist link from Spotify, Apple Music, Deezer, YouTube Music or SoundCloud.",
                        style = OndaviType.body, color = OndaviColor.muted
                    )
                    if (!online) UtilityNotice("Go online to import a playlist.")
                } else {
                    TextButton(enabled = !saving, onClick = { showLink = !showLink }) {
                        Text(if (showLink) "Hide playlist link" else "Playlist link")
                    }
                }
                if (rows == null || showLink) {
                    UtilityField(
                        link, {
                            link = it.take(16_384)
                            error = null
                            resetReview()
                        }, "Playlist link", enabled = !saving,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )
                    OndaviAction(
                        if (rows == null) "Load playlist" else "Reload playlist", ::loadPlaylist,
                        enabled = online && link.isNotBlank() && !saving, primary = rows == null
                    )
                }
            }
        }
        if (!busy && rows != null) {
            item("track-filters") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                    OndaviChip("All tracks", !reviewOnly, { reviewOnly = false })
                    OndaviChip("Needs review", reviewOnly, { reviewOnly = true })
                }
            }
            val indices = if (reviewOnly) rows.indices.filter { rows[it].status != MatchStatus.Matched } else rows.indices.toList()
            items(indices, key = { it }) { index ->
                val match = rows[index]
                val song = selected[index]
                UtilityPanel {
                    Text("${index + 1}. ${match.track.title}", style = OndaviType.row)
                    if (match.track.artist.isNotBlank()) Text(match.track.artist, style = OndaviType.secondary, color = OndaviColor.muted)
                    if (match.status == MatchStatus.Missing) {
                        Text(match.reason ?: "No match found.", style = OndaviType.secondary, color = OndaviColor.muted)
                    } else {
                        if (match.status == MatchStatus.Matched || song != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = song != null, enabled = !saving, onCheckedChange = { checked ->
                                    selected = if (checked) selected + (index to match.candidates.first()) else selected - index
                                })
                                Text(song?.title ?: match.candidates.first().title, style = OndaviType.body)
                            }
                        }
                        match.reason?.let { Text(it, style = OndaviType.secondary, color = OndaviColor.muted) }
                        if (match.status == MatchStatus.Review || match.candidates.size > 1) {
                            OndaviAction(
                                if (song == null) "Choose match" else "Change match",
                                { reviewing = index }, enabled = !saving, primary = false
                            )
                        }
                    }
                }
            }
        }
    }
    reviewing?.let { index ->
        rows?.getOrNull(index)?.let { match ->
            OndaviModal("Choose match", { reviewing = null }) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(OndaviSpace.screen),
                    verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
                ) {
                    BrowseSectionTitle("Choose match")
                    val duration = match.track.durationMs?.let(::elapsed)
                    Text(listOfNotNull(match.track.title, duration).joinToString(" · "), style = OndaviType.body)
                    match.candidates.forEach { song ->
                        TextButton(onClick = {
                            selected = selected + (index to song)
                            reviewing = null
                        }) {
                            Text(listOfNotNull(song.title, song.artist.ifBlank { null },
                                song.metadata.durationMs?.let(::elapsed)).joinToString(" · "))
                        }
                    }
                    GlassDivider()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small, Alignment.End)) {
                        TextButton(onClick = {
                            selected = selected - index
                            reviewing = null
                        }) { Text("Skip track") }
                        OndaviAction("Cancel", { reviewing = null }, primary = false)
                    }
                }
            }
        }
    }
}
