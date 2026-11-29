package space.ondavi.android

import android.animation.ValueAnimator
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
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
        modifier = modifier,
        showTrackHeading = false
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
    modifier: Modifier = Modifier,
    showTrackHeading: Boolean = true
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
        if (showTrackHeading) Column(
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
                val active = lyricIndexAt(result.lines, position())
                SyncedLines(
                    result.lines, active, canSeek, onSeek,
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
    Column(modifier) {
        if (!following) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.screen),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { following = true }) { Text("Follow lyrics") }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val anchor = with(LocalDensity.current) { (maxHeight * OndaviSpace.LyricAnchorFraction).roundToPx() }
            val bottom = maxHeight * (1f - OndaviSpace.LyricAnchorFraction)
            LaunchedEffect(active, following, lines, anchor) {
                if (!following) return@LaunchedEffect
                val offset = if (active > 0) -anchor else 0
                val index = active.coerceAtLeast(0)
                if (ValueAnimator.areAnimatorsEnabled()) scroll.animateScrollToItem(index, offset)
                else scroll.scrollToItem(index, offset)
            }
            LazyColumn(
                Modifier.fillMaxSize().lyricEdgeFade(), state = scroll,
                contentPadding = PaddingValues(
                    start = OndaviSpace.medium, end = OndaviSpace.screen,
                    top = OndaviSpace.large, bottom = bottom
                ),
                verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
            ) {
                itemsIndexed(lines) { index, line ->
                    LyricText(line, index == active, index < active, canSeek) {
                        following = true
                        onSeek(line.positionMs)
                    }
                }
                item { LyricsSource("LRCLIB") }
            }
        }
    }
}

private fun Modifier.lyricEdgeFade() = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val edge = OndaviSpace.lyricFade.toPx().coerceAtMost(size.height / 2)
    val fade = if (size.height > 0) edge / size.height else 0f
    val mask = Brush.verticalGradient(
        0f to Color.Transparent, fade to Color.Black,
        (1f - fade) to Color.Black, 1f to Color.Transparent
    )
    onDrawWithContent {
        drawContent()
        drawRect(mask, blendMode = BlendMode.DstIn)
    }
}

@Composable
private fun LyricText(line: LyricLine, selected: Boolean, past: Boolean, canSeek: Boolean, seek: () -> Unit) {
    val color by animateColorAsState(
        when {
            selected -> OndaviColor.text
            past -> OndaviColor.lyricPast
            else -> OndaviColor.lyricInactive
        }, OndaviMotion.lyric(), label = "Lyric color"
    )
    val emphasis by animateFloatAsState(if (selected) 1f else 0f, OndaviMotion.lyric(), label = "Current lyric")
    val shift = with(LocalDensity.current) { OndaviSpace.half.toPx() }
    Text(
        line.text,
        Modifier.fillMaxWidth().heightIn(min = OndaviSpace.touch).clip(OndaviShape.card)
            .semantics {
                this.selected = selected
                if (selected) stateDescription = "Current lyric"
            }
            .ondaviClickable(enabled = canSeek, onClickLabel = "Seek to this lyric", onClick = seek)
            .drawBehind {
                val bar = OndaviSpace.lyricMarker.toPx()
                drawRoundRect(
                    OndaviColor.text, topLeft = Offset(0f, shift),
                    size = Size(bar, (size.height - shift * 2).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius(bar), alpha = emphasis
                )
            }
            .padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.half)
            .graphicsLayer { translationX = shift * emphasis },
        color = color,
        style = OndaviType.lyric
    )
}

@Composable
private fun LyricsSource(name: String) {
    Text(
        "Lyrics by $name", Modifier.padding(OndaviSpace.medium),
        color = OndaviColor.muted, style = OndaviType.caption
    )
}
