package space.ondavi.android

import android.os.Handler
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

internal class ListeningHistory(
    private val player: Player,
    private val library: LocalLibrary,
    private val profile: UUID?
) : Player.Listener {
    private val handler = Handler(player.applicationLooper)
    private val check = Runnable { refresh() }
    private var song: Song? = player.currentMediaItem?.librarySong()
    private var occurrenceId = player.currentMediaItem?.mediaId
    private var elapsed = 0L
    private var startedAt: Long? = null
    private var entry: ListeningEntry? = null
    private var recordedMs = 0L
    private var pendingWrite: Job? = null

    init {
        player.addListener(this)
        refresh()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val id = mediaItem?.mediaId
        if (id == occurrenceId && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        checkpoint()
        occurrenceId = id
        song = mediaItem?.librarySong()
        elapsed = 0
        entry = null
        recordedMs = 0
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) refresh()
    }

    private fun refresh() {
        checkpoint()
        handler.removeCallbacks(check)
        if (player.isPlaying && song != null) {
            startedAt = SystemClock.elapsedRealtime()
            val delay = if (elapsed < 30_000) 30_000 - elapsed else 30_000
            handler.postDelayed(check, delay)
        }
    }

    private fun checkpoint() {
        startedAt?.let { elapsed += SystemClock.elapsedRealtime() - it }
        startedAt = null
        val played = song ?: return
        if (elapsed < 30_000 || elapsed <= recordedMs) return
        val record = (entry ?: ListeningEntry(UUID.randomUUID().toString(), played, System.currentTimeMillis()))
            .copy(listenedMs = elapsed)
        entry = record
        recordedMs = elapsed
        val previousWrite = pendingWrite
        pendingWrite = writes.launch {
            try {
                previousWrite?.join()
                library.recordListen(record, profile)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("OndaviLibrary", "Couldn’t save listening history", error)
            }
        }
    }

    fun close(): Job? {
        player.removeListener(this)
        handler.removeCallbacks(check)
        checkpoint()
        return pendingWrite
    }

    companion object {
        private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
