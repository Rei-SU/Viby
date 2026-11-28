package space.ondavi.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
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
    var link by rememberSaveable { mutableStateOf(initialLink) }
    var name by rememberSaveable { mutableStateOf("") }
    var source by remember { mutableStateOf<ImportedPlaylist?>(null) }
    var matches by remember { mutableStateOf<List<PlaylistMatch>?>(null) }
    var selected by remember { mutableStateOf(emptyMap<Int, Song>()) }
    var reviewOnly by rememberSaveable { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf<Int?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var completed by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val playlist = source
    val rows = matches
    val chosen = remember(selected) { selected.toSortedMap().values.distinctBy(Song::id) }

    fun resetReview() {
        source = null
        matches = null
        selected = emptyMap()
        reviewOnly = false
        completed = 0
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

    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item("heading") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OndaviBackButton(onBack = { if (!saving) onBack() })
                Text("Import playlist", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.headlineSmall)
            }
        }
        item("link") {
            Text("Paste a public playlist link from Spotify, Apple Music, Deezer, YouTube Music or SoundCloud.")
            OutlinedTextField(
                value = link, onValueChange = { link = it.take(16_384); error = null; resetReview() },
                label = { Text("Playlist link") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                enabled = !busy && !saving, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true
            )
            if (!online && !busy && rows == null) {
                Text("Go online to import a playlist.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (busy) {
                val total = playlist?.tracks?.size
                Text(if (total == null) "Loading playlist…" else "Matching $completed of $total songs")
                if (total == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { completed.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = {
                    work?.cancel()
                    busy = false
                    resetReview()
                }) { Text("Cancel import") }
            } else {
                Button(enabled = online && link.isNotBlank() && !saving, onClick = {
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
                }) { Text(if (rows == null) "Load playlist" else "Reload playlist") }
            }
        }
        error?.let { item("error") { Text(it, color = MaterialTheme.colorScheme.error) } }
        if (playlist != null && rows != null) {
            val pending = rows.indices.count { rows[it].status == MatchStatus.Review && it !in selected }
            val missing = rows.count { it.status == MatchStatus.Missing }
            item("review") {
                Text("Review tracks", style = MaterialTheme.typography.titleLarge)
                Text(playlist.service.label + " · " + count(rows.size, "source song"))
                if (playlist.limited) {
                    Text(
                        if (playlist.total > rows.size) "The service returned ${rows.size} of ${playlist.total} playlist entries."
                        else "The service supplied a playlist preview. More tracks may be available in the original."
                    )
                }
                Text("$pending to review · $missing without a match")
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(80) }, label = { Text("Playlist name") },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, enabled = !saving
                )
                Button(enabled = chosen.isNotEmpty() && !saving, onClick = {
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
                }) { Text(if (saving) "Saving…" else "Create playlist") }
                Text(count(chosen.size, "song") + " selected", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !reviewOnly, onClick = { reviewOnly = false }, label = { Text("All tracks") })
                    FilterChip(selected = reviewOnly, onClick = { reviewOnly = true }, label = { Text("Needs review") })
                }
            }
            val indices = if (reviewOnly) rows.indices.filter { rows[it].status != MatchStatus.Matched } else rows.indices.toList()
            items(indices, key = { it }) { index ->
                val match = rows[index]
                val song = selected[index]
                GlassPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("${index + 1}. ${match.track.title}", style = MaterialTheme.typography.titleMedium)
                        if (match.track.artist.isNotBlank()) Text(match.track.artist, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (match.status == MatchStatus.Missing) {
                            Text(match.reason ?: "No match found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            if (match.status == MatchStatus.Matched || song != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = song != null, enabled = !saving, onCheckedChange = { checked ->
                                        selected = if (checked) selected + (index to match.candidates.first()) else selected - index
                                    })
                                    Text(song?.title ?: match.candidates.first().title)
                                }
                            }
                            match.reason?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (match.status == MatchStatus.Review || match.candidates.size > 1) {
                                TextButton(enabled = !saving, onClick = { reviewing = index }) {
                                    Text(if (song == null) "Choose match" else "Change match")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    reviewing?.let { index ->
        rows?.getOrNull(index)?.let { match ->
            AlertDialog(
                onDismissRequest = { reviewing = null },
                title = { Text("Choose match") },
                text = {
                    Column {
                        val duration = match.track.durationMs?.let(::elapsed)
                        Text(listOfNotNull(match.track.title, duration).joinToString(" · "))
                        match.candidates.forEach { song ->
                            TextButton(onClick = {
                                selected = selected + (index to song)
                                reviewing = null
                            }) {
                                Text(listOfNotNull(song.title, song.artist.ifBlank { null },
                                    song.metadata.durationMs?.let(::elapsed)).joinToString(" · "))
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { reviewing = null }) { Text("Cancel") } },
                dismissButton = {
                    TextButton(onClick = {
                        selected = selected - index
                        reviewing = null
                    }) { Text("Skip track") }
                }
            )
        }
    }
}
