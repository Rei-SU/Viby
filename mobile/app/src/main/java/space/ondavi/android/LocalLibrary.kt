package space.ondavi.android

import android.content.Context
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToLong

internal data class LocalPlaylist(
    val id: String,
    val name: String,
    val songs: List<Song> = emptyList(),
    val createdAt: Long = 0,
    val updatedAt: Long = 0
)

internal data class ListeningEntry(
    val id: String,
    val song: Song,
    val playedAt: Long,
    val listenedMs: Long? = null,
    val completion: Double? = null
) {
    fun summarySeconds(): Long {
        listenedMs?.let { return (it / 1000.0).roundToLong() }
        val ratio = completion?.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
        return ((song.metadata.durationMs ?: 0) / 1000.0 * ratio).roundToLong()
    }
}

internal data class LibrarySnapshot(
    val favorites: List<Song> = emptyList(),
    val playlists: List<LocalPlaylist> = emptyList(),
    val history: List<ListeningEntry> = emptyList(),
    val albums: List<CatalogEntry> = emptyList()
)

internal data class ProfileLibrary(val accountId: UUID?, val library: LibrarySnapshot)

internal class LocalLibrary private constructor(context: Context) {
    internal val storage = LibraryStorage.open(context)
    private val lock = Mutex()
    @Volatile private var accountId: UUID? = null
    private val snapshot = MutableStateFlow<ProfileLibrary?>(null)
    val state = snapshot.asStateFlow()
    private val changedProfiles = MutableSharedFlow<UUID>(extraBufferCapacity = 1)
    val edits = changedProfiles.asSharedFlow()

    suspend fun switchAccount(next: UUID?) = withContext(Dispatchers.IO) {
        lock.withLock {
            val loaded = storage.load(next)
            accountId = next
            snapshot.value = ProfileLibrary(next, loaded)
        }
    }

    suspend fun applyAccountPull(profile: UUID, records: List<StoredAccountRecord>, revision: Long) =
        merge(profile) { storage.applyPull(profile, records, revision) }

    suspend fun reconcileAccount(
        profile: UUID,
        sent: List<StoredAccountRecord>,
        winners: Map<AccountRecordKey, StoredAccountRecord>
    ) = merge(profile) { storage.reconcileRejected(profile, sent, winners) }

    private suspend fun merge(profile: UUID, read: suspend () -> LibrarySnapshot) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (accountId != profile) throw CancellationException("Account changed")
            withContext(NonCancellable) { snapshot.value = ProfileLibrary(profile, read()) }
        }
    }

    suspend fun toggleFavorite(song: Song) = change { current ->
        val songs = current.favorites.filterNot { it.id == song.id }
        current.copy(favorites = if (songs.size == current.favorites.size) listOf(song) + songs else songs)
    }

    suspend fun setAlbumSaved(album: CatalogEntry, saved: Boolean) = change { current ->
        require(album.kind == CatalogKind.Album)
        val exists = current.albums.any { it.id == album.id }
        if (exists == saved) current else current.copy(
            albums = if (saved) listOf(album.copy(savedAt = System.currentTimeMillis())) + current.albums
            else current.albums.filterNot { it.id == album.id }
        )
    }

    suspend fun createPlaylist(name: String, songs: List<Song> = emptyList()): String {
        val now = System.currentTimeMillis()
        val playlist = LocalPlaylist(UUID.randomUUID().toString(), cleanName(name), songs.distinctBy(Song::id), now, now)
        change { it.copy(playlists = listOf(playlist) + it.playlists) }
        return playlist.id
    }

    suspend fun renamePlaylist(id: String, name: String) = editPlaylist(id) { it.copy(name = cleanName(name)) }

    suspend fun deletePlaylist(id: String) = change { current ->
        current.copy(playlists = current.playlists.filterNot { it.id == id })
    }

    suspend fun addToPlaylist(id: String, songs: List<Song>) = editPlaylist(id) {
        it.copy(songs = (it.songs + songs).distinctBy(Song::id))
    }

    suspend fun removeFromPlaylist(id: String, songId: String) = editPlaylist(id) {
        it.copy(songs = it.songs.filterNot { song -> song.id == songId })
    }

    suspend fun moveInPlaylist(id: String, songId: String, offset: Int) = editPlaylist(id) {
        val from = it.songs.indexOfFirst { song -> song.id == songId }
        val to = from + offset
        if (from < 0 || to !in it.songs.indices) return@editPlaylist it
        val songs = it.songs.toMutableList()
        songs.add(to, songs.removeAt(from))
        it.copy(songs = songs)
    }

    suspend fun recordListen(entry: ListeningEntry, owner: UUID?) = change(owner) { current ->
        val previous = current.history.firstOrNull { it.id == entry.id }
        when {
            previous == null -> current.copy(history = (listOf(entry) + current.history)
                .sortedByDescending(ListeningEntry::playedAt).take(5_000))
            (previous.listenedMs ?: 0L) >= (entry.listenedMs ?: 0L) -> current
            else -> current.copy(history = current.history.map { if (it.id == entry.id) entry else it })
        }
    }

    private suspend fun editPlaylist(id: String, update: (LocalPlaylist) -> LocalPlaylist) = change { current ->
        current.copy(playlists = current.playlists.map { playlist ->
            if (playlist.id != id) playlist else {
                val edited = update(playlist)
                if (edited == playlist) playlist else edited.copy(updatedAt = System.currentTimeMillis())
            }
        })
    }

    private suspend fun change(owner: UUID? = accountId, update: (LibrarySnapshot) -> LibrarySnapshot) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (accountId != owner) throw CancellationException("Account changed")
                val current = readIfNeeded()
                val next = update(current)
                if (next != current) {
                    withContext(NonCancellable) {
                        storage.save(current, next, owner)
                        snapshot.value = ProfileLibrary(owner, next)
                        owner?.let(changedProfiles::tryEmit)
                    }
                }
            }
        }

    private suspend fun readIfNeeded(): LibrarySnapshot {
        snapshot.value?.let { return it.library }
        val current = storage.load(accountId)
        snapshot.value = ProfileLibrary(accountId, current)
        return current
    }

    companion object {
        @Volatile private var instance: LocalLibrary? = null

        fun get(context: Context): LocalLibrary = instance ?: synchronized(this) {
            instance ?: LocalLibrary(context.applicationContext).also { instance = it }
        }
    }
}

