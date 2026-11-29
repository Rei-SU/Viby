package space.ondavi.android

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
internal class PlaybackMediaSource(
    private val upstream: DataSource.Factory,
    private val stream: StreamCache,
    private val downloads: DataSource.Factory,
    private val hasDownload: (Uri) -> Boolean,
    private val refreshStream: (Uri) -> Unit,
    private val alternatives: (Uri) -> List<Uri> = { emptyList() }
) : DataSource.Factory {
    private val cached = stream.factory(upstream)
    @Volatile private var bypassedUri: Uri? = null

    private fun candidates(uri: Uri): List<Uri> = listOf(uri) + alternatives(uri)

    fun hasComplete(uri: Uri): Boolean =
        bypassedUri != uri && candidates(uri).any { hasDownload(it) || stream.isComplete(it) }

    fun hasCachedBytes(uri: Uri): Boolean = candidates(uri).any { hasDownload(it) || stream.hasData(it) }

    override fun createDataSource(): DataSource = object : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var source: DataSource? = null
        private var cachedUri: Uri? = null
        private var playbackUri: Uri? = null
        private var selectedRecording: Pair<Uri, Uri>? = null

        override fun addTransferListener(listener: TransferListener) {
            if (listener !in listeners) listeners.add(listener)
            source?.addTransferListener(listener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            var chosenUri = uri
            var factory = upstream
            if (isSongUri(uri) && bypassedUri != uri) {
                // Keep the same recording through range requests and seeks in this media period.
                val previous = selectedRecording?.takeIf { it.first == uri }?.second
                val candidates = if (previous == null) candidates(uri) else listOf(previous)
                chosenUri = previous ?: uri
                val downloadUri = candidates.firstOrNull(hasDownload)
                if (downloadUri != null) {
                    chosenUri = downloadUri
                    factory = downloads
                } else {
                    val streamUri = candidates.firstOrNull(stream::isComplete) ?: chosenUri
                    if (stream.beginRead(streamUri)) {
                        chosenUri = streamUri
                        cachedUri = streamUri
                        factory = cached
                    }
                }
                selectedRecording = uri to chosenUri
            }
            playbackUri = uri.takeIf { chosenUri != uri }
            val selected = factory.createDataSource()
            source = selected
            listeners.forEach(selected::addTransferListener)
            val request = if (chosenUri == uri) dataSpec else dataSpec.buildUpon().setUri(chosenUri).setKey(null).build()
            return selected.open(request)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            checkNotNull(source).read(buffer, offset, length)

        override fun getUri(): Uri? = playbackUri ?: source?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = source?.responseHeaders.orEmpty()

        override fun close() {
            val selected = source
            source = null
            playbackUri = null
            try {
                selected?.close()
            } finally {
                val uri = cachedUri
                cachedUri = null
                if (uri != null) stream.finishRead(uri)
            }
        }
    }

    fun beginRecovery(uri: Uri): Boolean {
        if (bypassedUri == uri) return false
        bypassedUri = uri
        return true
    }

    fun discardStream(uri: Uri) {
        for (candidate in candidates(uri)) {
            runCatching { stream.remove(candidate) }.onFailure {
                Log.w("OndaviPlayback", "Could not discard cached audio.", it)
            }
            refreshStream(candidate)
        }
    }

    fun resetRecovery() {
        bypassedUri = null
    }
}

@OptIn(UnstableApi::class)
internal fun ExoPlayer.recoverCachedPlayback(
    scope: CoroutineScope,
    media: PlaybackMediaSource,
    offline: () -> Boolean
) {
    addListener(object : Player.Listener {
        private var generation = 0

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            generation++
            media.resetRecovery()
        }

        override fun onPlayerError(error: PlaybackException) {
            val uri = currentMediaItem?.localConfiguration?.uri ?: return
            if (!isSongUri(uri) || offline()) return
            val failedGeneration = generation
            scope.launch {
                val cachedFailure = withContext(Dispatchers.IO) { media.hasCachedBytes(uri) }
                if (!cachedFailure || generation != failedGeneration || playerError !== error ||
                    offline() || !media.beginRecovery(uri)) return@launch
                withContext(Dispatchers.IO) { media.discardStream(uri) }
                if (generation == failedGeneration && playerError === error && !offline()) prepare()
            }
        }
    })
}

@OptIn(UnstableApi::class)
internal fun ExoPlayer.prefetchNextStream(
    scope: CoroutineScope,
    network: NetworkMode,
    media: PlaybackMediaSource,
    upstream: PlaybackSource
) {
    val candidate = MutableStateFlow<Uri?>(null)
    addListener(object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val next = player.currentMediaItemIndex + 1
            candidate.value = if (player.isPlaying && !player.shuffleModeEnabled &&
                player.repeatMode != Player.REPEAT_MODE_ONE && next < player.mediaItemCount
            ) {
                val current = player.currentMediaItem?.localConfiguration?.uri
                player.getMediaItemAt(next).localConfiguration?.uri?.takeIf { it != current && isSongUri(it) }
            } else null
        }
    })
    scope.launch {
        combine(candidate, network.state) { uri, connection ->
            uri.takeIf { !connection.offline && connection.unmetered }
        }.distinctUntilChanged().collectLatest { uri ->
            if (uri == null) return@collectLatest
            delay(1_500)
            if (withContext(Dispatchers.IO) { media.hasComplete(uri) }) return@collectLatest
            try {
                upstream.prefetch(uri)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // A warm-up failure leaves the normal playback attempt available.
            }
        }
    }
}
