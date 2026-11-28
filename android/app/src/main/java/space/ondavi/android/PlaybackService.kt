package space.ondavi.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.BundleListRetriever
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null
    private var sessionStore: PlaybackSessionStore? = null
    private var listeningHistory: ListeningHistory? = null
    private var radioAutoplay: RadioAutoplay? = null
    private var detachPlayback: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        val account = AccountCoordinator.get(this)
        val music = createMusicSource()
        val downloads = OfflineDownloads.get(this)
        val network = NetworkMode.get(this)
        val upstream = PlaybackSource(this, music)
        val playbackMedia = PlaybackMediaSource(
            upstream, StreamCache.get(this), downloads.playbackFactory(),
            downloads::hasOfflineAudio, upstream::invalidate, RecordingAliases.get(this)::alternatives
        )
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(playbackMedia)
            )
            .build()
        player.recoverCachedPlayback(scope, playbackMedia) { network.state.value.offline }
        bindPlaybackAccountSettings(player, account, scope)
        ConnectCoordinator.get(this).attachPlayer(player) { radioAutoplay?.next() == true }
        if (music != null) player.prefetchNextStream(scope, network, playbackMedia, upstream)
        val playbackSessions = PlaybackSessionStore(this, player)
        sessionStore = playbackSessions
        detachPlayback = account.attachPlayback(
            clear = {
                val finalListen = listeningHistory?.close()
                listeningHistory = null
                radioAutoplay?.close()
                radioAutoplay = null
                playbackSessions.close()
                playbackSessions.clearPlayer()
                finalListen
            },
            restore = { profile ->
                playbackSessions.openProfile(profile)
                listeningHistory = ListeningHistory(player, account.library, profile)
                radioAutoplay = music?.let { RadioAutoplay(player, it, PlaybackPreferences.get(this), network, this) }
            }
        )
        scope.launch {
            network.state.map { it.forcedOffline }.distinctUntilChanged().drop(1).collect { offline ->
                val uri = player.currentMediaItem?.localConfiguration?.uri ?: return@collect
                if (offline && isSongUri(uri) && player.playWhenReady) {
                    val saved = withContext(Dispatchers.IO) { playbackMedia.hasComplete(uri) }
                    if (player.currentMediaItem?.localConfiguration?.uri != uri || !network.state.value.offline) {
                        return@collect
                    }
                    if (!saved) player.pause()
                    player.stop()
                    if (saved) player.prepare()
                }
            }
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setBitmapLoader(ArtworkLoader.get(this))
            .setCallback(object : MediaSession.Callback {
                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun onPlayerCommandRequest(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    playerCommand: Int
                ): Int = if (account.readyProfile() == null) SessionError.ERROR_INVALID_STATE else SessionResult.RESULT_SUCCESS

                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    if (controller.uid == applicationInfo.uid) {
                        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                            .add(ENQUEUE).add(RADIO_NEXT).add(MOVE_QUEUE_ITEM).add(CLEAR_UPCOMING).build()
                        result.setAvailableSessionCommands(commands)
                    } else {
                        val commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                            .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                            .remove(Player.COMMAND_SET_MEDIA_ITEM)
                            .build()
                        result.setAvailablePlayerCommands(commands)
                    }
                    return result.build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    command: SessionCommand,
                    args: Bundle
                ): ListenableFuture<SessionResult> {
                    if (controller.uid != applicationInfo.uid) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    if (account.readyProfile() == null) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
                    }
                    if (command == RADIO_NEXT) {
                        val status = if (radioAutoplay?.next() == true) SessionResult.RESULT_SUCCESS
                        else SessionError.ERROR_INVALID_STATE
                        return Futures.immediateFuture(SessionResult(status))
                    }
                    if (command == MOVE_QUEUE_ITEM) {
                        val from = args.getString(FROM_ITEM_KEY)
                        val to = args.getString(TO_ITEM_KEY)
                        val moved = from != null && to != null && player.moveQueuedItem(from, to)
                        val status = if (moved) SessionResult.RESULT_SUCCESS else SessionError.ERROR_BAD_VALUE
                        return Futures.immediateFuture(SessionResult(status))
                    }
                    if (command == CLEAR_UPCOMING) {
                        radioAutoplay?.finishArtistQueue()
                        player.clearUpcoming()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    if (command != ENQUEUE) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                    }
                    val items = args.getBinder(ITEMS_KEY)?.let(BundleListRetriever::getList)
                        ?.map(MediaItem::fromBundle).orEmpty()
                    if (items.isEmpty() || items.any {
                            val uri = it.localConfiguration?.uri
                            uri == null || (uri.scheme != "content" && !isSongUri(uri))
                        }) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                    }
                    player.insertIntoQueue(items, args.getBoolean(PLAY_NEXT_KEY))
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session.takeIf { controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted }

    override fun onTaskRemoved(rootIntent: Intent?) {
        pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        detachPlayback?.invoke()
        detachPlayback = null
        scope.cancel()
        radioAutoplay?.close()
        radioAutoplay = null
        listeningHistory?.close()
        listeningHistory = null
        sessionStore?.close()
        sessionStore = null
        session?.let {
            ConnectCoordinator.get(this).detachPlayer(it.player)
            it.player.release()
            it.release()
        }
        session = null
        super.onDestroy()
    }
}
