package space.ondavi.android

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executor

internal enum class DownloadKind { Song, Album, Playlist, LocalPlaylist }

internal data class DownloadGroup(
    val kind: DownloadKind,
    val sourceId: String,
    val title: String,
    val subtitle: String,
    val artwork: Uri?,
    val quality: AudioQuality,
    val songs: List<Song>,
    val cancelled: Boolean = false
) {
    val id: String get() = "${kind.name}:$sourceId:${quality.name}"
    val tracks: Map<String, Song> = songs.associateBy { downloadKey(it, quality) }
}

internal fun downloadKey(song: Song, quality: AudioQuality): String = songUri(song, quality).toString()

internal enum class DownloadStage { Queued, Downloading, Saved, Failed, Removing }

internal data class DownloadTransfer(val stage: DownloadStage, val bytes: Long, val progress: Float)

internal data class OfflineState(
    val groups: List<DownloadGroup> = emptyList(),
    val transfers: Map<String, DownloadTransfer> = emptyMap(),
    val unmeteredOnly: Boolean = false,
    val paused: Boolean = false,
    val forcedOffline: Boolean = false,
    val waitingForNetwork: Boolean = false,
    val ready: Boolean = false,
    val unavailable: Boolean = false
) {
    val bytes: Long get() = transfers.values.sumOf(DownloadTransfer::bytes)

    fun downloaded(group: DownloadGroup): List<Song> = group.songs.filter {
        transfers[downloadKey(it, group.quality)]?.stage == DownloadStage.Saved
    }

    fun savedQuality(song: Song, preferred: AudioQuality, alternatives: List<String> = emptyList()): AudioQuality? {
        val ids = listOf(song.id) + alternatives
        return (listOf(preferred) + AudioQuality.entries.filterNot { it == preferred }).firstOrNull { quality ->
            ids.any { transfers[songUri(it, quality).toString()]?.stage == DownloadStage.Saved }
        }
    }

    fun savedArtwork(): Set<Uri> = buildSet {
        for (group in groups) {
            val songs = downloaded(group)
            if (songs.isEmpty()) continue
            group.artwork?.takeIf { it.scheme == "https" }?.let(::add)
            for (song in songs) song.artwork?.takeIf { it.scheme == "https" }?.let(::add)
        }
    }

    fun allowsCancel(group: DownloadGroup): Boolean =
        !group.cancelled && group.tracks.keys.any {
            transfers[it]?.stage in setOf(null, DownloadStage.Queued, DownloadStage.Downloading)
        }
}

private data class OfflineLibrary(
    val groups: List<DownloadGroup> = emptyList(),
    val unmeteredOnly: Boolean = false,
    val paused: Boolean = false
)

