package space.ondavi.android

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(UnstableApi::class)
internal class MediaDiskCache(context: Context, name: String, maxBytes: Long) {
    private val cache = SimpleCache(
        File(context.cacheDir, name), LeastRecentlyUsedCacheEvictor(maxBytes), StandaloneDatabaseProvider(context)
    )

    fun factory(upstream: DataSource.Factory): DataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(upstream)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    fun hasData(uri: Uri): Boolean = cache.getCachedSpans(uri.toString()).isNotEmpty()

    fun isComplete(uri: Uri): Boolean {
        val key = uri.toString()
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length > 0 && cache.isCached(key, 0, length)
    }

    fun remove(uri: Uri) = cache.removeResource(uri.toString())

    fun removeExcept(retained: Set<Uri>) {
        val keys = retained.mapTo(mutableSetOf(), Uri::toString)
        for (key in cache.keys - keys) cache.removeResource(key)
    }

    fun bytesExcluding(excluded: Set<Uri>): Long =
        (cache.cacheSpace - excluded.sumOf { uri -> cache.getCachedSpans(uri.toString()).sumOf { it.length } })
            .coerceAtLeast(0)

    fun close() = cache.release()
}

internal class StreamCache(private val disk: MediaDiskCache) {
    private val lock = Any()
    private val readers = mutableMapOf<Uri, Int>()
    private val clearing = mutableSetOf<Uri>()

    fun factory(upstream: DataSource.Factory) = disk.factory(upstream)

    fun beginRead(uri: Uri): Boolean = synchronized(lock) {
        if (uri in clearing) return false
        readers[uri] = (readers[uri] ?: 0) + 1
        true
    }

    fun finishRead(uri: Uri) = synchronized(lock) {
        val remaining = (readers[uri] ?: return@synchronized) - 1
        if (remaining > 0) {
            readers[uri] = remaining
        } else {
            readers.remove(uri)
            if (clearing.remove(uri)) {
                runCatching { disk.remove(uri) }.onFailure {
                    Log.w("OndaviPlayback", "Could not remove audio from the cleared cache.", it)
                }
            }
        }
    }

    fun hasData(uri: Uri): Boolean = synchronized(lock) { uri !in clearing && disk.hasData(uri) }

    fun isComplete(uri: Uri): Boolean = synchronized(lock) { uri !in clearing && disk.isComplete(uri) }

    fun remove(uri: Uri) = synchronized(lock) { disk.remove(uri) }

    suspend fun size(): Long = withContext(Dispatchers.IO) {
        synchronized(lock) { disk.bytesExcluding(clearing) }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            clearing.addAll(readers.keys)
            disk.removeExcept(clearing)
        }
    }

    fun savedQuality(song: Song, preferred: AudioQuality, alternatives: List<String> = emptyList()): AudioQuality? {
        val ids = listOf(song.id) + alternatives
        return (listOf(preferred) + AudioQuality.entries.filterNot { it == preferred })
            .firstOrNull { quality -> ids.any { isComplete(songUri(it, quality)) } }
    }

    companion object {
        @Volatile private var instance: StreamCache? = null

        fun get(context: Context): StreamCache = instance ?: synchronized(this) {
            instance ?: StreamCache(MediaDiskCache(context.applicationContext, "stream-audio", 256L * 1024 * 1024))
                .also { instance = it }
        }
    }
}
