package space.ondavi.android

import android.net.Uri
import android.os.SystemClock
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList.YouTube
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
import org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.TimeUnit

internal fun createMusicSource(): MusicSource? = OnDeviceMusicSource

private object OnDeviceMusicSource : MusicSource {
    private val videoId = Regex("[a-zA-Z0-9_-]{11}")
    private val requests = Mutex()
    private var retryAt = 0L
    private val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    private val catalog = YouTubeMusicCatalog(http)

    init {
        NewPipe.init(ExtractorDownloader(http))
    }

    override suspend fun search(query: String, kind: CatalogKind): List<CatalogEntry> = withContext(Dispatchers.Default) {
        if (kind != CatalogKind.Song) return@withContext catalog.search(query, kind)
        val results = try {
            catalog.search(query, kind)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
        results.ifEmpty { searchSongs(query) }
    }

    override suspend fun browse(entry: CatalogEntry): CatalogPage = withContext(Dispatchers.Default) {
        catalog.browse(entry)
    }

    override suspend fun trackDetails(song: Song): TrackDetails = withContext(Dispatchers.Default) {
        catalog.trackDetails(song)
    }

    override suspend fun radio(songId: String): List<Song> = withContext(Dispatchers.Default) {
        catalog.radio(songId)
    }

    override suspend fun discovery(): DiscoveryHome = withContext(Dispatchers.Default) {
        catalog.discovery()
    }

    private suspend fun searchSongs(query: String): List<CatalogEntry> = extract {
        val handler = YouTube.searchQHFactory.fromQuery(query, listOf(MUSIC_SONGS), "")
        SearchInfo.getInfo(YouTube, handler).relatedItems
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { item ->
                val id = YouTube.streamLHFactory.getId(item.url)
                if (!videoId.matches(id)) return@mapNotNull null
                val artwork = item.thumbnails.maxByOrNull { it.width }?.url?.toUri()
                    ?.takeIf { it.scheme == "https" }
                CatalogEntry(id, CatalogKind.Song, item.name, item.uploaderName.orEmpty(), artwork)
            }
            .distinctBy(CatalogEntry::id)
    }

    override suspend fun resolve(id: String, quality: AudioQuality): Uri = extract {
        require(videoId.matches(id))
        val streams = StreamInfo.getInfo(YouTube, "https://www.youtube.com/watch?v=$id")
            .audioStreams
            .filter { it.isUrl && it.deliveryMethod == PROGRESSIVE_HTTP }
        val stream = when (quality) {
            AudioQuality.Best -> streams.maxByOrNull { it.averageBitrate }
            AudioQuality.DataSaver -> streams
                .filter { it.averageBitrate in 1..64 }
                .maxByOrNull { it.averageBitrate }
        } ?: throw MusicSourceException(
            if (quality == AudioQuality.DataSaver && streams.isNotEmpty()) {
                "This song has no audio stream at 64 kbps or below."
            } else {
                "This song has no playable audio stream."
            }
        )
        val uri = stream.content.toUri()
        if (uri.scheme != "https") throw MusicSourceException("The audio provider returned an invalid stream.")
        uri
    }

    private suspend fun <T> extract(block: () -> T): T = requests.withLock {
        if (SystemClock.elapsedRealtime() < retryAt) throw limited()
        runInterruptible(Dispatchers.IO) {
            try {
                block()
            } catch (_: ReCaptchaException) {
                retryAt = SystemClock.elapsedRealtime() + 60_000
                throw limited()
            }
        }
    }

    private fun limited() = MusicSourceException("YouTube Music is limiting requests. Try again in a minute.")
}

private class ExtractorDownloader(private val client: OkHttpClient) : Downloader() {
    override fun execute(request: Request): Response {
        val builder = okhttp3.Request.Builder()
            .url(request.url())
            .method(request.httpMethod(), request.dataToSend()?.toRequestBody())
        request.headers().forEach { (name, values) ->
            values.forEach { builder.addHeader(name, it) }
        }
        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("The music provider is rate-limiting requests.", request.url())
            }
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                response.body.string(),
                response.request.url.toString()
            )
        }
    }
}
