package space.ondavi.android

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
internal class RadioAutoplay(
    private val player: ExoPlayer,
    private val source: MusicSource,
    private val preferences: PlaybackPreferences,
    private val network: NetworkMode,
    context: Context
) : Player.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val artistProgress = context.getSharedPreferences(ARTIST_QUEUE_PREFERENCES, Context.MODE_PRIVATE)
    private var pending: Job? = null
    private var seedOccurrence: String? = null
    private var attemptedOccurrence: String? = null
    private var nextRequested = false
    private var artistReleases: Pair<String, List<CatalogEntry>>? = null

    init {
        player.addListener(this)
        scope.launch {
            network.state.collect {
                if (it.offline) {
                    cancelPending()
                    attemptedOccurrence = null
                } else if (player.playbackState == Player.STATE_ENDED) extend()
            }
        }
        scope.launch {
            preferences.state.collect {
                if (!it.autoplay && artistQueue() == null) cancelPending()
                else if (player.playbackState == Player.STATE_ENDED) extend()
            }
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val occurrence = player.currentMediaItem?.mediaId
        if (seedOccurrence != null && occurrence != seedOccurrence) cancelPending()
        if (player.hasNextMediaItem() || player.repeatMode != Player.REPEAT_MODE_OFF || !player.playWhenReady) {
            cancelPending()
        }
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) attemptedOccurrence = null
        if (player.playbackState == Player.STATE_ENDED ||
            (player.isPlaying && artistQueue() != null)
        ) extend()
    }

    fun next(): Boolean = extend(manual = true)

    fun finishArtistQueue() {
        artistQueue()?.let { saveArtistProgress(it, -1) }
        cancelPending()
    }

    private fun extend(manual: Boolean = false): Boolean {
        if (network.state.value.offline) return false
        val current = player.currentMediaItem ?: return false
        if (player.hasNextMediaItem() ||
            player.repeatMode != Player.REPEAT_MODE_OFF || (!manual && !player.playWhenReady)
        ) return false
        val artist = artistQueue()
        val ended = player.playbackState == Player.STATE_ENDED
        val seed = current.librarySong()?.takeIf { catalogSongId.matches(it.id) }
        if (artist == null && ((!manual && !ended) || !preferences.state.value.autoplay || seed == null)) return false
        if (manual) nextRequested = true
        if (pending?.isActive == true) return true
        if (!manual && attemptedOccurrence == current.mediaId) return false
        attemptedOccurrence = current.mediaId
        seedOccurrence = current.mediaId
        val qualityName = current.localConfiguration?.uri?.getQueryParameter("quality")
        val quality = AudioQuality.entries.find { it.name == qualityName } ?: preferences.state.value.quality
        pending = scope.launch {
            try {
                val queued = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).librarySong() }
                val artistBatch = artist?.let { loadArtistBatch(it, queued) }
                val next = if (artistBatch != null) {
                    artistBatch.songs
                } else if (preferences.state.value.autoplay && seed != null &&
                    (nextRequested || player.playbackState == Player.STATE_ENDED)
                ) {
                    val ids = queued.mapTo(mutableSetOf(), Song::id)
                    source.radio(seed.id).filter { ids.add(it.id) }.take(20)
                } else {
                    // A later end event may still request radio after the artist's last release.
                    if (artist != null && player.currentMediaItem?.mediaId == current.mediaId) attemptedOccurrence = null
                    emptyList()
                }
                if (player.currentMediaItem?.mediaId != current.mediaId || player.hasNextMediaItem() ||
                    network.state.value.offline ||
                    player.repeatMode != Player.REPEAT_MODE_OFF ||
                    (!nextRequested && !player.playWhenReady)
                ) return@launch
                val advance = nextRequested || player.playbackState == Player.STATE_ENDED
                if (artistBatch == null && !preferences.state.value.autoplay) return@launch
                if (next.isEmpty()) return@launch
                if (artistBatch != null && artist != null) saveArtistProgress(artist, artistBatch.nextRelease)
                player.insertIntoQueue(next.map { it.queueItem(quality, artist.takeIf { artistBatch != null }) }, playNext = false)
                if (advance) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("OndaviPlayback", "Couldn’t extend the playback queue", error)
            } finally {
                if (pending == currentCoroutineContext()[Job]) nextRequested = false
            }
        }
        return true
    }

    private fun cancelPending() {
        pending?.cancel()
        pending = null
        seedOccurrence = null
        nextRequested = false
    }

    private fun artistQueue(): ArtistQueue? = (0 until player.mediaItemCount)
        .firstNotNullOfOrNull { player.getMediaItemAt(it).artistQueue() }
        ?.takeUnless { artistProgress.getInt(it.id, 0) == -1 }

    private data class ArtistBatch(val songs: List<Song>, val nextRelease: Int)

    private suspend fun loadArtistBatch(queue: ArtistQueue, queued: List<Song>): ArtistBatch? {
        val releases = artistReleases?.takeIf { it.first == queue.id }?.second ?: source
            .browse(queue.artist.entry(CatalogKind.Discography)).shelves.discographyReleases()
            .also { artistReleases = queue.id to it }
        val seenIds = queued.mapTo(mutableSetOf(), Song::id)
        val seenTitles = queued.groupBy { it.title.recordingKey() }.mapValues { (_, songs) ->
            songs.map { it.metadata.durationMs }.toMutableList()
        }.toMutableMap()
        var index = artistProgress.getInt(queue.id, 0).coerceAtLeast(0)
        var failures = 0
        val batch = mutableListOf<Song>()
        while (index < releases.size && batch.size < 5 && failures < 3) {
            val songs = try {
                source.browse(releases[index++]).songs
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                failures++
                continue
            }
            failures = 0
            for (song in songs) {
                if (!seenIds.add(song.id)) continue
                val durations = seenTitles.getOrPut(song.title.recordingKey()) { mutableListOf() }
                val duration = song.metadata.durationMs
                if (durations.any { it == null || duration == null || kotlin.math.abs(it - duration) <= 3_000 }) continue
                durations.add(duration)
                batch.add(song.copy(
                    artist = song.artist.ifBlank { queue.artist.title },
                    metadata = song.metadata.withFallback(TrackMetadata(artists = listOf(queue.artist)))
                ))
            }
        }
        val nextRelease = if (index < releases.size) index else -1
        if (batch.isNotEmpty()) return ArtistBatch(batch, nextRelease)
        if (failures >= 3) throw MusicSourceException("Couldn’t load more artist releases.")
        saveArtistProgress(queue, -1)
        return null
    }

    private fun saveArtistProgress(queue: ArtistQueue, index: Int) {
        artistProgress.edit {
            clear()
            putInt(queue.id, index)
        }
    }

    private fun String.recordingKey(): String = trim().lowercase()

    fun close() {
        player.removeListener(this)
        scope.cancel()
    }
}
