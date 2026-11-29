package space.ondavi.android

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.io.InterruptedIOException

private const val SONG_SCHEME = "ondavi-song"

internal fun songUri(song: Song, quality: AudioQuality): Uri =
    songUri(song.id, quality)

internal fun songUri(id: String, quality: AudioQuality): Uri =
    Uri.Builder().scheme(SONG_SCHEME).authority("youtube").appendPath(id)
        .appendQueryParameter("quality", quality.name).build()

internal fun songQuality(uri: Uri): AudioQuality =
    AudioQuality.entries.firstOrNull { it.name == uri.getQueryParameter("quality") } ?: AudioQuality.Best

internal fun isSongUri(uri: Uri): Boolean =
    uri.scheme == SONG_SCHEME && uri.authority == "youtube" &&
        uri.pathSegments.singleOrNull()?.let(catalogSongId::matches) == true

// Media3 calls open on its loader thread. Queue items keep stable URIs so each
// item can resolve when needed, even if it was queued hours ago.
@OptIn(UnstableApi::class)
internal class PlaybackSource(context: Context, private val music: MusicSource?) : DataSource.Factory {
    private data class Resolved(val uri: Uri, val validUntil: Long)

    private val upstream = DefaultDataSource.Factory(context)
    private val network = NetworkMode.get(context)
    private val urls = LruCache<Uri, Resolved>(12)
    private val resolving = Mutex()

    fun invalidate(uri: Uri) {
        urls.remove(uri)
    }

    suspend fun prefetch(uri: Uri) {
        resolveStream(uri)
    }

    override fun createDataSource(): DataSource {
        val source = upstream.createDataSource()
        return object : DataSource by source {
            private var originalSongUri: Uri? = null
            private var networkRead = false

            override fun open(dataSpec: DataSpec): Long {
                val uri = dataSpec.uri
                networkRead = isSongUri(uri) || uri.scheme == "https" || uri.scheme == "http"
                if (networkRead) checkOnline()
                if (!isSongUri(uri)) {
                    return source.open(dataSpec)
                }
                originalSongUri = uri
                val resolved = resolve(uri)
                return try {
                    checkOnline()
                    source.open(dataSpec.withUri(resolved.uri))
                } catch (error: HttpDataSource.InvalidResponseCodeException) {
                    if (error.responseCode != 403 && error.responseCode != 410) throw error
                    source.close()
                    synchronized(urls) {
                        if (urls.get(uri) == resolved) urls.remove(uri)
                    }
                    checkOnline()
                    val refreshed = resolve(uri)
                    checkOnline()
                    source.open(dataSpec.withUri(refreshed.uri))
                }
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (networkRead) checkOnline()
                return source.read(buffer, offset, length)
            }

            override fun getUri(): Uri? = originalSongUri ?: source.uri

            override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders

            override fun close() {
                originalSongUri = null
                networkRead = false
                source.close()
            }
        }
    }

    private fun checkOnline() {
        if (network.state.value.offline) {
            val unavailable = MusicSourceException("This song isn’t available offline.")
            throw IOException(unavailable.message, unavailable)
        }
    }

    private fun resolve(uri: Uri): Resolved = try {
        runBlocking { resolveStream(uri) }
    } catch (error: InterruptedException) {
        throw InterruptedIOException().apply { initCause(error) }
    } catch (error: MusicSourceException) {
        throw IOException(error.message, error)
    } catch (error: IOException) {
        throw error
    } catch (error: Exception) {
        throw IOException("Couldn’t load the audio stream.", error)
    }

    private suspend fun resolveStream(uri: Uri): Resolved = resolving.withLock {
        checkOnline()
        urls.get(uri)?.takeIf { it.validUntil > SystemClock.elapsedRealtime() }?.let { return@withLock it }
        val provider = music ?: throw IOException("YouTube Music is unavailable in this build.")
        val quality = songQuality(uri)
        val resolved = provider.resolve(requireNotNull(uri.lastPathSegment), quality)
        val now = SystemClock.elapsedRealtime()
        val lifetime = resolved.getQueryParameter("expire")?.toLongOrNull()?.let { expiresAt ->
            (expiresAt * 1_000 - System.currentTimeMillis() - 30_000).coerceIn(0, 600_000)
        } ?: 600_000
        Resolved(resolved, now + lifetime).also { urls.put(uri, it) }
    }
}