private fun cleanName(name: String): String = name.trim().take(80).also { require(it.isNotEmpty()) }

internal fun CatalogEntry.savedAlbumJson(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("subtitle", subtitle)
    .put("artwork", artwork?.toString()).put("params", params).put("savedAt", savedAt)
    .put("metadata", trackMetadata.json())

internal fun LocalPlaylist.json(): JSONObject = JSONObject().put("id", id).put("name", name)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)

internal fun ListeningEntry.json(): JSONObject = JSONObject()
    .put("id", id).put("playedAt", playedAt).put("song", song.json()).put("listenedMs", listenedMs)
    .put("completion", completion)

internal fun decodeLibrary(json: JSONObject): LibrarySnapshot = LibrarySnapshot(
    favorites = json.objects("favorites").mapNotNull(JSONObject::song).distinctBy(Song::id),
    albums = json.objects("albums").mapNotNull {
        val id = it.optString("id")
        val title = it.optString("title")
        if (id.isBlank() || title.isBlank()) null else CatalogEntry(
            id, CatalogKind.Album, title, it.optString("subtitle"),
            it.optString("artwork").toUri().takeIf { uri -> uri.scheme == "https" },
            it.optString("params").takeIf(String::isNotBlank),
            it.optJSONObject("metadata").trackMetadata(),
            savedAt = it.optLong("savedAt").takeIf { stamp -> stamp > 0 }
        )
    }.distinctBy(CatalogEntry::id),
    playlists = json.objects("playlists").mapNotNull {
        val id = it.optString("id")
        val name = it.optString("name")
        if (id.isBlank() || name.isBlank()) null else LocalPlaylist(
            id, name, it.objects("songs").mapNotNull(JSONObject::song).distinctBy(Song::id),
            it.optLong("createdAt").coerceAtLeast(0), it.optLong("updatedAt").coerceAtLeast(0)
        )
    }.distinctBy(LocalPlaylist::id),
    history = json.objects("history").mapNotNull(JSONObject::listeningEntry).take(5_000)
)

internal fun JSONObject.listeningEntry(): ListeningEntry? {
    val song = optJSONObject("song")?.song() ?: return null
    val id = optString("id")
    val playedAt = optLong("playedAt")
    if (id.isBlank() || playedAt <= 0) return null
    return ListeningEntry(
        id, song, playedAt, optLong("listenedMs", -1).takeIf { it >= 0 },
        optDouble("completion").takeIf(Double::isFinite)?.coerceIn(0.0, 1.0)
    )
}

private fun JSONObject.objects(key: String): List<JSONObject> {
    val values = optJSONArray(key) ?: return emptyList()
    return (0 until values.length()).mapNotNull(values::optJSONObject)
}

internal fun Song.json(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("artist", artist)
    .put("artwork", artwork?.toString()).put("mimeType", mimeType).put("metadata", metadata.json())

internal fun JSONObject.song(): Song? {
    val id = optString("id")
    if (!catalogSongId.matches(id) && id.toUri().scheme != "content") return null
    return Song(
        id, optString("title").ifBlank { "Audio" }, optString("artist"),
        optString("artwork").toUri().takeIf { it.scheme == "https" },
        optString("mimeType").takeIf(String::isNotBlank),
        optJSONObject("metadata").trackMetadata()
    )
}

internal fun TrackMetadata.json(): JSONObject? {
    if (album == null && artists.isEmpty() && durationMs == null && recordingKind == null) return null
    return JSONObject().put("album", album?.json())
        .put("artists", JSONArray(artists.map(CatalogLink::json))).put("durationMs", durationMs)
        .put("recordingKind", recordingKind?.name)
}

internal fun JSONObject?.trackMetadata(): TrackMetadata = if (this == null) TrackMetadata() else TrackMetadata(
    optJSONObject("album")?.catalogLink(allowNameOnly = true),
    objects("artists").mapNotNull { it.catalogLink(allowNameOnly = true) },
    optLong("durationMs").takeIf { it > 0 },
    RecordingKind.entries.firstOrNull { it.name == optString("recordingKind") }
)

private fun CatalogLink.json() = JSONObject().put("id", id).put("title", title)

private fun JSONObject.catalogLink(allowNameOnly: Boolean = false): CatalogLink? {
    val id = optString("id")
    val title = optString("title")
    return if ((!allowNameOnly && id.isBlank()) || title.isBlank()) null else CatalogLink(id, title)
}
