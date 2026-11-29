package space.ondavi.android

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.delay
import kotlin.math.roundToLong

@Composable
internal fun ConnectScreen(connect: ConnectCoordinator, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val state by connect.state.collectAsStateWithLifecycle()
    var lyricsDeviceId by rememberSaveable { mutableStateOf<String?>(null) }
    val lyricsDevice = state.devices.firstOrNull { it.id == lyricsDeviceId }
    val lyricsSong = lyricsDevice?.snapshot?.track?.toAndroidSong()
    LaunchedEffect(lyricsDeviceId, lyricsSong?.id) {
        if (lyricsDeviceId != null && lyricsSong == null) lyricsDeviceId = null
    }
    fun close() {
        connect.dismissError()
        if (lyricsDeviceId != null) lyricsDeviceId = null else onBack()
    }
    BackHandler { close() }

    Column(modifier.fillMaxSize()) {
        if (lyricsSong != null && lyricsDevice != null) {
            UtilityHeader("Lyrics", ::close, Modifier.padding(horizontal = OndaviSpace.medium))
            state.error?.let { ConnectError(it, connect::dismissError, Modifier.padding(horizontal = OndaviSpace.screen)) }
            val context = LocalContext.current
            val track = checkNotNull(lyricsDevice.snapshot.track)
            TrackLyricsScreen(
                song = lyricsSong,
                repository = remember(context) { LyricsRepository.get(context) },
                durationMs = track.durationMs,
                canSeek = track.durationMs > 0,
                position = { rememberConnectPosition(connect, lyricsDevice, 150) },
                onSeek = { connect.remoteCommand(lyricsDevice, ConnectAction.Seek(track.id, it)) },
                modifier = Modifier.weight(1f)
            )
        } else {
            val status = state.status.label(state.devices.isEmpty())
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = OndaviSpace.screen, end = OndaviSpace.screen, bottom = OndaviSpace.screen),
                verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
            ) {
                item("heading") { UtilityHeader("Connect", ::close) }
                state.error?.let { error -> item("error") { ConnectError(error, connect::dismissError) } }
                status?.let { label ->
                    item("status") {
                        if (state.status == ConnectStatus.Inactive || state.status == ConnectStatus.Connecting) {
                            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)) {
                                Text(label, style = OndaviType.body, color = OndaviColor.muted)
                                OndaviSkeleton(label, rows = 2)
                            }
                        } else {
                            UtilityNotice(label, error = state.status == ConnectStatus.Unavailable)
                        }
                    }
                }
                items(state.devices, key = { it.id }) { device ->
                    ConnectDeviceControls(connect, device, state.busyDeviceId, state.hasLocalTrack,
                        onLyrics = { lyricsDeviceId = device.id })
                }
            }
        }
    }
}

