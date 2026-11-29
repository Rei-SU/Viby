package space.ondavi.android

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun accountExportPayload(
    accountId: UUID,
    email: String,
    library: LibrarySnapshot,
    records: Map<AccountRecordKey, StoredAccountRecord>,
    settings: Map<AccountSetting, Any>
): JSONObject {
    fun published(kind: AccountRecordKind, id: String): JSONObject? =
        records[AccountRecordKey(kind, id)]?.payload?.let(::JSONObject)

    val favorites = library.favorites.map { song ->
        published(AccountRecordKind.Favorite, song.id) ?: song.accountTrack()
    }
    val playlists = library.playlists.map { playlist ->
        val metadata = published(AccountRecordKind.Playlist, playlist.id) ?: playlist.json()
        val tracks = playlist.songs.mapIndexed { index, song ->
            val stored = published(AccountRecordKind.PlaylistTrack, "${playlist.id}:${song.id}")
            val track = stored?.optJSONObject("track") ?: song.accountTrack()
            track.put("playlistPosition", stored?.opt("position") ?: index)
        }
        metadata.put("tracks", JSONArray(tracks))
    }
    val albums = library.albums.map { album ->
        published(AccountRecordKind.Album, album.id) ?: JSONObject().put("id", album.id).put("title", album.title)
            .put("artist", album.trackMetadata.artists.firstOrNull()?.title ?: album.subtitle)
            .put("thumbnail", album.artwork?.toString()).put("savedAt", album.savedAt)
    }
    val history = library.history.map { play ->
        published(AccountRecordKind.History, play.accountHistoryKey()) ?: play.accountHistory()
    }
    return JSONObject()
        .put("exportedAt", System.currentTimeMillis())
        .put("account", JSONObject().put("email", email).put("userId", accountId.toString()))
        .put("library", JSONObject().put("favorites", JSONArray(favorites)).put("playlists", JSONArray(playlists))
            .put("albums", JSONArray(albums)).put("history", JSONArray(history)))
        .put("settings", JSONObject(settings.mapKeys { it.key.wireName }))
}
