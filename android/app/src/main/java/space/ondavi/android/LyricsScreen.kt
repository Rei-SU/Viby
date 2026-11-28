package space.ondavi.android

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import kotlinx.coroutines.CancellationException

@Composable
@OptIn(UnstableApi::class)
internal fun LyricsScreen(
    song: Song,
    player: MediaController,
    playback: PlaybackView,
    repository: LyricsRepository,
    modifier: Modifier = Modifier
) {
    TrackLyricsScreen(
        song = song,
        repository = repository,
        durationMs = playback.duration,
        canSeek = playback.canSeek,
        position = { rememberPlaybackPosition(player, playback, 150).value },
        onSeek = { timestamp ->
            if (player.currentMediaItem?.mediaId == playback.current?.mediaId) player.seekTo(timestamp)
        },
        modifier = modifier
    )
}

@Composable
internal fun TrackLyricsScreen(
    song: Song,
    repository: LyricsRepository,
    durationMs: Long,
    canSeek: Boolean,
    position: @Composable () -> Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var lyrics by remember(song.id) { mutableStateOf<Lyrics?>(null) }
    var error by remember(song.id) { mutableStateOf(false) }
    var attempt by remember(song.id) { mutableIntStateOf(0) }
    LaunchedEffect(song.id, attempt) {
        error = false
        lyrics = null
        try {
            lyrics = repository.load(song, durationMs.takeIf { it > 0 } ?: song.metadata.durationMs)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
    }
    Column(modifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text(song.title, style = MaterialTheme.typography.headlineSmall)
            if (song.artist.isNotBlank()) Text(song.artist, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (val result = lyrics) {
            is Lyrics.Synced -> {
                SyncedLines(
                    result.lines, lyricIndexAt(result.lines, position()), canSeek, onSeek,
                    modifier = Modifier.weight(1f)
                )
            }
            is Lyrics.Plain -> LazyColumn(
                Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
            ) {
                itemsIndexed(result.text.lines()) { _, line ->
                    Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 2.dp))
                }
                item { LyricsSource(result.source) }
            }
            Lyrics.Instrumental -> Text("Instrumental track", Modifier.padding(24.dp))
            Lyrics.Missing -> Text("No lyrics found for this track.", Modifier.padding(24.dp))
            Lyrics.Offline -> {
                Text("Lyrics haven’t been saved for this track.", Modifier.padding(horizontal = 24.dp, vertical = 10.dp))
                TextButton(onClick = { attempt++ }, modifier = Modifier.padding(horizontal = 14.dp)) { Text("Retry") }
            }
            null -> if (error) {
                Text("Couldn’t load lyrics.", Modifier.padding(horizontal = 24.dp, vertical = 10.dp))
                TextButton(onClick = { attempt++ }, modifier = Modifier.padding(horizontal = 14.dp)) { Text("Retry") }
            } else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SyncedLines(
    lines: List<LyricLine>,
    active: Int,
    canSeek: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier
) {
    val scroll = rememberLazyListState()
    val dragged by scroll.interactionSource.collectIsDraggedAsState()
    var following by remember(lines) { mutableStateOf(true) }
    LaunchedEffect(dragged) { if (dragged) following = false }
    LaunchedEffect(active, following, lines) {
        if (following) scroll.animateScrollToItem((active - 2).coerceAtLeast(0))
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Synced lyrics", Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge
            )
            if (!following) TextButton(onClick = { following = true }) { Text("Follow lyrics") }
        }
        LazyColumn(
            Modifier.fillMaxSize(), state = scroll,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
        ) {
            itemsIndexed(lines) { index, line ->
                val selected = index == active
                Text(
                    line.text,
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                        .semantics {
                            this.selected = selected
                            if (selected) stateDescription = "Current lyric"
                        }
                        .clickable(enabled = canSeek, onClickLabel = "Seek to this lyric") {
                            following = true
                            onSeek(line.positionMs)
                        }.padding(horizontal = 12.dp, vertical = 11.dp),
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = if (selected) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
                )
            }
            item { LyricsSource("LRCLIB") }
        }
    }
}

@Composable
private fun LyricsSource(name: String) {
    Text(
        "Lyrics by $name", Modifier.padding(vertical = 14.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
    )
}
