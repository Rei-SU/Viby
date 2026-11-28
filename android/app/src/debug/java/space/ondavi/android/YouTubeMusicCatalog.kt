package space.ondavi.android

import android.net.Uri
import androidx.core.net.toUri
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

// Uses the same music-web browse IDs and search filters as the desktop catalog.
internal class YouTubeMusicCatalog(client: OkHttpClient) {
    private val http = client.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()

    suspend fun search(query: String, kind: CatalogKind): List<CatalogEntry> {
        val filter = when (kind) {
            CatalogKind.Song -> "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
            CatalogKind.Album -> "EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D"
            CatalogKind.Artist -> "EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D"
            CatalogKind.Playlist -> "EgWKAQIoAWoKEAkQChAFEAMQBA%3D%3D"
            else -> error("Unsupported catalog filter")
        }
        return request("search", JSONObject().put("query", query).put("params", filter))
            .rows().filter { it.kind == kind }.distinctBy(CatalogEntry::id)
    }

    suspend fun trackDetails(song: Song): TrackDetails {
        require(catalogSongId.matches(song.id))
        val songs = radioItems(song.id)
        val seed = songs.firstOrNull { it.id == song.id }
        var enriched = song.copy(metadata = song.metadata.withFallback(seed?.metadata ?: TrackMetadata()))
        if (enriched.metadata.album == null || enriched.metadata.artists.isEmpty()) {
            val matched = try {
                search("${song.title} ${song.artist}", CatalogKind.Song).firstOrNull { it.id == song.id }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (matched != null) enriched = enriched.copy(metadata = enriched.metadata.withFallback(matched.trackMetadata))
        }
        return TrackDetails(enriched, songs.relatedTo(song.id))
    }

    suspend fun radio(songId: String): List<Song> = radioItems(songId).relatedTo(songId)

    private suspend fun radioItems(songId: String): List<Song> {
        require(catalogSongId.matches(songId))
        return request(
            "next", JSONObject().put("videoId", songId).put("playlistId", "RDAMVM$songId").put("isAudioOnly", true)
        ).rows().filter { it.kind == CatalogKind.Song }.map(CatalogEntry::song)
    }

    suspend fun discovery(): DiscoveryHome = coroutineScope {
        val home = async { optionalBrowse("FEmusic_home") }
        val moods = async { optionalBrowse("FEmusic_moods_and_genres") }
        val charts = async { optionalBrowse("FEmusic_charts") }
        val shelves = home.await()?.discoveryShelves().orEmpty()
        val categories = moods.await()?.find("musicNavigationButtonRenderer")?.mapNotNull { button ->
            val title = button.optJSONObject("buttonText").text()
            val endpoint = button.path("clickCommand", "browseEndpoint") ?: return@mapNotNull null
            val id = endpoint.string("browseId") ?: return@mapNotNull null
            val params = endpoint.string("params") ?: return@mapNotNull null
            title.takeIf(String::isNotBlank)?.let { CatalogEntry(id, CatalogKind.Mood, title, params = params) }
        }?.distinctBy(CatalogEntry::title)?.toList().orEmpty()
        val extras = if (shelves.any { it.title.contains("trending", true) }) emptyList()
        else charts.await()?.discoveryShelves().orEmpty().take(3)
        if (shelves.isEmpty() && categories.isEmpty() && extras.isEmpty()) {
            throw MusicSourceException("Couldn’t load discovery.")
        }
        DiscoveryHome((shelves + extras).distinctBy(DiscoveryShelf::title).take(12), categories)
    }

    private suspend fun optionalBrowse(id: String): JSONObject? = try {
        request("browse", JSONObject().put("browseId", id))
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    suspend fun browse(entry: CatalogEntry): CatalogPage {
        val first = request("browse", JSONObject().put("browseId", entry.id).putOpt("params", entry.params))
        val header = first.withHeader(entry)
        return when (entry.kind) {
            CatalogKind.Artist -> first.artistPage(header)
            CatalogKind.Discography -> if (entry.id.startsWith("UC") && entry.params == null) {
                val previews = first.artistPage(entry).shelves.filter { it.title != POPULAR_RELEASES }
                CatalogPage(entry, shelves = coroutineScope {
                    previews.map { shelf -> async {
                        val more = shelf.more ?: return@async shelf
                        val response = request("browse", JSONObject().put("browseId", more.id).putOpt("params", more.params))
                        shelf.copy(releases = (collectRows(response, CatalogKind.Album) + shelf.releases).distinctBy(CatalogEntry::id))
                    } }.map { it.await() }
                })
            } else CatalogPage(header, shelves = listOf(ReleaseShelf(entry.title, collectRows(first, CatalogKind.Album))))
            CatalogKind.Mood -> CatalogPage(entry, discoveryShelves = first.discoveryShelves())
            CatalogKind.Album, CatalogKind.Playlist -> {
                val trackList = first.find("musicPlaylistShelfRenderer").firstOrNull()
                    ?: first.find("musicShelfRenderer").firstOrNull { shelf ->
                        shelf.rows().any { it.kind == CatalogKind.Song }
                    }
                    ?: throw MusicSourceException("This collection has no available tracks.")
                val credits = if (entry.kind == CatalogKind.Album) {
                    val source = first.header()
                    artistLinks(source?.optJSONObject("straplineTextOne").runs() + source?.optJSONObject("subtitle").runs())
                } else emptyList()
                val credit = credits.joinToString(", ", transform = CatalogLink::title)
                val songs = collectRows(first, CatalogKind.Song, trackList).map { track ->
                    track.copy(
                        subtitle = track.subtitle.ifBlank { credit },
                        artwork = if (entry.kind == CatalogKind.Album) header.artwork ?: track.artwork else track.artwork,
                        trackMetadata = if (entry.kind == CatalogKind.Album) track.trackMetadata.withFallback(
                            TrackMetadata(album = CatalogLink(header.id, header.title), artists = credits)
                        ) else track.trackMetadata
                    ).song()
                }
                CatalogPage(header.copy(trackMetadata = TrackMetadata(artists = credits)), songs, artists = credits)
            }
            CatalogKind.Song, CatalogKind.TrackRelease -> error("Songs do not have a collection page")
        }
    }

    private suspend fun collectRows(
        first: JSONObject,
        kind: CatalogKind,
        initialShelf: JSONObject = first
    ): List<CatalogEntry> {
        val entries = initialShelf.rows().filter { it.kind == kind }.toMutableList()
        val visitor = first.optJSONObject("responseContext")?.string("visitorData")
        val seenTokens = mutableSetOf<String>()
        var token = initialShelf.continuation()
        while (token != null) {
            if (!seenTokens.add(token) || seenTokens.size > 100) {
                throw MusicSourceException("YouTube Music couldn’t finish loading this collection.")
            }
            val page = request("browse", JSONObject().put("continuation", token), visitor)
            entries += page.rows().filter { it.kind == kind }
            token = page.continuation()
        }
        return if (kind == CatalogKind.Song) entries else entries.distinctBy(CatalogEntry::id)
    }

    private suspend fun request(endpoint: String, body: JSONObject, visitor: String? = null): JSONObject {
        val origin = "https://music.youtube.com"
        val context = JSONObject().put("client", JSONObject()
            .put("clientName", "WEB_REMIX").put("clientVersion", "1.20241001.01.00")
            .put("hl", "en").put("gl", "US").putOpt("visitorData", visitor))
        val url = "$origin/youtubei/v1/$endpoint?prettyPrint=false"
        val request = Request.Builder().url(url)
            .header("Origin", origin)
            .header("X-Goog-Api-Format-Version", "1")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36")
            .post(body.put("context", context).toString().toRequestBody("application/json".toMediaType()))
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (it.code == 429) {
                                throw MusicSourceException("YouTube Music is limiting requests. Try again later.")
                            }
                            if (!it.isSuccessful) {
                                throw MusicSourceException("YouTube Music couldn’t load this page. Try again.")
                            }
                            JSONObject(it.body.string())
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }
}

private val videoOnlyTitle = Regex("\\b(?:official video|lyric video|visuali[sz]er)\\b", RegexOption.IGNORE_CASE)
private const val POPULAR_RELEASES = "Popular releases"

private fun List<Song>.relatedTo(seed: String): List<Song> =
    filter { it.id != seed && !videoOnlyTitle.containsMatchIn(it.title) }.distinctBy(Song::id)

private val videoId = Regex("[A-Za-z0-9_-]{11}")
private val browseId = Regex("[A-Za-z0-9_-]{2,256}")
private val thumbnailSize = Regex("=w\\d+-h\\d+")
private val headerKeys = listOf(
    "musicImmersiveHeaderRenderer", "musicResponsiveHeaderRenderer",
    "musicDetailHeaderRenderer", "musicVisualHeaderRenderer"
)

private fun JSONObject.withHeader(fallback: CatalogEntry): CatalogEntry {
    if (fallback.kind == CatalogKind.Discography) return fallback
    val header = header() ?: return fallback
    val details = header.optJSONObject("subtitle").text()
    val artist = if (fallback.kind == CatalogKind.Album) header.albumArtist() else ""
    val subtitle = if (artist.isNotBlank() && !details.contains(artist, ignoreCase = true)) {
        listOf(artist, details).filter(String::isNotBlank).joinToString(" · ")
    } else details
    return fallback.copy(
        title = header.optJSONObject("title").text().ifBlank { fallback.title },
        subtitle = subtitle.ifBlank { fallback.subtitle },
        artwork = header.artwork() ?: fallback.artwork
    )
}

private fun JSONObject.header(): JSONObject? = headerKeys.firstNotNullOfOrNull { key ->
    find(key).firstOrNull { it.optJSONObject("title").text().isNotBlank() }
}

private fun JSONObject.albumArtist(): String =
    artistCredit(optJSONObject("straplineTextOne").runs() + optJSONObject("subtitle").runs())

private fun JSONObject.artistPage(entry: CatalogEntry): CatalogPage {
    val top = find("musicShelfRenderer").firstOrNull {
        it.optJSONObject("title").text().lowercase() in setOf("songs", "top songs")
    }
    val songs = top?.rows().orEmpty().filter { it.kind == CatalogKind.Song }.distinctBy(CatalogEntry::id)
        .map { it.copy(subtitle = it.subtitle.ifBlank { entry.title }).song() }
    val shelves = find("musicCarouselShelfRenderer").mapNotNull { shelf ->
        val header = shelf.path("header", "musicCarouselShelfBasicHeaderRenderer") ?: return@mapNotNull null
        val title = header.optJSONObject("title").text()
        if (title.lowercase() !in setOf("albums", "singles", "singles & eps", "eps")) return@mapNotNull null
        val releases = shelf.rows().filter { it.kind == CatalogKind.Album }.distinctBy(CatalogEntry::id)
        if (releases.isEmpty()) return@mapNotNull null
        val more = header.path("moreContentButton", "buttonRenderer", "navigationEndpoint", "browseEndpoint")
        val destination = more?.string("browseId")?.takeIf(browseId::matches)?.takeIf {
            more.pageType() == "MUSIC_PAGE_TYPE_ARTIST_DISCOGRAPHY"
        }?.let { CatalogEntry(it, CatalogKind.Discography, title, entry.title, params = more.string("params")) }
        ReleaseShelf(title, releases, destination)
    }.toList()
    val popular = buildList {
        for (index in 0..5) {
            shelves.forEach { shelf -> shelf.releases.getOrNull(index)?.let(::add) }
        }
    }.distinctBy(CatalogEntry::id).take(6)
    val releases = if (popular.isEmpty()) shelves else listOf(ReleaseShelf(POPULAR_RELEASES, popular)) + shelves
    return CatalogPage(entry, songs, releases)
}

private fun JSONObject.discoveryShelves(): List<DiscoveryShelf> =
    find("musicCarouselShelfRenderer", "musicShelfRenderer", "musicCardShelfRenderer", "gridRenderer")
        .mapNotNull { shelf ->
            val header = shelf.optJSONObject("header")
            val title = (
                header?.path("musicCarouselShelfBasicHeaderRenderer", "title")
                    ?: header?.path("gridHeaderRenderer", "title")
                    ?: shelf.optJSONObject("title")
                ).text()
            val entries = shelf.rows().distinctBy { it.kind to it.id }
            if (title.isBlank() || entries.isEmpty()) null else DiscoveryShelf(title, entries.take(24))
        }.toList()

private fun JSONObject.rows(): List<CatalogEntry> =
    find("musicResponsiveListItemRenderer", "musicTwoRowItemRenderer", "playlistPanelVideoRenderer")
        .mapNotNull(JSONObject::row).toList()

private fun JSONObject.row(): CatalogEntry? {
    val columns = optJSONArray("flexColumns").objects()
    val titleNode = optJSONObject("title")
        ?: columns.getOrNull(0)?.path("musicResponsiveListItemFlexColumnRenderer", "text")
    val subtitleNode = optJSONObject("subtitle")
        ?: columns.getOrNull(1)?.path("musicResponsiveListItemFlexColumnRenderer", "text")
        ?: optJSONObject("longBylineText")
    val title = titleNode.text()
    if (title.isBlank()) return null
    val endpoint = optJSONObject("navigationEndpoint")
    val titleEndpoint = titleNode.runs().firstNotNullOfOrNull { it.optJSONObject("navigationEndpoint") }
    val browse = endpoint?.optJSONObject("browseEndpoint") ?: titleEndpoint?.optJSONObject("browseEndpoint")
    val id = browse?.string("browseId")
    val subtitle = subtitleNode.text()
    val kind = when {
        id?.startsWith("MPRE") == true || browse.pageType() == "MUSIC_PAGE_TYPE_ALBUM" -> CatalogKind.Album
        id?.startsWith("UC") == true || browse.pageType() == "MUSIC_PAGE_TYPE_ARTIST" -> CatalogKind.Artist
        id?.startsWith("VL") == true || browse.pageType() == "MUSIC_PAGE_TYPE_PLAYLIST" -> CatalogKind.Playlist
        else -> null
    }
    if (kind != null && id != null && browseId.matches(id)) {
        return CatalogEntry(id, kind, title, subtitle, artwork(), browse.string("params"),
            if (kind == CatalogKind.Album) TrackMetadata(artists = artistLinks(subtitleNode.runs())) else TrackMetadata())
    }
    val overlay = optJSONObject("overlay") ?: optJSONObject("thumbnailOverlay")
    val watches = listOfNotNull(
        titleEndpoint?.optJSONObject("watchEndpoint"),
        endpoint?.optJSONObject("watchEndpoint"),
        overlay?.path("musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer",
            "playNavigationEndpoint", "watchEndpoint")
    )
    val video = string("videoId") ?: optJSONObject("playlistItemData")?.string("videoId")
        ?: watches.firstNotNullOfOrNull { it.string("videoId") }
    if (video == null || !videoId.matches(video)) return null
    val runs = subtitleNode.runs()
    val credits = artistLinks(runs)
    val artist = credits.joinToString(", ", transform = CatalogLink::title).ifBlank {
        runs.map { it.optString("text").trim() }.firstOrNull {
            it.isNotEmpty() && it !in setOf("•", "·", "Song", "Video") && it.any(Char::isLetter)
                && !it.matches(Regex(".* (plays|views)", RegexOption.IGNORE_CASE))
        }.orEmpty()
    }
    val album = (runs + columns.drop(2).flatMap {
        it.path("musicResponsiveListItemFlexColumnRenderer", "text").runs()
    }).firstNotNullOfOrNull { it.catalogLink(CatalogKind.Album) }
    val duration = (optJSONArray("fixedColumns").objects().map {
        it.path("musicResponsiveListItemFixedColumnRenderer", "text").text()
    } + optJSONObject("lengthText").text() + runs.map { it.optString("text") }).firstNotNullOfOrNull(::trackDuration)
    val recordingKind = watches.firstNotNullOfOrNull { watch ->
        when (watch.path("watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig")?.string("musicVideoType")) {
            "MUSIC_VIDEO_TYPE_ATV" -> RecordingKind.Audio
            "MUSIC_VIDEO_TYPE_OMV" -> RecordingKind.MusicVideo
            "MUSIC_VIDEO_TYPE_UGC" -> RecordingKind.Upload
            else -> null
        }
    }
    return CatalogEntry(video, CatalogKind.Song, title, artist, artwork(),
        trackMetadata = TrackMetadata(album, credits, duration, recordingKind))
}

private fun artistCredit(runs: List<JSONObject>): String =
    artistLinks(runs).joinToString(", ", transform = CatalogLink::title)

private val creditTag = Regex("^(song|video|ep|album|single|playlist|podcast|profile|artist)$", RegexOption.IGNORE_CASE)
private val creditConnector = Regex("^[\\s,&+/]+$|^(feat(?:uring)?|ft|with|and|x)\\.?$", RegexOption.IGNORE_CASE)
private val creditCounter = Regex("^\\d[\\d.,]*\\s*[KMB]?\\s*(views?|plays?|likes?|songs?|tracks?|subscribers?|listeners?|monthly audience)$",
    RegexOption.IGNORE_CASE)

internal fun artistLinks(runs: List<JSONObject>): List<CatalogLink> {
    val links = linkedMapOf<String, CatalogLink>()
    for (run in runs) {
        val title = run.optString("text").trim()
        val explicit = run.catalogLink(CatalogKind.Artist)
        if (explicit == null) {
            if (title.isEmpty() || creditConnector.matches(title)) continue
            if (links.isEmpty() && (creditTag.matches(title) || title in listOf("·", "•"))) continue
            if (title in listOf("·", "•") || run.optJSONObject("navigationEndpoint") != null ||
                creditTag.matches(title) || creditCounter.matches(title) || trackDuration(title) != null ||
                title.all(Char::isDigit)) break
        }
        val identity = artistIdentity(title)
        if (identity.isEmpty()) continue
        if (explicit != null || identity !in links) links[identity] = explicit ?: CatalogLink("", title)
    }
    return links.values.toList()
}

private fun JSONObject.catalogLink(kind: CatalogKind): CatalogLink? {
    val endpoint = path("navigationEndpoint", "browseEndpoint") ?: return null
    val id = endpoint.string("browseId")?.takeIf(browseId::matches) ?: return null
    val matches = when (kind) {
        CatalogKind.Artist -> id.startsWith("UC") || endpoint.pageType() == "MUSIC_PAGE_TYPE_ARTIST"
        CatalogKind.Album -> id.startsWith("MPRE") || endpoint.pageType() == "MUSIC_PAGE_TYPE_ALBUM"
        else -> false
    }
    val title = optString("text").trim()
    return if (matches && title.isNotBlank()) CatalogLink(id, title) else null
}

private val durationText = Regex("\\d{1,2}:\\d{2}(?::\\d{2})?")

private fun trackDuration(value: String): Long? {
    val text = value.trim()
    if (!durationText.matches(text)) return null
    val seconds = text.split(':').fold(0L) { total, component -> total * 60 + component.toLong() }
    return (seconds * 1000).takeIf { it > 0 }
}

private fun JSONObject.continuation(): String? =
    find("continuationCommand", "nextContinuationData").firstNotNullOfOrNull {
        it.string("token") ?: it.string("continuation")
    }

private fun JSONObject.artwork(): Uri? {
    val node = optJSONObject("thumbnailRenderer") ?: optJSONObject("thumbnail") ?: optJSONObject("foregroundThumbnail")
    val thumbnails = node?.path("musicThumbnailRenderer", "thumbnail")?.optJSONArray("thumbnails")
        ?: node?.optJSONArray("thumbnails")
    return thumbnails.objects().lastOrNull()?.string("url")
        ?.replace(thumbnailSize, "=w360-h360")?.toUri()?.takeIf { it.scheme == "https" }
}

private fun JSONObject.find(vararg keys: String): Sequence<JSONObject> = sequence {
    suspend fun SequenceScope<JSONObject>.visit(value: Any?, depth: Int) {
        if (depth > 24) return
        when (value) {
            is JSONArray -> for (index in 0 until value.length()) visit(value.opt(index), depth + 1)
            is JSONObject -> for (key in value.keys()) {
                if (key in keys) value.optJSONObject(key)?.let { yield(it) }
                else if (key != "responseContext" && key != "trackingParams") visit(value.opt(key), depth + 1)
            }
        }
    }
    visit(this@find, 0)
}

private fun JSONObject?.pageType(): String? =
    this?.path("browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig")?.string("pageType")

private fun JSONObject.path(vararg keys: String): JSONObject? =
    keys.fold(this as JSONObject?) { value, key -> value?.optJSONObject(key) }

private fun JSONObject.string(key: String): String? = (opt(key) as? String)?.takeIf(String::isNotBlank)
private fun JSONObject?.text(): String = this?.string("simpleText") ?: runs().joinToString("") { it.optString("text") }
private fun JSONObject?.runs(): List<JSONObject> = this?.optJSONArray("runs").objects()
internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)
