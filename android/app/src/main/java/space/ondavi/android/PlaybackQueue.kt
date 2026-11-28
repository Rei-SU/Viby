package space.ondavi.android

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.SessionCommand
import org.json.JSONObject
import java.util.UUID
import kotlin.random.Random

internal val ENQUEUE = SessionCommand("space.ondavi.android.enqueue", Bundle.EMPTY)
internal val RADIO_NEXT = SessionCommand("space.ondavi.android.radioNext", Bundle.EMPTY)
internal val MOVE_QUEUE_ITEM = SessionCommand("space.ondavi.android.moveQueueItem", Bundle.EMPTY)
internal val CLEAR_UPCOMING = SessionCommand("space.ondavi.android.clearUpcoming", Bundle.EMPTY)
internal const val ITEMS_KEY = "items"
internal const val PLAY_NEXT_KEY = "playNext"
internal const val FROM_ITEM_KEY = "fromItem"
internal const val TO_ITEM_KEY = "toItem"
internal const val ARTIST_QUEUE_PREFERENCES = "artist_queue"
private const val LIBRARY_ID_KEY = "ondavi.libraryId"
private const val LIBRARY_MIME_KEY = "ondavi.libraryMime"
private const val LIBRARY_METADATA_KEY = "ondavi.trackMetadata"
private const val ARTIST_QUEUE_KEY = "ondavi.artistQueue"
private const val ARTIST_ID_KEY = "ondavi.artistId"
private const val ARTIST_NAME_KEY = "ondavi.artistName"

internal data class ArtistQueue(val id: String, val artist: CatalogLink)

internal fun MediaItem.artistQueue(): ArtistQueue? {
    val extras = mediaMetadata.extras ?: return null
    val id = extras.getString(ARTIST_QUEUE_KEY) ?: return null
    val artistId = extras.getString(ARTIST_ID_KEY) ?: return null
    val name = extras.getString(ARTIST_NAME_KEY) ?: return null
    return ArtistQueue(id, CatalogLink(artistId, name))
}

internal fun queueItem(
    uri: Uri,
    title: String,
    artist: String? = null,
    artwork: Uri? = null,
    mimeType: String? = null,
    id: String = UUID.randomUUID().toString(),
    trackMetadata: TrackMetadata = TrackMetadata(),
    artistQueue: ArtistQueue? = null
): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(uri)
    .setMimeType(mimeType)
    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).setArtworkUri(artwork)
        .setExtras(Bundle().apply {
            val libraryId = if (isSongUri(uri)) uri.lastPathSegment else uri.toString()
            putString(LIBRARY_ID_KEY, libraryId)
            putString(LIBRARY_MIME_KEY, mimeType)
            trackMetadata.json()?.let { putString(LIBRARY_METADATA_KEY, it.toString()) }
            if (artistQueue != null) {
                putString(ARTIST_QUEUE_KEY, artistQueue.id)
                putString(ARTIST_ID_KEY, artistQueue.artist.id)
                putString(ARTIST_NAME_KEY, artistQueue.artist.title)
            }
        }).build())
    .build()

internal fun Song.queueItem(quality: AudioQuality, artistQueue: ArtistQueue? = null): MediaItem =
    queueItem(
        if (isLocal) Uri.parse(id) else songUri(this, quality),
        title, artist, artwork, mimeType, trackMetadata = metadata, artistQueue = artistQueue
    )

internal fun MediaItem.librarySong(): Song? {
    val metadata = mediaMetadata
    val id = metadata.extras?.getString(LIBRARY_ID_KEY) ?: return null
    return Song(
        id = id,
        title = metadata.title?.toString().orEmpty().ifBlank { "Audio" },
        artist = metadata.artist?.toString().orEmpty(),
        artwork = metadata.artworkUri,
        mimeType = metadata.extras?.getString(LIBRARY_MIME_KEY),
        metadata = metadata.extras?.getString(LIBRARY_METADATA_KEY)?.let {
            runCatching { JSONObject(it).trackMetadata() }.getOrNull()
        } ?: TrackMetadata()
    )
}

@OptIn(UnstableApi::class)
internal fun Player.queueIndices(): List<Int> {
    if (!shuffleModeEnabled) return (0 until mediaItemCount).toList()
    val timeline = currentTimeline
    val indices = buildList {
        var index = timeline.getFirstWindowIndex(true)
        while (index != C.INDEX_UNSET && size < timeline.windowCount) {
            add(index)
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true)
        }
    }
    return indices.takeIf { it.size == mediaItemCount } ?: (0 until mediaItemCount).toList()
}

@OptIn(UnstableApi::class)
internal fun ExoPlayer.insertIntoQueue(items: List<MediaItem>, playNext: Boolean) {
    val count = mediaItemCount
    val current = currentMediaItemIndex.coerceAtMost(count - 1)
    val index = if (playNext) current + 1 else count
    val order = if (shuffleModeEnabled) queueIndices() else null
    addMediaItems(index, items)
    if (order != null) {
        val shuffledInsertion = if (playNext) order.indexOf(current) + 1 else order.size
        val updated = order.map { if (it >= index) it + items.size else it }.toMutableList()
        updated.addAll(shuffledInsertion, (index until index + items.size).toList())
        setQueueOrder(updated)
    }
}

@OptIn(UnstableApi::class)
internal fun ExoPlayer.setQueueOrder(order: List<Int>) {
    setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), Random.nextLong()))
}

@OptIn(UnstableApi::class)
internal fun ExoPlayer.moveQueuedItem(fromId: String, toId: String): Boolean {
    val order = queueIndices()
    val from = order.indexOfFirst { getMediaItemAt(it).mediaId == fromId }
    val to = order.indexOfFirst { getMediaItemAt(it).mediaId == toId }
    if (from < 0 || to < 0) return false
    if (from == to) return true
    if (shuffleModeEnabled) {
        val moved = order.toMutableList()
        val item = moved.removeAt(from)
        moved.add(to, item)
        setQueueOrder(moved)
    } else {
        moveMediaItem(from, to)
    }
    return true
}

@OptIn(UnstableApi::class)
internal fun ExoPlayer.clearUpcoming() {
    val order = queueIndices()
    val current = order.indexOf(currentMediaItemIndex)
    if (current < 0) return
    val remove = order.drop(current + 1).toSet()
    // Remove physical ranges last to first so queued indices stay valid in shuffle mode.
    var end = mediaItemCount
    while (end > 0) {
        if (end - 1 !in remove) {
            end--
            continue
        }
        var start = end - 1
        while (start - 1 in remove) start--
        removeMediaItems(start, end)
        end = start
    }
}
