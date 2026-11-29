package space.ondavi.android

import org.json.JSONObject

internal fun projectAccountLibrary(
    records: List<StoredAccountRecord>,
    previous: LibrarySnapshot
): LibrarySnapshot {
    val rows = records.sortedWith(compareByDescending<StoredAccountRecord> { it.updatedAt }.thenBy { it.recordId })
        .groupBy(StoredAccountRecord::kind)
    val oldPlaylists = previous.playlists.associateBy(LocalPlaylist::id)
    val oldPlays = previous.history.associateBy(ListeningEntry::accountHistoryKey)
    val playlistItems = rows[AccountRecordKind.PlaylistTrack].orEmpty().mapNotNull { record ->
        val entry = record.body() ?: return@mapNotNull null
        val playlistId = entry.optString("playlistId")
        val song = entry.optJSONObject("track")?.accountSong() ?: return@mapNotNull null
        val position = entry.optDouble("position")
        if (playlistId.isBlank() || record.recordId != "$playlistId:${song.id}" || !position.isFinite()) {
            return@mapNotNull null
        }
        PlaylistSong(playlistId, song, position)
    }.groupBy(PlaylistSong::playlistId)
    val playlists = rows[AccountRecordKind.Playlist].orEmpty().mapNotNull { record ->
        val entry = record.body() ?: return@mapNotNull null
        val name = entry.optString("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
        if (entry.optString("id") != record.recordId) return@mapNotNull null
        val old = oldPlaylists[record.recordId]
        val synced = playlistItems[record.recordId].orEmpty()
            .sortedWith(compareBy<PlaylistSong> { it.position }.thenBy { it.song.id }).map(PlaylistSong::song)
        val songs = synced.toMutableList()
        old?.songs?.forEachIndexed { index, song ->
            if (song.isLocal) songs.add(index.coerceAtMost(songs.size), song)
        }
        LocalPlaylist(
            record.recordId, name, songs,
            entry.optLong("createdAt").takeIf { it > 0 } ?: old?.createdAt ?: 0,
            entry.optLong("updatedAt").takeIf { it > 0 } ?: old?.updatedAt ?: 0
        )
    }
    val history = rows[AccountRecordKind.History].orEmpty().mapNotNull { record ->
        record.body()?.accountHistory(record.recordId, oldPlays[record.recordId]?.id ?: record.recordId)
    }
    return LibrarySnapshot(
        favorites = rows[AccountRecordKind.Favorite].orEmpty().mapNotNull { record ->
            record.body()?.takeIf { it.optString("id") == record.recordId }?.accountSong()
        } + previous.favorites.filter(Song::isLocal),
        playlists = playlists,
        albums = rows[AccountRecordKind.Album].orEmpty().mapNotNull { it.body()?.accountAlbum(it.recordId) },
        history = (history + previous.history.filter { it.song.isLocal })
            .sortedByDescending(ListeningEntry::playedAt).take(5_000)
    )
}

private data class PlaylistSong(val playlistId: String, val song: Song, val position: Double)

private fun StoredAccountRecord.body(): JSONObject? =
    payload?.let { runCatching { JSONObject(it) }.getOrNull() }
