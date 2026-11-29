package space.ondavi.android

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
    val cover by rememberArtwork(current.mediaMetadata.artworkUri, artworkLoader)
    val detail = when {
        playback.error != null -> "Playback failed"
        playback.state == Player.STATE_BUFFERING -> "Buffering…"
        else -> current.mediaMetadata.artist?.toString().orEmpty()
    }
    OndaviPlaybackBar(
        current.title(), detail, onOpen,
        Modifier.padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.half),
        artwork = cover, openLabel = "Open Now Playing",
        coverModifier = Modifier.sharedPlayerPart(current.mediaId, "cover", artwork = true)
    ) {
        OndaviIconButton(
            if (playback.showPause) PauseIcon else PlayIcon,
            if (playback.showPause) "Pause" else "Play",
            { player.togglePlayback(playback) },
            Modifier.sharedPlayerPart(current.mediaId, "play")
        )
        OndaviIconButton(
            NextIcon, "Next", { player.skipNext() },
            Modifier.sharedPlayerPart(current.mediaId, "next"), enabled = playback.canSkip
        )
    }
}

private enum class PlayerPage(val title: String) { Main("Now Playing"), Lyrics("Lyrics"), Queue("Queue") }

@Composable
@OptIn(UnstableApi::class)
internal fun NowPlayingScreen(
    player: MediaController,
    playback: PlaybackView,
    artworkLoader: BitmapLoader,
    favorites: Set<String>,
    libraryActions: LibraryActions?,
    onOpenDevices: (() -> Unit)?,
    active: Boolean,
    onClose: () -> Unit
) {
    var destination by rememberSaveable { mutableStateOf(PlayerPage.Main) }
    val current = playback.current
    val currentSong = remember(current) { current?.librarySong() }
    val page = if (destination == PlayerPage.Lyrics && currentSong == null) PlayerPage.Main else destination
    val cover by rememberArtwork(current?.mediaMetadata?.artworkUri, artworkLoader)
    val context = LocalContext.current
    val lyrics = remember(context.applicationContext) { LyricsRepository.get(context) }
    fun goBack() {
        if (page == PlayerPage.Main) onClose() else destination = PlayerPage.Main
    }

    BackHandler(enabled = active) { goBack() }
    Box(Modifier.fillMaxSize().semantics { paneTitle = page.title }) {
        OndaviPlayerAtmosphere(cover, Modifier.matchParentSize())
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = OndaviSpace.medium),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
                ) {
                    OndaviIconButton(CollapseIcon, "Back", ::goBack)
                    Spacer(Modifier.weight(1f))
                    if (onOpenDevices != null && page == PlayerPage.Main) {
                        OndaviIconButton(DeviceIcon, "Devices", onOpenDevices)
                    }
                }
            },
            bottomBar = {
                Column(
                    Modifier.fillMaxWidth().background(Brush.verticalGradient(
                        listOf(Color.Transparent, OndaviColor.playerGlass, OndaviColor.playerPanelBottom)
                    )).navigationBarsPadding().padding(horizontal = OndaviSpace.playerControlGutter),
                    verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)
                ) {
                    val expandedArtwork = page == PlayerPage.Main
                    if (current != null) {
                        PlayerTrack(
                            current, if (expandedArtwork) null else cover,
                            compact = !expandedArtwork, favorites, libraryActions,
                            onShowArtwork = { destination = PlayerPage.Main }
                        )
                    }
                    val transition = LocalPlayerTransition.current.takeIf { expandedArtwork }
                    CompositionLocalProvider(LocalPlayerTransition provides transition) {
                        if (current != null) PlayerControls(player, playback, current.mediaId)
                    }
                    PlayerTools(
                        player, playback, page, currentSong != null,
                        onLyrics = { destination = if (page == PlayerPage.Lyrics) PlayerPage.Main else PlayerPage.Lyrics },
                        onQueue = { destination = if (page == PlayerPage.Queue) PlayerPage.Main else PlayerPage.Queue }
                    )
                }
            }
        ) { padding ->
            val body = Modifier.fillMaxSize().padding(padding).ondaviPageEntry(page)
            when (page) {
                PlayerPage.Lyrics -> if (currentSong != null) {
                    LyricsScreen(currentSong, player, playback, lyrics, body)
                }
                PlayerPage.Queue -> PlayerQueue(player, playback, artworkLoader, libraryActions, body)
                PlayerPage.Main -> BoxWithConstraints(body) {
                    val coverWidth = minOf(OndaviSpace.playerCoverMax,
                        maxWidth - OndaviSpace.playerCoverGutter * 2, maxHeight - OndaviSpace.small * 2)
                    if (current != null && coverWidth > OndaviSpace.none) {
                        OndaviCover(
                            cover,
                            Modifier.align(Alignment.Center).sharedPlayerPart(current.mediaId, "cover", artwork = true)
                                .size(coverWidth),
                            shape = OndaviShape.artwork
                        )
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun PlayerQueue(
    player: MediaController,
    playback: PlaybackView,
    artworkLoader: BitmapLoader,
    libraryActions: LibraryActions?,
    modifier: Modifier
) {
    val list = rememberLazyListState()
    val move: (String, String) -> Unit = { from, to ->
        player.sendCustomCommand(MOVE_QUEUE_ITEM, Bundle().apply {
            putString(FROM_ITEM_KEY, from)
            putString(TO_ITEM_KEY, to)
        })
    }
    val reorder = rememberQueueReorder(list, move)
    val current = playback.current
    Column(modifier) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.screen, vertical = OndaviSpace.small),
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
        ) {
            if (current != null && playback.queue.lastOrNull()?.item?.mediaId != current.mediaId) {
                OndaviAction("Clear upcoming", { player.sendCustomCommand(CLEAR_UPCOMING, Bundle.EMPTY) }, primary = false)
            }
            if (playback.queue.isNotEmpty()) {
                OndaviAction("Clear queue", {
                    player.pause()
                    player.clearMediaItems()
                }, primary = false)
            }
        }
        if (playback.queue.isEmpty()) {
            OndaviMessage("Queue is empty.", "", QueueIcon)
        } else {
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(bottom = OndaviSpace.medium)) {
                itemsIndexed(playback.queue, key = { _, row -> QUEUE_ROW_PREFIX + row.item.mediaId }) { position, row ->
                    QueueItem(player, playback, position, row, artworkLoader, libraryActions, reorder, move)
                }
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun PlayerTrack(
    current: MediaItem,
    cover: Bitmap?,
    compact: Boolean,
    favorites: Set<String>,
    libraryActions: LibraryActions?,
    onShowArtwork: () -> Unit
) {
    val song = remember(current) { current.librarySong() }
    val open = libraryActions?.openCatalog
    Row(
        Modifier.fillMaxWidth().padding(top = OndaviSpace.half, bottom = OndaviSpace.half),
        horizontalArrangement = Arrangement.spacedBy(if (compact) OndaviSpace.small else OndaviSpace.none),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (compact) {
            OndaviCover(
                cover, Modifier.size(OndaviSpace.touch)
                    .ondaviClickable(onClickLabel = "Show cover artwork", onClick = onShowArtwork)
            )
        }
        val openTrack = libraryActions?.openTrackTarget
        val trackLink = if (!compact && song != null && !song.isLocal && openTrack != null) {
            Modifier.heightIn(min = OndaviSpace.touch)
                .ondaviClickable(onClickLabel = "Open release for ${song.title}") { openTrack(song) }
        } else Modifier
        Column(
            Modifier.weight(1f).then(trackLink),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.half, Alignment.CenterVertically)
        ) {
            Text(
                current.title(), style = if (compact) OndaviType.row else OndaviType.playerTitle,
                maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis
            )
            if (song != null) {
                ArtistCredits(song.artist, song.metadata.artists, open, maxLines = 1,
                    style = if (compact) OndaviType.secondary else OndaviType.trackArtist)
            }
            else current.mediaMetadata.artist?.toString()?.takeIf(String::isNotBlank)?.let {
                Text(it, style = if (compact) OndaviType.secondary else OndaviType.trackArtist, color = OndaviColor.muted,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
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
}

@Composable
private fun PlayerControls(player: MediaController, playback: PlaybackView, mediaId: String) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
    ) {
        PlayerProgress(player, playback, mediaId)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OndaviIconButton(PreviousIcon, "Previous", {
                player.seekToPrevious()
                if (player.playWhenReady && playback.state == Player.STATE_IDLE) player.prepare()
            }, iconSize = OndaviSpace.playerSkipGlyph)
            OndaviIconButton(
                if (playback.showPause) PauseIcon else PlayIcon,
                if (playback.showPause) "Pause" else "Play",
                { player.togglePlayback(playback) },
                Modifier.sharedPlayerPart(mediaId, "play").size(OndaviSpace.play),
                iconSize = OndaviSpace.playerPlayGlyph
            )
            OndaviIconButton(
                NextIcon, "Next", { player.skipNext() },
                Modifier.sharedPlayerPart(mediaId, "next"), enabled = playback.canSkip,
                iconSize = OndaviSpace.playerSkipGlyph
            )
        }
        if (playback.error != null) Text(playback.error, color = OndaviColor.danger, style = OndaviType.body)
        else if (playback.state == Player.STATE_BUFFERING) Text("Buffering…", style = OndaviType.secondary)
    }
}

@Composable
private fun PlayerTools(
    player: MediaController, playback: PlaybackView, page: PlayerPage, lyricsAvailable: Boolean,
    onLyrics: () -> Unit, onQueue: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
        val hasTrack = playback.current != null
        OndaviIconButton(
            ShuffleIcon, if (playback.shuffle) "Shuffle · On" else "Shuffle · Off",
            { player.shuffleModeEnabled = !playback.shuffle },
            Modifier.size(OndaviSpace.playerToolSize), enabled = hasTrack, selected = playback.shuffle,
            tint = if (playback.shuffle) OndaviColor.text else OndaviColor.muted
        )
        OndaviIconButton(LyricIcon, "Lyrics", onLyrics, Modifier.size(OndaviSpace.playerToolSize),
            enabled = lyricsAvailable, selected = page == PlayerPage.Lyrics)
        OndaviIconButton(QueueIcon, "Queue", onQueue, Modifier.size(OndaviSpace.playerToolSize),
            selected = page == PlayerPage.Queue)
        val repeatLabel = when (playback.repeat) {
            Player.REPEAT_MODE_ALL -> "Repeat · All"
            Player.REPEAT_MODE_ONE -> "Repeat · One"
            else -> "Repeat · Off"
        }
        OndaviIconButton(
            if (playback.repeat == Player.REPEAT_MODE_ONE) RepeatOneIcon else RepeatIcon,
            repeatLabel, {
                player.repeatMode = when (playback.repeat) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }, Modifier.size(OndaviSpace.playerToolSize), enabled = hasTrack,
            selected = playback.repeat != Player.REPEAT_MODE_OFF,
            tint = if (playback.repeat == Player.REPEAT_MODE_OFF) OndaviColor.muted else OndaviColor.text
        )
    }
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
private fun PlayerProgress(player: MediaController, playback: PlaybackView, id: String) {
    val position by rememberPlaybackPosition(player, playback, 500)
    var drag by remember(id) { mutableStateOf<Float?>(null) }
    val duration = playback.duration.coerceAtLeast(0)
    val shownPosition = drag?.toLong() ?: position
    OndaviSlider(
        value = shownPosition.coerceIn(0L, duration).toFloat(),
        onChange = { drag = it },
        label = "Playback position",
        enabled = playback.canSeek && duration > 0,
        range = 0f..duration.coerceAtLeast(1).toFloat(),
        onCommit = {
            drag?.toLong()?.let(player::seekTo)
            drag = null
        }
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(elapsed(shownPosition), color = OndaviColor.muted, style = OndaviType.caption)
        Text(
            if (duration > 0) "−" + elapsed((duration - shownPosition).coerceAtLeast(0)) else "—",
            color = OndaviColor.muted, style = OndaviType.caption,
            modifier = Modifier.semantics {
                contentDescription = if (duration > 0) "${elapsed((duration - shownPosition).coerceAtLeast(0))} remaining"
                    else "Duration unavailable"
            }
        )
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun QueueItem(
    player: MediaController, playback: PlaybackView, position: Int, row: QueueRow,
    artworkLoader: BitmapLoader,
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
            else Text(row.item.title(), style = OndaviType.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            val artist = row.item.mediaMetadata.artist?.toString().orEmpty()
            Text(
                if (current) listOf("Current track", artist).filter(String::isNotBlank).joinToString(" · ") else artist,
                style = OndaviType.secondary, color = OndaviColor.muted, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            Artwork(row.item.mediaMetadata.artworkUri, artworkLoader, Modifier.size(OndaviSpace.touch))
        },
        modifier = Modifier.zIndex(if (dragging) 1f else 0f)
            .graphicsLayer { translationY = reorder.translation(key) }
            .padding(horizontal = OndaviSpace.medium).heightIn(min = OndaviSpace.row).clip(OndaviShape.card)
            .ondaviClickable(onClickLabel = "Play this song", onClick = ::playHere),
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canReorder) QueueDragHandle(key, reorder, move)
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
        }
    )
}

@Composable
internal fun TrackMenu(enabled: Boolean = true, content: @Composable (() -> Unit) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
        OndaviIconButton(OverflowIcon, "More track actions", { expanded = true }, enabled = enabled)
    }
}

private fun MediaController.togglePlayback(playback: PlaybackView) {
    if (playback.showPause) {
        pause()
    } else {
        if (playback.state == Player.STATE_ENDED) seekToDefaultPosition()
        if (playback.state == Player.STATE_IDLE) prepare()
        play()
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
    shape: Shape = OndaviShape.artwork
) {
    val bitmap by rememberArtwork(uri, loader)
    OndaviCover(bitmap, modifier, shape)
}

@Composable
@OptIn(UnstableApi::class)
internal fun ArtworkAtmosphere(uri: Uri?, loader: BitmapLoader, modifier: Modifier) {
    val bitmap by rememberArtwork(uri, loader)
    OndaviGlassArtwork(bitmap, modifier)
}

@Composable
@OptIn(UnstableApi::class)
internal fun rememberArtwork(uri: Uri?, loader: BitmapLoader): State<Bitmap?> {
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
private val CollapseIcon = playerIcon("Back", "M5 9l7 7 7-7", filled = false)
private val QueueIcon = playerIcon("Queue", "M5 6h14M5 12h14M5 18h9", filled = false)
private val LyricIcon = playerIcon("Lyrics", "M4 4h16v12H10l-4 4v-4H4zM8 8h8M8 12h5", filled = false)
private val ShuffleIcon = playerIcon("Shuffle", "M3 6h3c5 0 5 12 10 12h4m-3-3 3 3-3 3M3 18h3c5 0 5-12 10-12h4m-3-3 3 3-3 3", filled = false)
private val RepeatIcon = playerIcon("Repeat", "M4 10V9a3 3 0 0 1 3-3h12m-3-3 3 3-3 3M20 14v1a3 3 0 0 1-3 3H5m3-3-3 3 3 3", filled = false)
private val RepeatOneIcon = playerIcon("Repeat one", "M4 10V9a3 3 0 0 1 3-3h12m-3-3 3 3-3 3M20 14v1a3 3 0 0 1-3 3H5m3-3-3 3 3 3m3-10 1-1v5", filled = false)
private val DeviceIcon = playerIcon("Devices", "M3 4h18v13H3zM8 21h8M12 17v4", filled = false)
private val OverflowIcon = playerIcon("More track actions", "M12 5h0.1M12 12h0.1M12 19h0.1", filled = false)

internal fun playerIcon(name: String, path: String, filled: Boolean = true): ImageVector =
    ImageVector.Builder(name, OndaviSpace.icon, OndaviSpace.icon, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
