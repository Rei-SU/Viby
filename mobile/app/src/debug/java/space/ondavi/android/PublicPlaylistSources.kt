package space.ondavi.android

import android.content.Context
import android.text.Html
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal fun createPlaylistSources(context: Context, music: MusicSource?): PlaylistSources? =
    music?.let { PublicPlaylistSources(it, PlaylistHttp(NetworkMode.get(context))) }

internal const val IMPORT_TRACK_LIMIT = 10_000

private val spotifyId = Regex("[A-Za-z0-9]{22}")
private val spotifyUri = Regex("spotify:playlist:([A-Za-z0-9]{22})", RegexOption.IGNORE_CASE)
private val youtubeId = Regex("[A-Za-z0-9_-]{8,128}")
private val appleId = Regex("pl\\.[a-fA-F0-9]+")
private val numberId = Regex("[0-9]{1,20}")
private val shortHosts = setOf("spoti.fi", "spotify.link", "apple.co", "deezer.page.link", "link.deezer.com", "on.soundcloud.com")
private val spotifyHosts = setOf("open.spotify.com", "play.spotify.com")
private val appleHosts = setOf("music.apple.com", "geo.music.apple.com")
private val deezerHosts = setOf("deezer.com", "www.deezer.com")
private val youtubeHosts = setOf("music.youtube.com", "youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")
private val soundCloudHosts = setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com")
private const val LINK_HELP = "Paste a public playlist link from Spotify, Apple Music, Deezer, YouTube Music or SoundCloud."

private class PublicPlaylistSources(private val music: MusicSource, private val http: PlaylistHttp) : PlaylistSources {
    private var soundCloudClient: Pair<String, Long>? = null

    override suspend fun resolve(link: String): ImportedPlaylist = withContext(Dispatchers.Default) {
        val links = sharedPlaylistLinks(link).toList()
        links.firstOrNull { value ->
            value.startsWith("spotify:", ignoreCase = true) || value.toHttpUrlOrNull()?.host?.let {
                it in spotifyHosts || it in appleHosts || it in deezerHosts || it in youtubeHosts ||
                    it in soundCloudHosts || it in shortHosts
            } == true
        }?.let { input ->
            spotifyUri.matchEntire(input)?.let { return@withContext importSpotify(it.groupValues[1], http) }
            var url = input.toHttpUrlOrNull()?.httpsPlaylistUrl() ?: throw PlaylistImportException(LINK_HELP)
            if (url.host in shortHosts) {
                repeat(6) {
                    if (url.host in shortHosts) url = http.redirect(url)
                }
                if (url.host in shortHosts) throw PlaylistImportException("Couldn’t resolve that short link. Try the full playlist link.")
            }
            when (url.host) {
                in spotifyHosts -> importSpotify(url.playlistId(spotifyId), http)
                in appleHosts -> {
                    if ("playlist" !in url.pathSegments || url.pathSegments.none(appleId::matches)) invalidPlaylist()
                    apple(url.verifiedHost("music.apple.com"))
                }
                in deezerHosts -> deezer(url.playlistId(numberId))
                in youtubeHosts -> youtube(url.queryParameter("list").orEmpty())
                in soundCloudHosts -> {
                    val path = url.pathSegments
                    if (path.size < 3 || path[1] != "sets" || path[2].isBlank()) invalidPlaylist()
                    soundCloud(url.verifiedHost("soundcloud.com"))
                }
                else -> throw PlaylistImportException(LINK_HELP)
            }
        } ?: throw PlaylistImportException(LINK_HELP)
    }

    private suspend fun youtube(id: String): ImportedPlaylist {
        if (id.startsWith("RD")) throw PlaylistImportException("That link points to a radio mix. Choose a public playlist.")
        if (id.startsWith("LL") || id.startsWith("WL")) throw PlaylistImportException("That YouTube playlist is private.")
        if (!youtubeId.matches(id)) invalidPlaylist()
        val page = music.browse(CatalogEntry("VL$id", CatalogKind.Playlist, "YouTube Music playlist"))
        val exact = page.songs.take(IMPORT_TRACK_LIMIT).map { song ->
            ImportedTrack(song.title, song.metadata.artists.map(CatalogLink::title).ifEmpty { listOf(song.artist) },
                song.metadata.durationMs, exactSong = song)
        }
        return imported(ImportService.YouTube, page.entry.title, exact, page.songs.size)
    }

