package space.ondavi.android

import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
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
        Column(
            Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.screen, vertical = OndaviSpace.medium),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)
        ) {
            Text(song.title, Modifier.semantics { heading() }, style = OndaviType.trackTitle,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (song.artist.isNotBlank()) {
                Text(song.artist, style = OndaviType.trackArtist, color = OndaviColor.muted)
            }
        }
        when (val result = lyrics) {
            is Lyrics.Synced -> {
                SyncedLines(
                    result.lines, lyricIndexAt(result.lines, position()), canSeek, onSeek,
                    modifier = Modifier.weight(1f)
                )
            }
            is Lyrics.Plain -> LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = OndaviSpace.screen, vertical = OndaviSpace.medium),
                verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
            ) {
                itemsIndexed(result.text.lines()) { _, line ->
                    Text(line, style = OndaviType.lyric)
                }
                item { LyricsSource(result.source) }
            }
            Lyrics.Instrumental -> OndaviMessage("Instrumental track", "", DiscIcon)
            Lyrics.Missing -> OndaviMessage("No lyrics found for this track.", "", DiscIcon)
            Lyrics.Offline -> OndaviMessage("Lyrics haven’t been saved for this track.", "", DiscIcon,
                actionLabel = "Retry", onAction = { attempt++ })
            null -> if (error) OndaviMessage("Couldn’t load lyrics.", "", DiscIcon,
                actionLabel = "Retry", onAction = { attempt++ }, error = true)
            else OndaviSkeleton("Loading lyrics", Modifier.padding(OndaviSpace.screen))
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
        Row(
            Modifier.fillMaxWidth().heightIn(min = OndaviSpace.touch).padding(horizontal = OndaviSpace.screen),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Synced lyrics", Modifier.weight(1f),
                color = OndaviColor.muted, style = OndaviType.caption
            )
            if (!following) TextButton(onClick = { following = true }) { Text("Follow lyrics") }
        }
        LazyColumn(
            Modifier.fillMaxSize(), state = scroll,
            contentPadding = PaddingValues(
                start = OndaviSpace.medium, end = OndaviSpace.medium,
                top = OndaviSpace.small, bottom = OndaviSpace.large
            ),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
        ) {
            itemsIndexed(lines) { index, line ->
                val selected = index == active
                val emphasis by animateColorAsState(
                    if (selected) OndaviColor.lyricEmphasis else Color.Transparent,
                    OndaviMotion.screen(), label = "Current lyric"
                )
                Text(
                    line.text,
                    Modifier.fillMaxWidth().heightIn(min = OndaviSpace.touch).clip(OndaviShape.card)
                        .background(emphasis)
                        .semantics {
                            this.selected = selected
                            if (selected) stateDescription = "Current lyric"
                        }
                        .clickable(enabled = canSeek, onClickLabel = "Seek to this lyric") {
                            following = true
                            onSeek(line.positionMs)
                        }.padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small),
                    color = if (selected) OndaviColor.text else OndaviColor.lyricInactive,
                    style = OndaviType.lyric
                )
            }
            item { LyricsSource("LRCLIB") }
        }
    }
}

@Composable
private fun LyricsSource(name: String) {
    Text(
        "Lyrics by $name", Modifier.padding(OndaviSpace.medium),
        color = OndaviColor.muted, style = OndaviType.caption
    )
}
