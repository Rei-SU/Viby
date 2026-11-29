package space.ondavi.android

import android.net.Uri

internal data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val artwork: Uri? = null,
    val mimeType: String? = null,
    val metadata: TrackMetadata = TrackMetadata()
) {
    val isLocal: Boolean get() = id.startsWith("content://")
}

internal enum class AudioQuality { Best, DataSaver }

internal val catalogSongId = Regex("[A-Za-z0-9_-]{11}")

internal data class CatalogLink(val id: String, val title: String) {
    fun entry(kind: CatalogKind) = CatalogEntry(id, kind, title)
}

internal enum class RecordingKind { Audio, MusicVideo, Upload }

internal data class TrackMetadata(
    val album: CatalogLink? = null,
    val artists: List<CatalogLink> = emptyList(),
    val durationMs: Long? = null,
    val recordingKind: RecordingKind? = null
) {
    fun withFallback(fallback: TrackMetadata) = TrackMetadata(
        album ?: fallback.album, artists.ifEmpty { fallback.artists }, durationMs ?: fallback.durationMs,
        recordingKind ?: fallback.recordingKind
    )
}

internal enum class CatalogKind(val label: String) {
    Song("Songs"), Album("Albums"), Artist("Artists"), Playlist("Playlists"), Discography("Releases"),
    Mood("Moods and genres"), TrackRelease("Release")
}

internal data class CatalogEntry(
    val id: String,
    val kind: CatalogKind,
    val title: String,
    val subtitle: String = "",
    val artwork: Uri? = null,
    val params: String? = null,
    val trackMetadata: TrackMetadata = TrackMetadata(),
    val focusedTrackId: String? = null,
    val savedAt: Long? = null
) {
    fun song() = Song(id, title, subtitle, artwork, metadata = trackMetadata)
}

internal fun Song.catalogEntry() = CatalogEntry(id, CatalogKind.Song, title, artist, artwork, trackMetadata = metadata)

internal data class TrackDetails(val song: Song, val related: List<Song> = emptyList())

internal data class ReleaseShelf(
    val title: String,
    val releases: List<CatalogEntry>,
    val more: CatalogEntry? = null
)

private val releaseYear = Regex("\\b(?:19|20)\\d{2}\\b")

internal fun List<ReleaseShelf>.discographyReleases(): List<CatalogEntry> =
    flatMap(ReleaseShelf::releases).distinctBy(CatalogEntry::id).sortedByDescending { entry ->
        releaseYear.findAll(entry.subtitle).lastOrNull()?.value?.toIntOrNull() ?: 0
    }

internal data class DiscoveryShelf(val title: String, val entries: List<CatalogEntry>)

internal data class DiscoveryHome(
    val shelves: List<DiscoveryShelf> = emptyList(),
    val moods: List<CatalogEntry> = emptyList()
)

internal data class CatalogPage(
    val entry: CatalogEntry,
    val songs: List<Song> = emptyList(),
    val shelves: List<ReleaseShelf> = emptyList(),
    val artists: List<CatalogLink> = emptyList(),
    val discoveryShelves: List<DiscoveryShelf> = emptyList()
)

internal interface MusicSource {
    suspend fun search(query: String, kind: CatalogKind): List<CatalogEntry>
    suspend fun browse(entry: CatalogEntry): CatalogPage
    suspend fun trackDetails(song: Song): TrackDetails
    suspend fun radio(songId: String): List<Song>
    suspend fun discovery(): DiscoveryHome
    suspend fun resolve(id: String, quality: AudioQuality): Uri
}

internal class MusicSourceException(message: String) : Exception(message)
