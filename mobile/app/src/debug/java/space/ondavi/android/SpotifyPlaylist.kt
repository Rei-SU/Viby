package space.ondavi.android

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.IOException

private const val PLAYLIST_HASH = "a65e12194ed5fc443a1cdebed5fabe33ca5b07b987185d63c72483867ad13cb4"
private const val PAGE_SIZE = 100

internal suspend fun importSpotify(id: String, http: PlaylistHttp): ImportedPlaylist {
    suspend fun embed(): JSONObject = http.text("https://open.spotify.com/embed/playlist/$id".toHttpUrl())
        .scriptData("__NEXT_DATA__").optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")
        ?: throw PlaylistImportException("This Spotify playlist is unavailable or private.")

    fun JSONObject.accessToken() = optJSONObject("settings")?.optJSONObject("session")?.value("accessToken")

    val initial = embed()
    val entity = initial.optJSONObject("data")?.optJSONObject("entity")
        ?: throw PlaylistImportException("This Spotify playlist is unavailable or private.")
    var title = entity.value("title") ?: entity.value("name")
    val fallback = entity.optJSONArray("trackList").objects()
    var total = fallback.size
    var offset = 0
    var token = initial.accessToken()
    var refreshed = false
    val tracks = mutableListOf<ImportedTrack>()
    try {
        while (token != null && offset < IMPORT_TRACK_LIMIT) {
            val variables = JSONObject().put("uri", "spotify:playlist:$id").put("offset", offset)
                .put("limit", PAGE_SIZE).put("enableWatchFeedEntrypoint", false)
            val extensions = JSONObject().put("persistedQuery", JSONObject().put("version", 1)
                .put("sha256Hash", PLAYLIST_HASH))
            val url = "https://api-partner.spotify.com/pathfinder/v1/query".toHttpUrl().newBuilder()
                .addQueryParameter("operationName", "fetchPlaylist").addQueryParameter("variables", variables.toString())
                .addQueryParameter("extensions", extensions.toString()).build()
            val data = try {
                http.json(url.toString(), mapOf("Authorization" to "Bearer $token", "app-platform" to "WebPlayer"))
            } catch (error: PlaylistHttpException) {
                if (error.status !in setOf(401, 403) || refreshed) throw error
                refreshed = true
                token = embed().accessToken()
                continue
            }
            val playlist = data.optJSONObject("data")?.optJSONObject("playlistV2")
                ?: throw IOException("Spotify couldn’t load that playlist page.")
            title = playlist.value("name") ?: title
            val content = playlist.optJSONObject("content") ?: break
            val raw = content.optJSONArray("items") ?: break
            if (raw.length() == 0) break
            total = content.optInt("totalCount", total)
            for (row in raw.objects()) {
                val item = (row.optJSONObject("itemV2") ?: row.optJSONObject("itemV3"))?.optJSONObject("data") ?: continue
                if (item.value("__typename") != "Track" || item.value("mediaType")?.let { it != "AUDIO" } == true) continue
                val artists = item.optJSONObject("artists")?.optJSONArray("items").objects()
                    .mapNotNull { it.optJSONObject("profile")?.value("name") }
                item.track("name", artists, item.optJSONObject("trackDuration")?.duration("totalMilliseconds"),
                    item.optJSONObject("playability")?.optBoolean("playable", true) != false)?.let(tracks::add)
            }
            offset += raw.length()
            if (offset >= total) break
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: PlaylistImportException) {
        throw error
    } catch (_: Exception) {
        // A public embed can still supply the preview if Spotify changes the full-playlist endpoint.
    }
    if (tracks.isNotEmpty()) return imported(ImportService.Spotify, title, tracks.take(IMPORT_TRACK_LIMIT), total)
    val preview = fallback.mapNotNull { row ->
        val idType = row.value("uri")?.substringBeforeLast(':')
        if (idType != null && idType != "spotify:track") return@mapNotNull null
        row.track("title", row.value("subtitle")?.split(", ").orEmpty(), row.duration("duration"),
            row.optBoolean("isPlayable", true))
    }
    return imported(ImportService.Spotify, title, preview, total, total > preview.size || fallback.size >= PAGE_SIZE)
}
