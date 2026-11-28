package space.ondavi.android

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import kotlinx.coroutines.delay
import java.util.Locale

internal data class QueueRow(val index: Int, val item: MediaItem)

internal data class PlaybackView(
    val current: MediaItem? = null,
    val queue: List<QueueRow> = emptyList(),
    val duration: Long = 0,
    val playing: Boolean = false,
    val playRequested: Boolean = false,
    val canSeek: Boolean = false,
    val canSkip: Boolean = false,
    val state: Int = Player.STATE_IDLE,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val error: String? = null
) {
    val showPause: Boolean get() = playRequested && state != Player.STATE_ENDED && error == null
}

@Composable
internal fun rememberPlayback(player: MediaController?, autoplay: Boolean = false, online: Boolean = true): PlaybackView {
    val context = LocalContext.current
    val artistProgress = remember(context) { context.getSharedPreferences(ARTIST_QUEUE_PREFERENCES, Context.MODE_PRIVATE) }
    fun view(): PlaybackView {
        if (player == null) return PlaybackView()
        val failure = player.playerError
        return PlaybackView(
            current = player.currentMediaItem,
            queue = player.queueIndices().map { QueueRow(it, player.getMediaItemAt(it)) },
            duration = player.duration.coerceAtLeast(0L),
            playing = player.isPlaying,
            playRequested = player.playWhenReady,
            canSeek = player.isCurrentMediaItemSeekable,
            canSkip = player.hasNextMediaItem() || (online && player.repeatMode == Player.REPEAT_MODE_OFF &&
                (player.currentMediaItem?.artistQueue()?.let { artistProgress.getInt(it.id, 0) != -1 } == true || (autoplay &&
                    player.currentMediaItem?.librarySong()?.id?.let(catalogSongId::matches) == true))),
            state = player.playbackState,
            shuffle = player.shuffleModeEnabled,
            repeat = player.repeatMode,
            error = failure?.let {
                generateSequence(it.cause) { cause -> cause.cause }
                    .filterIsInstance<MusicSourceException>().firstOrNull()?.message
                    ?: "Playback failed. Play to retry, or skip to the next song."
            }
        )
    }
    var playback by remember(player) { mutableStateOf(view()) }
    DisposableEffect(player, autoplay, online) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playback = view()
            }
        }
        player?.addListener(listener)
        playback = view()
        onDispose { player?.removeListener(listener) }
    }
    return playback
}

