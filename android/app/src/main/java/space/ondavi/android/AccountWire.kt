package space.ondavi.android

import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

internal enum class AccountRecordKind(val wireName: String) {
    Favorite("favorite"), Playlist("playlist"), PlaylistTrack("playlist_track"),
    Album("album"), History("history"), Setting("setting")
}

internal data class AccountRecordKey(val kind: AccountRecordKind, val id: String)
internal data class AccountDraft(val key: AccountRecordKey, val payload: JSONObject?)

internal fun LibraryItem.syncDraft(removed: Boolean): AccountDraft? {
    val value = if (removed) null else JSONObject(payload)
    val draft = when (kind) {
        LibraryItemKind.Favorite -> {
            if (!catalogSongId.matches(id)) return null
            val song = value?.song()
            AccountDraft(AccountRecordKey(AccountRecordKind.Favorite, id), song?.accountTrack())
        }
        LibraryItemKind.Playlist -> {
            val time = value?.optLong("createdAt")?.takeIf { it > 0 }
            val updated = value?.optLong("updatedAt")?.takeIf { it > 0 }
            val metadata = value?.let {
                JSONObject().put("id", id).put("name", it.getString("name"))
                    .put("createdAt", time).put("updatedAt", updated)
            }
            AccountDraft(AccountRecordKey(AccountRecordKind.Playlist, id), metadata)
        }
        LibraryItemKind.PlaylistTrack -> {
            if (!catalogSongId.matches(id)) return null
            val item = value?.song()?.let { song ->
                JSONObject().put("playlistId", parentId).put("track", song.accountTrack()).put("position", position)
            }
            AccountDraft(AccountRecordKey(AccountRecordKind.PlaylistTrack, "$parentId:$id"), item)
        }
        LibraryItemKind.Album -> {
            val album = value?.let {
                val credit = it.optJSONObject("metadata").trackMetadata().artists.firstOrNull()
                val caption = it.optString("subtitle").split('·', '•').map(String::trim)
                val type = caption.firstOrNull { part -> albumKinds.any { it.equals(part, ignoreCase = true) } }
                val year = caption.firstOrNull(albumYear::matches)
                JSONObject().put("id", id).put("title", it.getString("title"))
                    .put("artist", credit?.title ?: caption.firstOrNull { part ->
                        part.isNotBlank() && part != type && part != year
                    })
                    .put("artistId", credit?.id?.takeIf(String::isNotBlank))
                    .put("thumbnail", it.optString("artwork").takeIf(String::isNotBlank))
                    .put("releaseType", type).put("year", year)
                    .put("savedAt", it.optLong("savedAt").takeIf { time -> time > 0 })
            }
            AccountDraft(AccountRecordKey(AccountRecordKind.Album, id), album)
        }
        LibraryItemKind.History -> {
            // A history row leaves the local store when it ages out of the capped list.
            if (value == null) return null
            val entry = value.listeningEntry() ?: return null
            if (!catalogSongId.matches(entry.song.id)) return null
            AccountDraft(AccountRecordKey(AccountRecordKind.History, entry.accountHistoryKey()), entry.accountHistory())
        }
    }
    return draft.takeIf { removed || it.payload != null }
}

private val albumKinds = listOf("Album", "EP", "Single", "Compilation", "Audiobook")
private val albumYear = Regex("^(19|20)\\d{2}$")

internal fun Song.accountTrack(): JSONObject = JSONObject()
    .put("id", id)
    .put("title", title)
    .put("artist", artist)
    .put("artistId", metadata.artists.firstOrNull()?.id?.takeIf(String::isNotBlank))
    .put("artistParts", metadata.artists.takeIf(List<CatalogLink>::isNotEmpty)?.let { credits ->
        JSONArray(buildList {
            credits.forEachIndexed { index, credit ->
                if (index > 0) add(JSONObject().put("text", ", "))
                add(JSONObject().put("text", credit.title).put("entity", "artist")
                    .put("artistId", credit.id.takeIf(String::isNotBlank)))
            }
        })
    })
    .put("album", metadata.album?.title)
    .put("albumId", metadata.album?.id?.takeIf(String::isNotBlank))
    .put("thumbnail", artwork?.toString())
    .put("durationSec", (metadata.durationMs ?: 0L) / 1000.0)
    .put("videoType", when (metadata.recordingKind) {
        RecordingKind.Audio -> "audio"
        RecordingKind.MusicVideo -> "video"
        RecordingKind.Upload -> "ugc"
        null -> null
    })