@Composable
private fun ConnectError(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        UtilityNotice(message, error = true)
        TextButton(onClick = onDismiss) { Text("Dismiss") }
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun RemoteConnectMiniPlayer(connect: ConnectCoordinator, onOpen: () -> Unit) {
    val state by connect.state.collectAsStateWithLifecycle()
    val device = state.remote ?: return
    val track = device.snapshot.track ?: return
    val context = LocalContext.current
    val loader = remember(context) { ArtworkLoader.get(context) }
    val artwork by rememberArtwork(track.androidArtwork(), loader)
    val playing = device.snapshot.playing
    OndaviPlaybackBar(
        track.title, device.name, onOpen,
        modifier = Modifier.padding(horizontal = OndaviSpace.small, vertical = OndaviSpace.half),
        artwork = artwork, openLabel = "Open remote playback"
    ) {
        OndaviIconButton(
            if (playing) RemotePause else RemotePlay, if (playing) "Pause" else "Play",
            { connect.toggleRemotePlayback(device) }
        )
        OndaviIconButton(RemoteNext, "Next", { connect.remoteCommand(device, ConnectAction.Transport.Next) })
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun ConnectDeviceControls(
    connect: ConnectCoordinator, device: ConnectDevice, busyDeviceId: String?, hasLocalTrack: Boolean, onLyrics: () -> Unit
) {
    val snapshot = device.snapshot
    val track = snapshot.track
    UtilityPanel {
        BrowseSectionTitle(device.name)
        Text(device.platform, style = OndaviType.secondary, color = OndaviColor.muted)
        if (track != null) {
            val context = LocalContext.current
            val loader = remember(context) { ArtworkLoader.get(context) }
            Row(
                Modifier.padding(top = OndaviSpace.small),
                horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium), verticalAlignment = Alignment.CenterVertically
            ) {
                Artwork(track.androidArtwork(), loader, Modifier.size(OndaviSpace.artwork))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)) {
                    Text(track.title, style = OndaviType.row)
                    if (track.artist.isNotBlank()) Text(track.artist, style = OndaviType.secondary, color = OndaviColor.muted)
                }
            }
            if (track.durationMs > 0) RemoteSeek(connect, device, track)
            OndaviTransport(
                playIcon = if (snapshot.playing) RemotePause else RemotePlay,
                playLabel = if (snapshot.playing) "Pause" else "Play",
                onPlayPause = { connect.toggleRemotePlayback(device) },
                onPrevious = { connect.remoteCommand(device, ConnectAction.Transport.Previous) },
                onNext = { connect.remoteCommand(device, ConnectAction.Transport.Next) },
                previousIcon = RemotePrevious, nextIcon = RemoteNext, canSkipNext = true
            )
            if (track.toAndroidSong() != null) {
                OndaviAction("Lyrics", onLyrics, primary = false)
            }
            GlassDivider()
        }
        var volume by remember(device.id) { mutableStateOf<Float?>(null) }
        Text("Volume", style = OndaviType.action)
        OndaviSlider(
            value = volume ?: snapshot.volume.toFloat(),
            onChange = { volume = it },
            label = "Volume on ${device.name}",
            onCommit = {
                volume?.let { connect.remoteCommand(device, ConnectAction.Volume(it.toDouble())) }
                volume = null
            }
        )
        if (track != null || hasLocalTrack) {
            GlassDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                if (track != null) OndaviAction(
                    if (busyDeviceId == device.id) "Starting…" else "Play here",
                    { connect.playHere(device) }, enabled = busyDeviceId == null
                )
                if (hasLocalTrack) OndaviAction("Play on ${device.name}", { connect.moveTo(device) }, primary = false)
            }
        }
    }
}

private fun ConnectCoordinator.toggleRemotePlayback(device: ConnectDevice) {
    remoteCommand(device, if (device.snapshot.playing) ConnectAction.Transport.Pause else ConnectAction.Transport.Play)
}

@Composable
private fun RemoteSeek(connect: ConnectCoordinator, device: ConnectDevice, track: ConnectTrack) {
    val position = rememberConnectPosition(connect, device, 500)
    var target by remember(device.id, track.id) { mutableStateOf<Float?>(null) }
    val visible = target ?: position.toFloat()
    OndaviSlider(
        value = visible.coerceIn(0f, track.durationMs.toFloat()),
        onChange = { target = it },
        label = "Seek on ${device.name}",
        onCommit = {
            target?.let { connect.remoteCommand(device, ConnectAction.Seek(track.id, it.roundToLong())) }
            target = null
        },
        range = 0f..track.durationMs.toFloat()
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(connectTime(visible.roundToLong()), style = OndaviType.caption, color = OndaviColor.muted)
        Text(connectTime(track.durationMs), style = OndaviType.caption, color = OndaviColor.muted)
    }
}

private val RemotePlay = playerIcon("Play", "M7 4.5l12 7.5-12 7.5v-15z")
private val RemotePause = playerIcon("Pause", "M7 4h3.6v16H7zM13.4 4H17v16h-3.6z")
private val RemotePrevious = playerIcon("Previous", "M6 5v14M18 5l-9 7 9 7V5z")
private val RemoteNext = playerIcon("Next", "M18 5v14M6 5l9 7-9 7V5z")

@Composable
private fun rememberConnectPosition(connect: ConnectCoordinator, device: ConnectDevice, intervalMs: Long): Long {
    val position by produceState(connect.positionMs(device), device) {
        value = connect.positionMs(device)
        while (device.snapshot.playing) {
            delay(intervalMs)
            value = connect.positionMs(device)
        }
    }
    return position
}

private fun connectTime(position: Long): String {
    val seconds = position / 1_000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

private fun ConnectStatus.label(empty: Boolean): String? = when (this) {
    ConnectStatus.SignIn -> "Sign in to see your other devices."
    ConnectStatus.Offline -> "Connect is unavailable offline."
    ConnectStatus.Inactive, ConnectStatus.Connecting -> "Connecting to your devices…"
    ConnectStatus.Unavailable -> "Could not connect to your devices. Retrying…"
    ConnectStatus.Available -> if (empty) "No other devices are connected." else null
}