@OptIn(UnstableApi::class)
internal class OfflineDownloads private constructor(private val context: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val updates = Mutex()
    private val file = AtomicFile(File(context.noBackupFilesDir, "offline-library.json"))
    private val database = StandaloneDatabaseProvider(context)
    private val cache = SimpleCache(File(context.noBackupFilesDir, "offline-media"), NoOpCacheEvictor(), database)
    private val lyrics = LyricsRepository.get(context)
    private val source = createMusicSource()
    private val network = NetworkMode.get(context)
    val supported: Boolean get() = source != null
    private val downloadUpstream = PlaybackSource(context, source)
    val manager = DownloadManager(
        context, database, cache, DataSource.Factory { DownloadRangeSource(downloadUpstream.createDataSource()) },
        Executor(Runnable::run)
    ).apply { maxParallelDownloads = 2 }
    private val records = mutableMapOf<String, Download>()
    private val issuedAdds = mutableSetOf<String>()
    private val issuedRemovals = mutableSetOf<String>()
    private val readers = mutableMapOf<String, Int>()
    private val deferredRemovals = mutableSetOf<String>()
    private var library: OfflineLibrary? = null
    private var indexed = false
    private var unavailable = false
    private var progressJob: Job? = null
    private var mayStartService = false
    private val snapshot = MutableStateFlow(OfflineState())
    val state = snapshot.asStateFlow()

    init {
        scope.launch {
            combine(snapshot.filter { it.ready && !it.unavailable }, network.state) { downloads, connection ->
                downloads.savedArtwork() to (!connection.offline && !downloads.paused && !downloads.waitingForNetwork)
            }.distinctUntilChanged().collectLatest { (artwork, fetch) ->
                ArtworkLoader.get(context).retainDownloads(artwork, fetch)
            }
        }
        scope.launch {
            network.state.collect {
                reconcile()
                if (!it.offline) prefetchSavedLyrics()
            }
        }
        manager.addListener(object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) {
                scope.launch { loadIndex() }
            }

            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                val id = download.request.id
                if (download.state != Download.STATE_REMOVING) issuedAdds.remove(id)
                records[id] = download
                if (download.state == Download.STATE_DOWNLOADING || download.state == Download.STATE_COMPLETED) {
                    groupsForLyrics().firstNotNullOfOrNull { group ->
                        group.tracks[id]?.let { group.withAlbumCredit(it) }
                    }?.let(lyrics::prefetch)
                }
                if (finalException != null) Log.w(TAG, "A download failed (${finalException.javaClass.simpleName}).")
                publish()
            }

            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                val id = download.request.id
                issuedRemovals.remove(id)
                records.remove(id)
                reconcile()
            }

            override fun onRequirementsStateChanged(manager: DownloadManager, requirements: Requirements, notMetRequirements: Int) {
                if (notMetRequirements == 0) prefetchSavedLyrics()
                publish()
            }
        })
        scope.launch {
            try {
                library = withContext(Dispatchers.IO) { readLibrary() }
                reconcile()
                prefetchSavedLyrics()
            } catch (error: Exception) {
                Log.w(TAG, "Could not read the download library.", error)
                unavailable = true
                publish()
            }
        }
    }

    fun foreground(active: Boolean) {
        mayStartService = active
        if (active) {
            reconcile()
            prefetchSavedLyrics()
        }
    }

    fun playbackFactory(): DataSource.Factory {
        val factory = CacheDataSource.Factory().setCache(cache)
            .setCacheWriteDataSinkFactory(null)
        return DataSource.Factory {
            val playback = factory.createDataSource()
            object : DataSource by playback {
                private var reading: String? = null

                override fun open(dataSpec: DataSpec): Long {
                    if (isSongUri(dataSpec.uri)) {
                        val id = dataSpec.key ?: dataSpec.uri.toString()
                        synchronized(readers) { readers[id] = (readers[id] ?: 0) + 1 }
                        reading = id
                    }
                    return playback.open(dataSpec)
                }

                override fun close() {
                    try {
                        playback.close()
                    } finally {
                        val id = reading
                        reading = null
                        if (id != null) {
                            val retry = synchronized(readers) {
                                val count = (readers[id] ?: 1) - 1
                                if (count > 0) {
                                    readers[id] = count
                                    false
                                } else {
                                    readers.remove(id)
                                    deferredRemovals.remove(id)
                                }
                            }
                            if (retry) scope.launch { reconcile() }
                        }
                    }
                }
            }
        }
    }

    suspend fun request(group: DownloadGroup) {
        check(supported)
        val songs = group.songs.filter { catalogSongId.matches(it.id) }
        if (songs.isEmpty()) return
        val next = group.copy(songs = songs, cancelled = false)
        change(retry = next.tracks.keys) { existing ->
            existing.copy(groups = listOf(next) + existing.groups.filterNot { it.id == next.id })
        }
    }

    suspend fun cancel(group: DownloadGroup) = change { existing ->
        existing.copy(groups = existing.groups.map { if (it.id == group.id) it.copy(cancelled = true) else it })
    }

    suspend fun remove(group: DownloadGroup) = change { existing ->
        existing.copy(groups = existing.groups.filterNot { it.id == group.id })
    }

    suspend fun setUnmeteredOnly(enabled: Boolean) = change { it.copy(unmeteredOnly = enabled) }
    suspend fun setPaused(enabled: Boolean) = change { it.copy(paused = enabled) }

    private suspend fun change(retry: Set<String> = emptySet(), update: (OfflineLibrary) -> OfflineLibrary) {
        updates.withLock {
            val previous = checkNotNull(library)
            check(indexed && !unavailable)
            val next = update(previous)
            withContext(NonCancellable) {
                if (next != previous) {
                    withContext(Dispatchers.IO) {
                        val stream = file.startWrite()
                        try {
                            stream.write(next.json().toString().encodeToByteArray())
                            file.finishWrite(stream)
                        } catch (error: Exception) {
                            file.failWrite(stream)
                            throw error
                        }
                    }
                    library = next
                }
                reconcile(retry)
            }
        }
    }

    private suspend fun loadIndex() {
        try {
            val saved = withContext(Dispatchers.IO) {
                buildList {
                    manager.downloadIndex.getDownloads().use { rows ->
                        while (rows.moveToNext()) add(rows.download)
                    }
                }
            }
            saved.forEach { records.putIfAbsent(it.request.id, it) }
            val missing = withContext(Dispatchers.IO) {
                saved.filter { it.state == Download.STATE_COMPLETED && !hasBytes(it.request.id) }
            }
            indexed = true
            missing.forEach { download ->
                issuedRemovals.add(download.request.id)
                manager.removeDownload(download.request.id)
            }
            reconcile()
            prefetchSavedLyrics()
        } catch (error: Exception) {
            Log.w(TAG, "Could not open the download index.", error)
            unavailable = true
            publish()
        }
    }

    private fun hasBytes(key: String): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length > 0 && cache.isCached(key, 0, length)
    }

    fun hasOfflineAudio(uri: Uri): Boolean = isSongUri(uri) && hasBytes(uri.toString())

    private fun groupsForLyrics(): List<DownloadGroup> = library?.groups.orEmpty()

    private fun prefetchSavedLyrics() {
        for (group in groupsForLyrics()) for ((key, song) in group.tracks) {
            if (records[key]?.state == Download.STATE_COMPLETED && key !in issuedRemovals) {
                lyrics.prefetch(group.withAlbumCredit(song))
            }
        }
    }

    private fun reconcile(retry: Set<String> = emptySet()) {
        val current = library
        if (!indexed || current == null || unavailable) {
            publish()
            return
        }
        val requirements = Requirements(if (current.unmeteredOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)
        if (requirements != manager.requirements) manager.requirements = requirements
        val paused = current.paused || network.state.value.forcedOffline
        if (paused) manager.pauseDownloads() else if (supported) manager.resumeDownloads()

        val kept = current.groups.flatMap { it.tracks.keys }.toSet()
        val wanted = current.groups.filterNot(DownloadGroup::cancelled).flatMap { it.tracks.keys }.toSet()
        for (id in records.keys + issuedAdds) {
            val stage = records[id]?.state
            if (id !in kept || (id !in wanted && stage != Download.STATE_COMPLETED)) {
                val busy = synchronized(readers) {
                    if (id in readers) {
                        deferredRemovals.add(id)
                        true
                    } else false
                }
                if (!busy && issuedRemovals.add(id)) manager.removeDownload(id)
            }
        }
        if (supported) for (id in wanted) {
            val stage = records[id]?.state
            if (id !in issuedRemovals && (stage == null || stage == Download.STATE_FAILED && id in retry)) {
                if (issuedAdds.add(id)) manager.addDownload(DownloadRequest.Builder(id, id.toUri()).build())
            }
        }
        if (mayStartService && !paused && wanted.any {
                records[it]?.state in setOf(null, Download.STATE_QUEUED, Download.STATE_DOWNLOADING)
            }) {
            // The service attaches the native progress notification and keeps transfers alive off screen.
            runCatching { DownloadService.startForeground(context, OfflineDownloadService::class.java) }
                .onFailure { Log.w(TAG, "Download service could not start (${it.javaClass.simpleName}).") }
        }
        publish()
    }

    private fun publish() {
        val current = library
        snapshot.value = OfflineState(
            groups = current?.groups.orEmpty(),
            transfers = records.mapValues { (_, download) ->
                val stage = when (download.state) {
                    Download.STATE_COMPLETED -> DownloadStage.Saved
                    Download.STATE_FAILED -> DownloadStage.Failed
                    Download.STATE_DOWNLOADING -> DownloadStage.Downloading
                    Download.STATE_REMOVING -> DownloadStage.Removing
                    else -> DownloadStage.Queued
                }
                DownloadTransfer(stage, download.bytesDownloaded, download.percentDownloaded / 100f)
            },
            unmeteredOnly = current?.unmeteredOnly == true,
            paused = current?.paused == true,
            forcedOffline = network.state.value.forcedOffline,
            waitingForNetwork = manager.notMetRequirements != 0,
            ready = indexed && current != null,
            unavailable = unavailable
        )
        if (records.values.any { it.state == Download.STATE_DOWNLOADING }) {
            if (progressJob?.isActive != true) progressJob = scope.launch {
                while (records.values.any { it.state == Download.STATE_DOWNLOADING }) {
                    delay(600)
                    publish()
                }
            }
        }
    }

    private fun readLibrary(): OfflineLibrary {
        val data = try {
            JSONObject(file.readFully().decodeToString())
        } catch (error: FileNotFoundException) {
            if (file.baseFile.exists()) throw error
            return OfflineLibrary()
        }
        return OfflineLibrary(
            groups = data.objects("groups").mapNotNull { entry ->
                val kind = DownloadKind.entries.find { it.name == entry.optString("kind") } ?: return@mapNotNull null
                val quality = AudioQuality.entries.find { it.name == entry.optString("quality") } ?: return@mapNotNull null
                val sourceId = entry.optString("sourceId").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val songs = entry.objects("songs").mapNotNull(JSONObject::song).filter { catalogSongId.matches(it.id) }
                if (songs.isEmpty()) return@mapNotNull null
                DownloadGroup(
                    kind, sourceId, entry.optString("title"), entry.optString("subtitle"),
                    entry.optString("artwork").toUri().takeIf { it.scheme == "https" }, quality, songs,
                    entry.optBoolean("cancelled")
                )
            }.distinctBy(DownloadGroup::id),
            unmeteredOnly = data.optBoolean("unmeteredOnly"),
            paused = data.optBoolean("paused")
        )
    }

    companion object {
        private const val TAG = "OndaviDownloads"
        private var instance: OfflineDownloads? = null

        // Media3's DownloadManager is confined to the main application looper.
        fun get(context: Context): OfflineDownloads = instance ?: OfflineDownloads(context.applicationContext as Application)
            .also { instance = it }
    }
}

private fun DownloadGroup.withAlbumCredit(song: Song): Song {
    if (kind != DownloadKind.Album || song.metadata.album != null) return song
    return song.copy(metadata = song.metadata.copy(album = CatalogLink(sourceId, title)))
}

private fun OfflineLibrary.json() = JSONObject()
    .put("unmeteredOnly", unmeteredOnly).put("paused", paused)
    .put("groups", JSONArray(groups.map {
        JSONObject().put("kind", it.kind.name).put("sourceId", it.sourceId).put("title", it.title)
            .put("subtitle", it.subtitle).put("artwork", it.artwork?.toString()).put("quality", it.quality.name)
            .put("songs", JSONArray(it.songs.map(Song::json))).put("cancelled", it.cancelled)
    }))

private fun JSONObject.objects(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull(array::optJSONObject)
}