    private suspend fun deezer(id: String): ImportedPlaylist {
        val base = "https://api.deezer.com/playlist/$id"
        val header = http.json(base)
        if (header.has("error")) throw PlaylistImportException("This Deezer playlist is unavailable or private.")
        val inline = header.optJSONObject("tracks")?.optJSONArray("data").objects().take(IMPORT_TRACK_LIMIT)
        val total = header.optInt("nb_tracks", inline.size).coerceAtLeast(inline.size)
        val rows = inline.toMutableList()
        while (rows.size < minOf(total, IMPORT_TRACK_LIMIT)) {
            val page = http.json("$base/tracks?limit=100&index=" + rows.size)
            val more = page.optJSONArray("data").objects()
            if (more.isEmpty()) break
            rows.addAll(more.take(IMPORT_TRACK_LIMIT - rows.size))
            if (rows.size < minOf(total, IMPORT_TRACK_LIMIT)) delay(120)
        }
        val tracks = rows.mapNotNull { row ->
            row.track("title", listOfNotNull(row.optJSONObject("artist")?.value("name")),
                row.duration("duration", 1_000), row.optBoolean("readable", true))
        }
        return imported(ImportService.Deezer, header.value("title"), tracks, total)
    }

    private suspend fun apple(url: HttpUrl): ImportedPlaylist {
        val html = http.text(url)
        val data = html.scriptData("serialized-server-data")
        val sections = data.optJSONArray("data")?.optJSONObject(0)?.optJSONObject("data")
            ?.optJSONArray("sections").objects()
        val head = sections.firstOrNull { it.value("itemKind") == "containerDetailHeaderLockup" }
            ?.optJSONArray("items")?.optJSONObject(0)
        val rows = sections.filter { it.value("itemKind") == "trackLockup" || it.value("id")?.startsWith("track-list") == true }
            .flatMap { it.optJSONArray("items").objects() }
        val tracks = rows.take(IMPORT_TRACK_LIMIT).mapNotNull { row ->
            if (row.optJSONObject("contentDescriptor")?.value("kind") != "song") return@mapNotNull null
            row.track("title", listOfNotNull(row.value("artistName")), row.duration("duration"), !row.optBoolean("isDisabled"))
        }
        val title = head?.value("title") ?: appleTitle.find(html)?.groupValues?.get(1)?.let {
            Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString().removeSuffix(" on Apple Music").trim()
        }
        return imported(ImportService.Apple, title, tracks, head?.optInt("trackCount", rows.size) ?: rows.size)
    }

    private suspend fun soundCloud(url: HttpUrl): ImportedPlaylist {
        suspend fun request(clientId: String): JSONObject {
            val endpoint = "https://api-v2.soundcloud.com/resolve".toHttpUrl().newBuilder()
                .addQueryParameter("url", url.toString()).addQueryParameter("client_id", clientId).build()
            return http.json(endpoint.toString())
        }
        var clientId = soundCloudClientId()
        val data = try {
            request(clientId)
        } catch (error: PlaylistHttpException) {
            if (error.status !in setOf(401, 403)) throw error
            soundCloudClient = null
            clientId = soundCloudClientId()
            request(clientId)
        }
        if (data.value("kind") != "playlist") invalidPlaylist()
        val rows = data.optJSONArray("tracks").objects()
        val supplied = rows.take(IMPORT_TRACK_LIMIT)
        val missingIds = supplied.filter { it.value("title") == null }.map { it.optLong("id") }
            .filter { it > 0 }.distinct()
        val expanded = mutableMapOf<Long, JSONObject>()
        // Larger sets return ID-only placeholders. Resolve each batch and use the original set order.
        for (batch in missingIds.chunked(50)) {
            val endpoint = "https://api-v2.soundcloud.com/tracks".toHttpUrl().newBuilder()
                .addQueryParameter("client_id", clientId).addQueryParameter("ids", batch.joinToString(",")).build()
            val tracks = try {
                JSONArray(http.text(endpoint)).objects()
            } catch (_: IOException) {
                break
            }
            tracks.associateByTo(expanded) { it.optLong("id") }
            if (expanded.size < missingIds.size) delay(120)
        }
        val tracks = supplied.mapNotNull { original ->
            val row = expanded[original.optLong("id")] ?: original
            row.track("title", listOfNotNull(row.optJSONObject("user")?.value("username")),
                row.duration("duration"), row.optBoolean("streamable", true))
        }
        return imported(ImportService.SoundCloud, data.value("title"), tracks, data.optInt("track_count", rows.size))
    }

    private suspend fun soundCloudClientId(): String {
        soundCloudClient?.takeIf { it.second > android.os.SystemClock.elapsedRealtime() }?.let { return it.first }
        val home = http.text("https://soundcloud.com/".toHttpUrl())
        for (asset in soundCloudAsset.findAll(home).map { it.groupValues[1] }.distinct().take(20)) {
            val js = try {
                http.text(asset.toHttpUrl())
            } catch (error: CancellationException) {
                throw error
            } catch (_: IOException) {
                continue
            }
            val id = soundCloudId.find(js)?.groupValues?.get(1) ?: continue
            soundCloudClient = id to (android.os.SystemClock.elapsedRealtime() + 6 * 60 * 60_000)
            return id
        }
        throw PlaylistImportException("SoundCloud playlists are temporarily unavailable. Try again later.")
    }
}

