package space.ondavi.android

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class AccountPlaybackProfileTest {
    @Test
    fun switchingProfilesRestoresOnlyTheSelectedQueuePaused() = runBlocking {
        withContext(Dispatchers.Main) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val first = UUID.randomUUID()
            val second = UUID.randomUUID()
            val player = ExoPlayer.Builder(context).build()
            val sessions = PlaybackSessionStore(context, player)
            try {
                sessions.openProfile(first)
                player.setMediaItem(queueItem("content://test/first".toUri(), "First", id = "first"), 42_000)
                player.repeatMode = Player.REPEAT_MODE_ONE
                player.playWhenReady = true
                sessions.close()
                sessions.clearPlayer()

                sessions.openProfile(second)
                assertEquals(0, player.mediaItemCount)
                assertEquals(Player.REPEAT_MODE_OFF, player.repeatMode)
                assertFalse(player.playWhenReady)
                player.setMediaItem(queueItem("content://test/second".toUri(), "Second", id = "second"), 15_000)
                sessions.close()
                sessions.clearPlayer()

                sessions.openProfile(first)
                assertEquals("first", player.currentMediaItem?.mediaId)
                assertEquals(42_000L, player.currentPosition)
                assertEquals(Player.REPEAT_MODE_ONE, player.repeatMode)
                assertFalse(player.playWhenReady)
                sessions.close()
                sessions.clearPlayer()

                sessions.openProfile(second)
                assertEquals("second", player.currentMediaItem?.mediaId)
                assertEquals(15_000L, player.currentPosition)
            } finally {
                sessions.close()
                player.release()
                context.deleteSharedPreferences("playback-$first")
                context.deleteSharedPreferences("playback-$second")
            }
        }
    }
}
