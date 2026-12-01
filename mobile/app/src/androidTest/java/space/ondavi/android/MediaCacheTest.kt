package space.ondavi.android

import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class MediaCacheTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val song = Song("aaaaaaaaaaa", "Song", "Artist")
    private val best = songUri(song, AudioQuality.Best)

    @Test
    fun returningToArtworkReusesMemoryAndDisk() {
        val uri = Uri.parse("https://example.test/cover.png")
        val data = cover()
        val opens = AtomicInteger()
        val release = CountDownLatch(1)
        val upstream = bytes(data) {
            opens.incrementAndGet()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val name = testName()
        var disk = MediaDiskCache(context, name, 1024 * 1024L)
        try {
            val loader = artworkLoader(disk, upstream)
            val first = loader.loadBitmap(uri)
            val second = loader.loadBitmap(uri)
            release.countDown()
            val bitmap = first.get(10, TimeUnit.SECONDS)
            assertSame(bitmap, second.get(10, TimeUnit.SECONDS))
            assertSame(bitmap, loader.cached(uri))
            assertSame(bitmap, loader.loadBitmap(uri).get(10, TimeUnit.SECONDS))
            assertEquals(1, opens.get())

            disk.close()
            disk = MediaDiskCache(context, name, 1024 * 1024L)
            val reopened = artworkLoader(disk, bytes(data) { error("Artwork should load without a network request") })
            assertEquals(24, reopened.loadBitmap(uri).get(10, TimeUnit.SECONDS).width)
        } finally {
            release.countDown()
            disk.close()
            context.cacheDir.resolve(name).deleteRecursively()
        }
    }

    @Test
    fun downloadedArtworkSurvivesCacheEvictionUntilItsLastOwnerIsRemoved() = runBlocking {
        withCache { disk ->
            val directory = context.cacheDir.resolve(testName())
            val songCover = Uri.parse("https://example.test/song.png")
            val groupCover = Uri.parse("https://example.test/album.png")
            val savedSong = song.copy(artwork = songCover)
            val group = DownloadGroup(
                DownloadKind.Album, "album", "Album", "", groupCover, AudioQuality.Best, listOf(savedSong)
            )
            val single = DownloadGroup(
                DownloadKind.Song, song.id, song.title, "", songCover, AudioQuality.Best, listOf(savedSong)
            )
            val saved = OfflineState(groups = listOf(group, single), transfers = mapOf(
                best.toString() to DownloadTransfer(DownloadStage.Saved, 100, 100f)
            ))
            try {
                val store = DownloadedArtwork(directory)
                val loader = artworkLoader(disk, bytes(cover()), store)
                loader.retainDownloads(saved.savedArtwork(), fetch = true)
                assertTrue(store.contains(songCover))
                assertTrue(store.contains(groupCover))
                saved.savedArtwork().forEach(disk::remove)

                val restarted = DownloadedArtwork(directory)
                val offline = artworkLoader(disk, bytes(cover()) { error("Pinned artwork should be local") }, restarted)
                assertEquals(24, offline.loadBitmap(songCover).get(10, TimeUnit.SECONDS).width)
                assertEquals(24, offline.loadBitmap(groupCover).get(10, TimeUnit.SECONDS).width)
                offline.retainDownloads(saved.copy(groups = listOf(single)).savedArtwork(), fetch = false)
                assertTrue(restarted.contains(songCover))
                assertFalse(restarted.contains(groupCover))
                offline.retainDownloads(emptySet(), fetch = false)
                assertFalse(restarted.contains(songCover))
            } finally {
                directory.deleteRecursively()
            }
        }
    }

    @Test
    fun prefersDownloadsAndReplaysStreamCacheWithQualitySeparated() {
        withCache { disk ->
            val saved = bytes(byteArrayOf(1, 2))
            val streamed = byteArrayOf(4, 5, 6)
            val opens = AtomicInteger()
            var downloadAvailable = true
            val media = PlaybackMediaSource(bytes(streamed) { opens.incrementAndGet() }, StreamCache(disk), saved,
                { downloadAvailable && it == best }, {})
            assertArrayEquals(byteArrayOf(1, 2), media.readAll(best))
            assertFalse(disk.hasData(best))
            assertEquals(0, opens.get())
            downloadAvailable = false
            assertArrayEquals(streamed, media.readAll(best))
            assertTrue(disk.isComplete(best))
            assertArrayEquals(streamed, media.readAll(best))
            assertEquals(1, opens.get())
            assertArrayEquals(streamed, media.readAll(songUri(song, AudioQuality.DataSaver)))
            assertEquals(2, opens.get())
        }
    }

    @Test
    fun reusesAnAlternateRecordingOnlyAtTheSelectedQuality() {
        withCache { disk ->
            val alias = song.copy(id = "bbbbbbbbbbb")
            val aliasUri = songUri(alias, AudioQuality.Best)
            var downloaded = true
            val reads = AtomicInteger()
            val media = PlaybackMediaSource(
                bytes(byteArrayOf(6)) { reads.incrementAndGet() }, StreamCache(disk), bytes(byteArrayOf(9)),
                { downloaded && it == aliasUri }, {}, alternatives = { uri -> listOf(songUri(alias, songQuality(uri))) }
            )
            assertArrayEquals(byteArrayOf(9), media.readAll(best))
            assertEquals(0, reads.get())
            downloaded = false
            media.readAll(aliasUri)
            assertArrayEquals(byteArrayOf(6), media.readAll(best))
            assertEquals(1, reads.get())
            media.readAll(songUri(song, AudioQuality.DataSaver))
            assertEquals(2, reads.get())
        }
    }

    @Test
    fun clearingStreamCachePreservesActiveReadsAndDownloadData() = runBlocking {
        withCache { disk ->
            val streamCache = StreamCache(disk)
            val body = ByteArray(128) { it.toByte() }
            val saved = songUri(song.copy(id = "bbbbbbbbbbb"), AudioQuality.Best)
            val media = PlaybackMediaSource(bytes(body), streamCache, bytes(byteArrayOf(9)), { it == saved }, {})
            val active = media.createDataSource()
            try {
                active.open(DataSpec(best))
                val first = ByteArray(1)
                assertEquals(1, active.read(first, 0, first.size))
                val buffered = songUri(song, AudioQuality.DataSaver)
                media.readAll(buffered)
                assertTrue(streamCache.isComplete(buffered))
                streamCache.clear()
                assertFalse(streamCache.isComplete(buffered))
                assertArrayEquals(body.copyOfRange(1, body.size), DataSourceUtil.readToEnd(active))
            } finally {
                active.close()
            }
            assertFalse(disk.hasData(best))
            assertEquals(0L, streamCache.size())
            assertArrayEquals(byteArrayOf(9), media.readAll(saved))
        }
    }

    @Test
    fun desktopTransferStartsPlaybackAtTheTransferredPosition() = runBlocking {
        val message = JSONObject("""{
            "type":"command","command":{
                "kind":"transfer-in","id":"desktop-transfer","from":"desktop-device-0002",
                "target":"android-device-0001","issuedAt":1700000000000,
                "session":{"track":null,"queue":[
                    {"id":"aaaaaaaaaaa","title":"Track A","artist":"Artist","durationSec":180}
                ],"index":0,"position":38.525,"playing":true,"shuffle":false,"repeat":"off"}
            }
        }""")
        val received = ConnectInbox("android-device-0001").receive(message, 1_700_000_000_000, 0)
            as ConnectMessage.Command
        val transfer = received.command.action as ConnectAction.TransferIn
        val queue = requireNotNull(transfer.session.androidQueue())
        assertEquals(38_525L, queue.positionMs)

        val opened = CompletableDeferred<Uri>()
        val audio = wav(seconds = 40)
        val source = DataSource.Factory {
            val fixture = ByteArrayDataSource(audio)
            object : DataSource by fixture {
                override fun open(dataSpec: DataSpec): Long {
                    opened.complete(dataSpec.uri)
                    return fixture.open(dataSpec)
                }
            }
        }
        withContext(Dispatchers.Main) {
            val started = CompletableDeferred<Long>()
            val player = ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(source)).build()
            try {
                player.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) started.complete(player.currentPosition)
                    }
                })
                player.setMediaItems(queue.songs.map { it.queueItem(AudioQuality.Best) }, queue.index, queue.positionMs)
                player.prepare()
                player.playWhenReady = transfer.session.playing
                withTimeout(10_000) {
                    assertEquals(best, opened.await())
                    assertTrue(started.await() in queue.positionMs..queue.positionMs + 500)
                }
            } finally {
                player.release()
            }
        }
    }

    @Test
    fun playerRecoversFromBrokenDownloadAndKeepsQueueAndPosition() = runBlocking {
        withCache { disk ->
            val refreshes = AtomicInteger()
            val fresh = bytes(wav())
            val broken = bytes(ByteArray(128))
            val media = PlaybackMediaSource(fresh, StreamCache(disk), broken, { it == best }, { refreshes.incrementAndGet() })
            withContext(Dispatchers.Main) {
                val player = ExoPlayer.Builder(context)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(media)).build()
                try {
                    val ready = CompletableDeferred<Unit>()
                    player.recoverCachedPlayback(this, media) { false }
                    player.addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_READY) ready.complete(Unit)
                        }
                    })
                    val first = MediaItem.Builder().setMediaId("current").setUri(best).build()
                    val next = MediaItem.Builder().setMediaId("next")
                        .setUri(songUri(song.copy(id = "bbbbbbbbbbb"), AudioQuality.Best)).build()
                    player.setMediaItems(listOf(first, next), 0, 50)
                    player.prepare()
                    withTimeout(10_000) { ready.await() }
                    assertEquals(1, refreshes.get())
                    assertEquals("current", player.currentMediaItem?.mediaId)
                    assertEquals(2, player.mediaItemCount)
                    assertEquals(50L, player.currentPosition)
                    assertFalse(disk.hasData(best))
                    assertFalse(media.hasComplete(best))
                } finally {
                    player.release()
                }
            }
        }
    }

    private fun artworkLoader(
        disk: MediaDiskCache,
        upstream: DataSource.Factory,
        downloaded: DownloadedArtwork? = null
    ): ArtworkLoader = ArtworkLoader(
        disk, DataSourceBitmapLoader.Builder(context).setDataSourceFactory(disk.factory(upstream)).build(), downloaded
    )

    private fun cover(): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private fun bytes(bytes: ByteArray, onOpen: () -> Unit = {}): DataSource.Factory = DataSource.Factory {
        val source = ByteArrayDataSource(bytes)
        object : DataSource by source {
            override fun open(dataSpec: DataSpec): Long {
                onOpen()
                return source.open(dataSpec)
            }
        }
    }

    private fun DataSource.Factory.readAll(uri: Uri): ByteArray {
        val source = createDataSource()
        return try {
            source.open(DataSpec(uri))
            DataSourceUtil.readToEnd(source)
        } finally {
            source.close()
        }
    }

    private fun wav(seconds: Int = 1): ByteArray {
        val size = 16_000 * seconds
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".encodeToByteArray()).putInt(36 + size).put("WAVEfmt ".encodeToByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000)
            .putShort(2).putShort(16).put("data".encodeToByteArray()).putInt(size).array()
    }

    private fun testName() = "media-cache-test-${UUID.randomUUID()}"

    private inline fun withCache(test: (MediaDiskCache) -> Unit) {
        val name = testName()
        val cache = MediaDiskCache(context, name, 1024 * 1024L)
        try {
            test(cache)
        } finally {
            cache.close()
            context.cacheDir.resolve(name).deleteRecursively()
        }
    }
}