private val appleTitle = Regex("""<meta[^>]+\bproperty=["']og:title["'][^>]+\bcontent="([^"]*)"""", RegexOption.IGNORE_CASE)
private val soundCloudAsset = Regex("""src="(https://a-v2\.sndcdn\.com/assets/[^"]+\.js)"""")
private val soundCloudId = Regex("""client_id\s*[:=]\s*["']([\w-]{20,})["']""")

internal fun imported(service: ImportService, name: String?, tracks: List<ImportedTrack>, total: Int,
                      limited: Boolean = total > tracks.size): ImportedPlaylist {
    if (tracks.isEmpty()) throw PlaylistImportException("This " + service.label + " playlist has no readable songs.")
    return ImportedPlaylist(service, name?.takeIf(String::isNotBlank) ?: service.label + " playlist",
        tracks, total.coerceAtLeast(tracks.size), limited)
}

internal fun String.scriptData(id: String): JSONObject {
    val script = Regex("""<script\b[^>]*\bid=["']""" + Regex.escape(id) + """["'][^>]*>(.*?)</script\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    val data = script.find(this)?.groupValues?.get(1)
        ?: throw PlaylistImportException("Couldn’t read that playlist. Make sure it’s public and try again.")
    return try {
        JSONObject(data)
    } catch (_: org.json.JSONException) {
        throw PlaylistImportException("The service returned an unreadable playlist.")
    }
}

internal fun JSONObject.value(key: String): String? = (opt(key) as? String)?.trim()?.takeIf(String::isNotEmpty)
internal fun JSONObject.duration(key: String, scale: Long = 1): Long? =
    optLong(key).takeIf { it in 1..(24 * 60 * 60_000 / scale) }?.times(scale)

internal fun JSONObject.track(key: String, artists: List<String>, duration: Long?, available: Boolean): ImportedTrack? =
    value(key)?.let { ImportedTrack(it, artists, duration, available) }

private fun HttpUrl.playlistId(pattern: Regex): String {
    val index = pathSegments.indexOf("playlist")
    return pathSegments.getOrNull(index + 1)?.takeIf { index >= 0 && pattern.matches(it) } ?: invalidPlaylist()
}

private fun HttpUrl.verifiedHost(host: String): HttpUrl =
    newBuilder().host(host).query(null).fragment(null).build()

private fun HttpUrl.httpsPlaylistUrl(): HttpUrl {
    if (username.isNotEmpty() || password.isNotEmpty() || port != if (isHttps) 443 else 80) invalidPlaylist()
    return if (isHttps) this else newBuilder().scheme("https").port(443).build()
}

private fun invalidPlaylist(): Nothing =
    throw PlaylistImportException("That link doesn’t point to a supported public playlist.")

internal class PlaylistHttpException(val status: Int) : IOException("Playlist request failed with HTTP $status.")

internal class PlaylistHttp(private val network: NetworkMode) {
    private val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    suspend fun json(url: String, headers: Map<String, String> = emptyMap()): JSONObject =
        JSONObject(text(url.toHttpUrl(), headers))

    suspend fun text(url: HttpUrl, headers: Map<String, String> = emptyMap()): String = request(url, headers) { response ->
        if (!response.isSuccessful) throw PlaylistHttpException(response.code)
        val body = response.body
        val max = 12L * 1024 * 1024
        if (body.contentLength() > max) throw IOException("Playlist response is too large.")
        val buffer = Buffer()
        val source = body.source()
        while (buffer.size <= max && source.read(buffer, minOf(8192, max + 1 - buffer.size)) != -1L) {
            // The source appends each chunk to the same bounded buffer.
        }
        if (buffer.size > max) throw IOException("Playlist response is too large.")
        buffer.readUtf8()
    }

    suspend fun redirect(url: HttpUrl): HttpUrl = request(url, emptyMap()) { response ->
        val location = response.header("Location")
        if (response.code !in 300..399 || location == null) {
            throw PlaylistImportException("Couldn’t resolve that short link. Try the full playlist link.")
        }
        url.resolve(location)?.httpsPlaylistUrl()
            ?: throw PlaylistImportException("The short link returned an invalid address.")
    }

    private suspend fun <T> request(url: HttpUrl, headers: Map<String, String>, read: (Response) -> T): T {
        if (network.state.value.offline) throw PlaylistImportException("Go online to load the playlist.")
        val builder = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/132.0.0.0 Safari/537.36")
            .header("Accept-Language", "en")
        headers.forEach { (key, value) -> builder.header(key, value) }
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(builder.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use(read) })
                }
            })
        }
    }
}