internal fun ListeningEntry.accountHistory(): JSONObject {
    val duration = song.metadata.durationMs
    val progress = completion ?: if (duration != null && duration > 0) {
        ((listenedMs ?: 0L).toDouble() / duration).coerceIn(0.0, 1.0)
    } else 0.0
    return song.accountTrack().apply {
        remove("id")
        remove("videoType")
        put("trackId", song.id)
        put("playedAt", playedAt)
        put("completion", progress)
        put("listenedMs", listenedMs)
    }
}

internal fun JSONObject.accountSong(id: String = optString("id")): Song? {
    if (!catalogSongId.matches(id)) return null
    val title = optString("title").takeIf(String::isNotBlank) ?: return null
    val parts = optJSONArray("artistParts")
    val credits = if (parts == null) emptyList() else buildList {
        for (index in 0 until parts.length()) {
            val part = parts.optJSONObject(index) ?: continue
            if (part.optString("entity") != "artist" && !part.has("artistId")) continue
            val name = part.optString("text").trim()
            if (name.isNotBlank()) add(CatalogLink(part.optString("artistId"), name))
        }
    }
    val artist = optString("artist")
    return Song(
        id, title, artist, optString("thumbnail").toUri().takeIf { it.scheme == "https" },
        metadata = TrackMetadata(
            album = optString("album").takeIf(String::isNotBlank)?.let {
                CatalogLink(optString("albumId"), it)
            },
            artists = credits.ifEmpty {
                val primary = optString("artistId")
                if (primary.isNotBlank() && artist.isNotBlank()) listOf(CatalogLink(primary, artist)) else emptyList()
            },
            durationMs = optDouble("durationSec").takeIf { it.isFinite() && it > 0 && it <= Int.MAX_VALUE }
                ?.let { (it * 1_000).roundToLong() },
            recordingKind = when (optString("videoType")) {
                "audio" -> RecordingKind.Audio
                "video" -> RecordingKind.MusicVideo
                "ugc" -> RecordingKind.Upload
                else -> null
            }
        )
    )
}

internal fun ListeningEntry.accountHistoryKey(): String = "${song.id}:$playedAt"

internal fun JSONObject.accountHistory(recordId: String, localId: String): ListeningEntry? {
    val song = accountSong(optString("trackId")) ?: return null
    val playedAt = optLong("playedAt")
    if (playedAt <= 0 || recordId != "${song.id}:$playedAt") return null
    return ListeningEntry(
        localId, song, playedAt,
        (opt("listenedMs") as? Number)?.toDouble()?.takeIf {
            it in 0.0..9_007_199_254_740_991.0 && it % 1.0 == 0.0
        }?.toLong(),
        optDouble("completion").takeIf(Double::isFinite)?.coerceIn(0.0, 1.0)
    )
}

internal fun JSONObject.accountAlbum(id: String): CatalogEntry? {
    if (id.isBlank() || optString("id") != id) return null
    val title = optString("title").takeIf(String::isNotBlank) ?: return null
    val artist = optString("artist")
    return CatalogEntry(
        id, CatalogKind.Album, title,
        listOf(artist, optString("releaseType"), optString("year")).filter(String::isNotBlank).joinToString(" · "),
        optString("thumbnail").toUri().takeIf { it.scheme == "https" },
        trackMetadata = TrackMetadata(
            artists = if (artist.isBlank()) emptyList() else listOf(CatalogLink(optString("artistId"), artist))
        ),
        savedAt = optLong("savedAt").takeIf { it > 0 }
    )
}