@Composable
@OptIn(UnstableApi::class)
internal fun MiniPlayer(
    player: MediaController,
    playback: PlaybackView,
    artworkLoader: BitmapLoader,
    onOpen: () -> Unit
) {
    val current = playback.current ?: return
    GlassPanel(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        ArtworkAtmosphere(current.mediaMetadata.artworkUri, artworkLoader, Modifier.matchParentSize(), 0.24f)
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).clickable(onClickLabel = "Open Now Playing", onClick = onOpen)
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Artwork(current.mediaMetadata.artworkUri, artworkLoader, Modifier.size(44.dp))
                Column(Modifier.weight(1f)) {
                    Text(current.title(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val detail = when {
                        playback.error != null -> "Playback failed"
                        playback.state == Player.STATE_BUFFERING -> "Buffering…"
                        else -> current.mediaMetadata.artist?.toString().orEmpty()
                    }
                    if (detail.isNotBlank()) {
                        Text(
                            detail, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    ExpandIcon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            }
            PlayPause(player, playback, compact = true)
            MediaButton(NextIcon, "Next", playback.canSkip) { player.skipNext() }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun NowPlayingScreen(
    player: MediaController,
    playback: PlaybackView,
    artworkLoader: BitmapLoader,
    favorites: Set<String>,
    libraryActions: LibraryActions?,
    onClose: () -> Unit
) {
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val move: (String, String) -> Unit = { from, to ->
        player.sendCustomCommand(MOVE_QUEUE_ITEM, Bundle().apply {
            putString(FROM_ITEM_KEY, from)
            putString(TO_ITEM_KEY, to)
        })
    }
    val reorder = rememberQueueReorder(list, move)
    val current = playback.current
    val currentSong = remember(current) { current?.librarySong() }
    val lyricsVisible = showLyrics && currentSong != null
    BackHandler(enabled = lyricsVisible) { showLyrics = false }
    Scaffold(containerColor = Color.Transparent, topBar = {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(WindowInsets.statusBars.asPaddingValues())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OndaviBackButton(onBack = { if (lyricsVisible) showLyrics = false else onClose() })
            Text(
                if (lyricsVisible) "Lyrics" else "Now Playing",
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(start = 8.dp)
            )
            if (!lyricsVisible && currentSong != null) TextButton(onClick = { showLyrics = true }) { Text("Lyrics") }
        }
    }, bottomBar = {
        if (lyricsVisible) Column(Modifier.navigationBarsPadding()) {
            MiniPlayer(player, playback, artworkLoader) { showLyrics = false }
        }
    }) { padding ->
        val context = LocalContext.current
        if (lyricsVisible && currentSong != null) {
            LyricsScreen(player = player, playback = playback, song = currentSong,
                repository = remember(context.applicationContext) { LyricsRepository.get(context) },
                modifier = Modifier.fillMaxSize().padding(padding)
            )
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
            if (current != null) {
                item("playing") { PlayerDetails(player, playback, current, artworkLoader, favorites, libraryActions) }
            }
            item("queue-title") {
                GlassDivider(Modifier.padding(horizontal = 20.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Queue", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (current != null && playback.queue.lastOrNull()?.item?.mediaId != current.mediaId) {
                        TextButton(onClick = { player.sendCustomCommand(CLEAR_UPCOMING, Bundle.EMPTY) }) {
                            Text("Clear upcoming")
                        }
                    }
                    if (playback.queue.isNotEmpty()) TextButton(onClick = {
                        player.pause()
                        player.clearMediaItems()
                    }) { Text("Clear queue") }
                }
                if (playback.queue.isEmpty()) Text("Queue is empty.", Modifier.padding(horizontal = 20.dp))
            }
            itemsIndexed(playback.queue, key = { _, row -> QUEUE_ROW_PREFIX + row.item.mediaId }) { position, row ->
                QueueItem(player, playback, position, row, libraryActions, reorder, move)
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun PlayerDetails(
    player: MediaController,
    playback: PlaybackView,
    current: MediaItem,
    artworkLoader: BitmapLoader,
    favorites: Set<String>,
    libraryActions: LibraryActions?
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GlassPanel(Modifier.fillMaxWidth()) {
            ArtworkAtmosphere(current.mediaMetadata.artworkUri, artworkLoader, Modifier.matchParentSize())
            Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
                Artwork(
                    current.mediaMetadata.artworkUri, artworkLoader,
                    Modifier.widthIn(max = 328.dp).fillMaxWidth().aspectRatio(1f),
                    RoundedCornerShape(16.dp)
                )
            }
        }
        val song = remember(current) { current.librarySong() }
        val open = libraryActions?.openCatalog
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val openTrack = libraryActions?.openTrackTarget
                Text(
                    current.title(), style = MaterialTheme.typography.headlineSmall,
                    modifier = if (song != null && !song.isLocal && openTrack != null) {
                        Modifier.clickable(onClickLabel = "Open release for ${song.title}") { openTrack(song) }
                    } else Modifier
                )
                if (song != null) ArtistCredits(song.artist, song.metadata.artists, open)
            }
            if (song != null && libraryActions != null) {
                FavoriteButton(song.id in favorites) { libraryActions.toggleFavorite(song) }
                TrackMenu { close ->
                    DropdownMenuItem(text = { Text("Add to playlist") }, onClick = {
                        close()
                        libraryActions.addToPlaylist(song)
                    })
                    DownloadSongMenu(song, libraryActions.downloads, close)
                    TrackNavigationMenu(song, open, close, libraryActions.startRadio)
                }
            }
        }
        PlayerProgress(player, playback, current.mediaId)
        Row(
            horizontalArrangement = Arrangement.spacedBy(27.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MediaButton(PreviousIcon, "Previous", true) {
                player.seekToPrevious()
                if (player.playWhenReady && player.playbackState == Player.STATE_IDLE) player.prepare()
            }
            PlayPause(player, playback)
            MediaButton(NextIcon, "Next", playback.canSkip) { player.skipNext() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlayerModeButton(playback.shuffle, onClick = { player.shuffleModeEnabled = !playback.shuffle }) {
                Text(if (playback.shuffle) "Shuffle · On" else "Shuffle · Off")
            }
            PlayerModeButton(playback.repeat != Player.REPEAT_MODE_OFF, onClick = {
                player.repeatMode = when (playback.repeat) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }) {
                Text(when (playback.repeat) {
                    Player.REPEAT_MODE_ALL -> "Repeat · All"
                    Player.REPEAT_MODE_ONE -> "Repeat · One"
                    else -> "Repeat · Off"
                })
            }
        }
        if (playback.error != null) {
            Text(playback.error, color = MaterialTheme.colorScheme.error)
        } else if (playback.state == Player.STATE_BUFFERING) {
            Text("Buffering…", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PlayerModeButton(active: Boolean, onClick: () -> Unit, label: @Composable () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.clip(CircleShape).background(
            if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
        ),
        content = { label() }
    )
}

@Composable
internal fun rememberPlaybackPosition(player: MediaController, playback: PlaybackView, intervalMs: Long): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val position = remember(player, playback.current?.mediaId) { mutableLongStateOf(player.currentPosition) }
    DisposableEffect(player, position) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                position.longValue = player.currentPosition
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player, lifecycle, playback.playing, playback.current?.mediaId, intervalMs) {
        if (playback.playing) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                position.longValue = player.currentPosition
                delay(intervalMs)
            }
        }
    }
    return position
}

@Composable
@kotlin.OptIn(ExperimentalMaterial3Api::class)
private fun PlayerProgress(player: MediaController, playback: PlaybackView, id: String) {
    val position by rememberPlaybackPosition(player, playback, 500)
    var drag by remember(id) { mutableStateOf<Float?>(null) }
    if (playback.duration > 0) {
        val duration = playback.duration.toFloat()
        val value = (drag ?: position.toFloat()).coerceIn(0f, duration)
        val playedColor = if (playback.canSeek) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant
        Slider(
            value = value,
            valueRange = 0f..duration,
            enabled = playback.canSeek,
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.toLong()?.let(player::seekTo)
                drag = null
            },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Playback position" },
            thumb = { Box(Modifier.size(10.dp).background(playedColor, CircleShape)) },
            track = {
                Box(
                    Modifier.fillMaxWidth().height(10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    ) {
                        Box(Modifier.fillMaxWidth(value / duration).fillMaxHeight().background(playedColor))
                    }
                }
            }
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        Text(elapsed(drag?.toLong() ?: position), color = dim, style = MaterialTheme.typography.labelMedium)
        if (playback.duration > 0) Text(elapsed(playback.duration), color = dim, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun QueueItem(
    player: MediaController, playback: PlaybackView, position: Int, row: QueueRow,
    libraryActions: LibraryActions?,
    reorder: QueueReorder,
    move: (String, String) -> Unit
) {
    val current = row.item.mediaId == playback.current?.mediaId
    val key = QUEUE_ROW_PREFIX + row.item.mediaId
    val dragging = reorder.draggedKey == key
    val canReorder = playback.queue.size > 1
    fun playHere() {
        player.seekToDefaultPosition(row.index)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }
    ListItem(
        colors = ListItemDefaults.colors(
            containerColor = when {
                dragging -> MaterialTheme.colorScheme.surfaceContainerHighest
                current -> MaterialTheme.colorScheme.surfaceContainer
                else -> Color.Transparent
            }
        ),
        headlineContent = {
            val song = row.item.librarySong()
            if (song != null) SongTitle(song, libraryActions?.openTrackTarget)
            else Text(row.item.title(), maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            val artist = row.item.mediaMetadata.artist?.toString().orEmpty()
            Text(if (current) listOf("Current track", artist).filter(String::isNotBlank).joinToString(" · ") else artist)
        },
        leadingContent = {
            if (canReorder) QueueDragHandle(key, reorder, move) else Text((position + 1).toString())
        },
        modifier = Modifier.zIndex(if (dragging) 1f else 0f)
            .graphicsLayer { translationY = reorder.translation(key) }
            .padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Play this song", onClick = ::playHere),
        trailingContent = {
            TrackMenu { close ->
                DropdownMenuItem(text = { Text("Play") }, onClick = {
                    close()
                    playHere()
                })
                val song = row.item.librarySong()
                if (song != null && libraryActions != null) {
                    DropdownMenuItem(text = { Text("Add to playlist") }, onClick = {
                        close()
                        libraryActions.addToPlaylist(song)
                    })
                    DownloadSongMenu(song, libraryActions.downloads, close)
                    TrackNavigationMenu(song, libraryActions.openCatalog, close, libraryActions.startRadio)
                }
                if (position > 0) {
                    DropdownMenuItem(text = { Text("Move up") }, onClick = {
                        close()
                        move(row.item.mediaId, playback.queue[position - 1].item.mediaId)
                    })
                }
                if (position < playback.queue.lastIndex) {
                    DropdownMenuItem(text = { Text("Move down") }, onClick = {
                        close()
                        move(row.item.mediaId, playback.queue[position + 1].item.mediaId)
                    })
                }
                DropdownMenuItem(text = { Text("Remove from queue") }, onClick = {
                    close()
                    player.removeMediaItem(row.index)
                })
            }
        }
    )
}

@Composable
internal fun TrackMenu(enabled: Boolean = true, content: @Composable (() -> Unit) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Text("⋮", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics {
                contentDescription = "More track actions"
            })
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}

@Composable
private fun PlayPause(player: MediaController, playback: PlaybackView, compact: Boolean = false) {
    val icon = if (playback.showPause) PauseIcon else PlayIcon
    IconButton(
        onClick = {
            if (playback.showPause) {
                player.pause()
            } else {
                if (playback.state == Player.STATE_ENDED) player.seekToDefaultPosition()
                if (playback.state == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        },
        modifier = Modifier.size(if (compact) 48.dp else 66.dp),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (compact) Color.Transparent else MaterialTheme.colorScheme.primary,
            contentColor = if (compact) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary
        )
    ) {
        Icon(
            icon,
            contentDescription = if (playback.showPause) "Pause" else "Play",
            modifier = Modifier.size(if (compact) 24.dp else 29.dp)
        )
    }
}

@Composable
private fun MediaButton(icon: ImageVector, label: String, enabled: Boolean, action: () -> Unit) {
    IconButton(onClick = action, enabled = enabled) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(28.dp))
    }
}

private fun MediaController.skipNext() {
    if (!hasNextMediaItem()) {
        sendCustomCommand(RADIO_NEXT, Bundle.EMPTY)
        return
    }
    seekToNextMediaItem()
    if (playWhenReady && playbackState == Player.STATE_IDLE) prepare()
}

@Composable
@OptIn(UnstableApi::class)
internal fun Artwork(
    uri: Uri?,
    loader: BitmapLoader,
    modifier: Modifier,
    shape: Shape = RoundedCornerShape(9.dp)
) {
    val bitmap by rememberArtwork(uri, loader)
    Surface(modifier, shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        val image = bitmap
        if (image != null) {
            Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (uri == null) {
            Image(painterResource(R.drawable.ondavi_icon), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun ArtworkAtmosphere(uri: Uri?, loader: BitmapLoader, modifier: Modifier, opacity: Float = 0.36f) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || uri == null) return
    val bitmap by rememberArtwork(uri, loader)
    val image = bitmap ?: return
    val monochrome = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    Box(modifier) {
        Image(
            image.asImageBitmap(), null, Modifier.matchParentSize().blur(32.dp),
            contentScale = ContentScale.Crop,
            colorFilter = monochrome,
            alpha = opacity
        )
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xd0111115)))))
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun rememberArtwork(uri: Uri?, loader: BitmapLoader): State<Bitmap?> {
    val result = remember(uri, loader) {
        mutableStateOf(uri?.let { (loader as? ArtworkLoader)?.cached(it) })
    }
    if (uri?.scheme != "https" || result.value != null) return result
    val context = LocalContext.current
    val network by remember(context) { NetworkMode.get(context).state }.collectAsStateWithLifecycle()
    DisposableEffect(uri, loader, network.offline) {
        var active = true
        val future = loader.loadBitmap(uri)
        future.addListener({
            if (active) result.value = runCatching { future.get() }.getOrNull()
        }, ContextCompat.getMainExecutor(context))
        onDispose { active = false }
    }
    return result
}

private fun MediaItem.title(): String = mediaMetadata.title?.toString().orEmpty().ifBlank { "Audio" }

internal fun elapsed(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1_000
    return if (seconds >= 3_600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    }
}

// Transport paths match the desktop player’s icons.
private val PlayIcon = playerIcon("Play", "M7 4.5l12 7.5-12 7.5v-15z")
private val PauseIcon = playerIcon("Pause", "M7 4h3.6v16H7zM13.4 4H17v16h-3.6z")
private val PreviousIcon = playerIcon("Previous", "M6 5v14M18 5l-9 7 9 7V5z")
private val NextIcon = playerIcon("Next", "M18 5v14M6 5l9 7-9 7V5z")
private val ExpandIcon = playerIcon("Expand", "M6 15l6-6 6 6", filled = false)

internal fun playerIcon(name: String, path: String, filled: Boolean = true): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
