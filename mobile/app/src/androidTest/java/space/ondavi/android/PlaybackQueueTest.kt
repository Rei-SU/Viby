package space.ondavi.android

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class PlaybackQueueTest {
    @Test
    fun clearsUpcomingWithoutMovingCurrentTrack() = runBlocking {
        withQueue(currentIndex = 1) { player ->
            player.clearUpcoming()
            assertQueue(player, listOf("a", "b"), "b")
        }
    }

    @Test
    fun clearsInShuffleOrderWithoutDisturbingEarlierTracks() = runBlocking {
        withQueue(currentIndex = 2) { player ->
            player.setQueueOrder(listOf(3, 0, 2, 4, 1))
            player.shuffleModeEnabled = true
            player.clearUpcoming()
            assertQueue(player, listOf("d", "a", "c"), "c")
        }
    }

    private suspend fun withQueue(currentIndex: Int, test: (ExoPlayer) -> Unit) = withContext(Dispatchers.Main) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val player = ExoPlayer.Builder(context).build()
        try {
            val items = listOf("a", "b", "c", "d", "e").map { id ->
                MediaItem.Builder().setMediaId(id).setUri("content://test/$id").build()
            }
            player.setMediaItems(items, currentIndex, 12_345L)
            test(player)
        } finally {
            player.release()
        }
    }

    private fun assertQueue(player: ExoPlayer, order: List<String>, current: String) {
        assertEquals(order, player.queueIndices().map { player.getMediaItemAt(it).mediaId })
        assertEquals(current, player.currentMediaItem?.mediaId)
        assertEquals(12_345L, player.currentPosition)
    }
}
