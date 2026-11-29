package space.ondavi.android

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@OptIn(UnstableApi::class)
internal class ArtworkLoader(
    private val disk: MediaDiskCache,
    private val delegate: BitmapLoader,
    private val downloaded: DownloadedArtwork? = null
) : BitmapLoader {
    private val lock = Any()
    private val pending = mutableMapOf<Uri, SettableFuture<Bitmap>>()
    private val memory = object : LruCache<Uri, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: Uri, value: Bitmap): Int = value.allocationByteCount
    }

    fun cached(uri: Uri): Bitmap? = memory.get(uri)

    override fun supportsMimeType(mimeType: String): Boolean = delegate.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = delegate.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = synchronized(lock) {
        cached(uri)?.let { return Futures.immediateFuture(it) }
        pending[uri]?.let { return Futures.nonCancellationPropagating(it) }
        val result = SettableFuture.create<Bitmap>()
        pending[uri] = result
        load(uri, result, retryCachedFailure = true)
        Futures.nonCancellationPropagating(result)
    }

    suspend fun retainDownloads(uris: Set<Uri>, fetch: Boolean) = withContext(Dispatchers.IO) {
        val store = downloaded ?: return@withContext
        store.retain(uris)
        if (!fetch) return@withContext
        for (uri in uris) {
            ensureActive()
            if (store.contains(uri)) continue
            try {
                val bitmap = suspendCancellableCoroutine<Bitmap> { continuation ->
                    val future = loadBitmap(uri)
                    continuation.invokeOnCancellation { future.cancel(false) }
                    future.addListener({
                        val result = runCatching { Futures.getDone(future) }
                        result.fold(continuation::resume, continuation::resumeWithException)
                    }, MoreExecutors.directExecutor())
                }
                ensureActive()
                store.save(uri, bitmap)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.d("OndaviArtwork", "Could not save a download cover (${error.javaClass.simpleName}).")
            }
        }
    }

    private fun load(uri: Uri, result: SettableFuture<Bitmap>, retryCachedFailure: Boolean) {
        val request = if (downloaded == null || !retryCachedFailure) delegate.loadBitmap(uri)
        else Futures.transformAsync(pinnedReads.submit<Bitmap?> { downloaded.read(uri) }, { bitmap ->
            if (bitmap == null) delegate.loadBitmap(uri) else Futures.immediateFuture(bitmap)
        }, MoreExecutors.directExecutor())
        request.addListener({
            try {
                val bitmap = request.get()
                synchronized(lock) {
                    memory.put(uri, bitmap)
                    pending.remove(uri)
                }
                result.set(bitmap)
            } catch (error: Exception) {
                val retry = retryCachedFailure && runCatching { disk.hasData(uri) }.getOrDefault(false)
                if (retry) {
                    runCatching { disk.remove(uri) }
                    load(uri, result, retryCachedFailure = false)
                } else {
                    synchronized(lock) { pending.remove(uri) }
                    result.setException(if (error is ExecutionException) error.cause ?: error else error)
                }
            }
        }, MoreExecutors.directExecutor())
    }

    companion object {
        private val pinnedReads by lazy { MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor()) }
        @Volatile private var instance: ArtworkLoader? = null

        fun get(context: Context): ArtworkLoader = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(context: Context): ArtworkLoader {
            val disk = MediaDiskCache(context, "artwork", 64L * 1024 * 1024)
            val loader = DataSourceBitmapLoader.Builder(context)
                .setDataSourceFactory(disk.factory(PlaybackSource(context, null)))
                .setMaximumOutputDimension(512)
                .build()
            return ArtworkLoader(disk, loader, DownloadedArtwork(File(context.noBackupFilesDir, "download-artwork")))
        }
    }
}
