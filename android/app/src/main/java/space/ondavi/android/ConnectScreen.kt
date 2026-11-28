package space.ondavi.android

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OndaviBackButton(onBack = ::close)
            Text(if (lyricsSong == null) "Connect" else "Lyrics", style = MaterialTheme.typography.titleLarge)
        }
        state.error?.let { error ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = connect::dismissError) { Text("Dismiss") }
            }
        }
        if (lyricsSong != null && lyricsDevice != null) {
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
            if (status != null) Text(status, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f)) {
                items(state.devices, key = { it.id }) { device ->
                    ConnectDeviceControls(connect, device, state.busyDeviceId, state.hasLocalTrack,
                        onLyrics = { lyricsDeviceId = device.id })
                    HorizontalDivider()
                }
            }
        }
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
    GlassPanel(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f).clickable(onClickLabel = "Open remote playback", onClick = onOpen),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Artwork(track.androidArtwork(), loader, Modifier.size(44.dp))
                Column {
                    Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(device.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            RemotePlayButton(connect, device)
            TextButton(onClick = { connect.remoteCommand(device, ConnectAction.Transport.Next) }) { Text("Next") }
        }
    }
}

@Composable
private fun ConnectDeviceControls(
    connect: ConnectCoordinator, device: ConnectDevice, busyDeviceId: String?, hasLocalTrack: Boolean, onLyrics: () -> Unit
) {
    val snapshot = device.snapshot
    val track = snapshot.track
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(device.name, style = MaterialTheme.typography.titleMedium)
        Text(device.platform, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (track != null) {
            Text(track.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
            if (track.artist.isNotBlank()) Text(track.artist, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (track.durationMs > 0) RemoteSeek(connect, device, track)
            Row {
                TextButton(onClick = { connect.remoteCommand(device, ConnectAction.Transport.Previous) }) { Text("Previous") }
                RemotePlayButton(connect, device)
                TextButton(onClick = { connect.remoteCommand(device, ConnectAction.Transport.Next) }) { Text("Next") }
                if (track.toAndroidSong() != null) TextButton(onClick = onLyrics) { Text("Lyrics") }
            }
        }
        var volume by remember(device.id) { mutableStateOf<Float?>(null) }
        Text("Volume", style = MaterialTheme.typography.labelLarge)
        Slider(
            value = volume ?: snapshot.volume.toFloat(),
            onValueChange = { volume = it },
            onValueChangeFinished = {
                volume?.let { connect.remoteCommand(device, ConnectAction.Volume(it.toDouble())) }
                volume = null
            }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (track != null) Button(enabled = busyDeviceId == null, onClick = { connect.playHere(device) }) {
                Text(if (busyDeviceId == device.id) "Starting…" else "Play here")
            }
            if (hasLocalTrack) TextButton(onClick = { connect.moveTo(device) }) { Text("Play on ${device.name}") }
        }
    }
}

@Composable
private fun RemotePlayButton(connect: ConnectCoordinator, device: ConnectDevice) {
    val playing = device.snapshot.playing
    TextButton(onClick = {
        connect.remoteCommand(device, if (playing) ConnectAction.Transport.Pause else ConnectAction.Transport.Play)
    }) { Text(if (playing) "Pause" else "Play") }
}

@Composable
private fun RemoteSeek(connect: ConnectCoordinator, device: ConnectDevice, track: ConnectTrack) {
    val position = rememberConnectPosition(connect, device, 500)
    var target by remember(device.id, track.id) { mutableStateOf<Float?>(null) }
    val visible = target ?: position.toFloat()
    Slider(
        value = visible.coerceIn(0f, track.durationMs.toFloat()),
        onValueChange = { target = it },
        onValueChangeFinished = {
            target?.let { connect.remoteCommand(device, ConnectAction.Seek(track.id, it.roundToLong())) }
            target = null
        },
        valueRange = 0f..track.durationMs.toFloat()
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(connectTime(visible.roundToLong()), style = MaterialTheme.typography.labelMedium)
        Text(connectTime(track.durationMs), style = MaterialTheme.typography.labelMedium)
    }
}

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
