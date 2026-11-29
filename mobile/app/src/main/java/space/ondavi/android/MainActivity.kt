package space.ondavi.android

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.BundleListRetriever
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executor

class MainActivity : ComponentActivity() {
    private val source by lazy { createMusicSource() }
    private val playlistSources by lazy { createPlaylistSources(this, source) }
    private val downloads by lazy { OfflineDownloads.get(this) }
    private val network by lazy { NetworkMode.get(this) }
    private val account by lazy { AccountCoordinator.get(this) }
    private val connect by lazy { ConnectCoordinator.get(this) }
    private val recordingAliases by lazy { RecordingAliases.get(this) }
    private val controllerFuture by lazy {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        MediaController.Builder(this, token).buildAsync()
    }
    private var controller by mutableStateOf<MediaController?>(null)
    private var searchJob: Job? = null
    private var fileJob: Job? = null
    private var catalogPlaybackJob: Job? = null
    private var results by mutableStateOf(emptyList<CatalogEntry>())
    private var searching by mutableStateOf(false)
    private var searchStatus by mutableStateOf<String?>(null)
    private var playbackStatus by mutableStateOf<String?>(null)
    private var pendingPlaylistShare by mutableStateOf<String?>(null)
    private var chooseAudioProfile: AccountProfile.Ready? = null

    private val chooseAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val profile = chooseAudioProfile
        chooseAudioProfile = null
        if (uri != null && profile != null && account.readyProfile() == profile) openAudio(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.takeIf { it.containsKey(PICKER_GENERATION) }?.let { state ->
            val id = state.getString(PICKER_ACCOUNT)?.let { UUID.fromString(it) }
            chooseAudioProfile = AccountProfile.Ready(id, state.getLong(PICKER_GENERATION))
        }
        if (savedInstanceState == null) receivePlaylistShare(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        controllerFuture.addListener({
            if (!isDestroyed) {
                controller = runCatching { controllerFuture.get() }.getOrNull()
                if (controller == null) playbackStatus = "The player couldn’t start."
            }
        }, Executor { runOnUiThread(it) })
        lifecycleScope.launch {
            network.state.collect { state ->
                if (state.offline) {
                    searchJob?.cancel()
                    catalogPlaybackJob?.cancel()
                    searching = false
                }
            }
        }
        lifecycleScope.launch {
            account.profile.collect {
                if (it !is AccountProfile.Ready) cancelPlaybackRequests()
            }
        }
        setContent {
            OndaviScreen(
                playerController = controller,
                music = source,
                playlistSources = playlistSources,
                pendingPlaylistShare = pendingPlaylistShare,
                onShareOpened = { pendingPlaylistShare = null },
                results = results,
                searching = searching,
                searchStatus = searchStatus,
                playbackStatus = playbackStatus,
                account = account,
                connect = connect,
                downloads = downloads,
                network = network,
                onSearch = ::search,
                onPlay = ::play,
                onPlayCollection = ::playCollection,
                onEnqueueCollection = ::enqueue,
                onStartRadio = ::startRadio,
                onPlayArtist = ::playArtist,
                onOpenFile = {
                    account.readyProfile()?.let { profile ->
                        chooseAudioProfile = profile
                        chooseAudio.launch(arrayOf("audio/*"))
                    }
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receivePlaylistShare(intent)
    }

    private fun receivePlaylistShare(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && playlistSources != null) {
            val text = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text)?.toString()?.take(16_384)
            if (!text.isNullOrBlank()) pendingPlaylistShare = text
        }
    }

    override fun onStart() {
        super.onStart()
        account.setForeground(true)
        connect.setForeground(true)
        downloads.foreground(true)
    }

    override fun onStop() {
        downloads.foreground(false)
        connect.setForeground(false)
        account.setForeground(false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        chooseAudioProfile?.let { profile ->
            outState.putString(PICKER_ACCOUNT, profile.id?.toString())
            outState.putLong(PICKER_GENERATION, profile.generation)
        }
    }

    private fun search(query: String, kind: CatalogKind?, quick: Boolean) {
        searchJob?.cancel()
        if (network.state.value.offline) return
        val music = source ?: return
        searching = query.isNotBlank()
        searchStatus = null
        results = emptyList()
        if (!searching) return
        searchJob = lifecycleScope.launch {
            try {
                if (quick) delay(300)
                results = if (kind == null) music.searchAcrossKinds(query) else music.search(query, kind)
                recordingAliases.rememberSearchResults(results)
                if (results.isEmpty()) searchStatus = "No ${kind?.label?.lowercase() ?: "results"} found."
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                searchStatus = error.messageForUser("Couldn’t search YouTube Music.")
            } finally {
                if (isActive) searching = false
            }
        }
    }

    private fun play(song: Song, quality: AudioQuality) {
        val player = controller.takeIf { account.readyProfile() != null } ?: return
        cancelPlaybackRequests()
        playbackStatus = null
        if (catalogSongId.matches(song.id) && connect.routeSelection(listOf(song), 0, false)) return
        val available = playableQuality(song, quality) ?: return
        player.setMediaItem(song.queueItem(available))
        player.prepare()
        player.play()
    }

    private fun playCollection(songs: List<Song>, index: Int, shuffled: Boolean, quality: AudioQuality) {
        val player = controller.takeIf { account.readyProfile() != null } ?: return
        cancelPlaybackRequests()
        playbackStatus = null
        if (songs.getOrNull(index)?.id?.matches(catalogSongId) == true &&
            connect.routeSelection(songs, index, shuffled)) return
        setQueue(player, songs, index, shuffled, quality)
    }

    private fun startRadio(seed: Song, quality: AudioQuality) {
        val profile = account.readyProfile() ?: return
        val player = controller ?: return
        val music = source ?: return
        if (network.state.value.offline || !catalogSongId.matches(seed.id)) return
        cancelPlaybackRequests()
        playbackStatus = null
        val original = player.currentMediaItem?.mediaId
        catalogPlaybackJob = lifecycleScope.launch {
            try {
                val related = music.radio(seed.id).take(20)
                if (account.readyProfile() != profile || network.state.value.offline ||
                    player.currentMediaItem?.mediaId != original) return@launch
                if (related.isEmpty()) playbackStatus = "No related songs found for radio."
                else setQueue(player, listOf(seed) + related, 0, false, quality)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                playbackStatus = error.messageForUser("Couldn’t start radio.")
            }
        }
    }

    private fun playArtist(artist: CatalogEntry, popular: List<Song>, quality: AudioQuality) {
        val profile = account.readyProfile() ?: return
        val player = controller ?: return
        val music = source ?: return
        if (network.state.value.offline) return
        cancelPlaybackRequests()
        playbackStatus = null
        val tail = ArtistQueue(UUID.randomUUID().toString(), CatalogLink(artist.id, artist.title))
        if (popular.isNotEmpty()) {
            setQueue(player, popular, 0, false, quality, tail)
            return
        }
        catalogPlaybackJob = lifecycleScope.launch {
            try {
                val release = music.browse(artist.copy(kind = CatalogKind.Discography)).shelves
                    .discographyReleases().firstOrNull()
                val songs = release?.let { music.browse(it).songs }.orEmpty()
                if (account.readyProfile() != profile) return@launch
                if (songs.isEmpty()) playbackStatus = "No playable songs found."
                else setQueue(player, songs, 0, false, quality, tail)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                playbackStatus = error.messageForUser("Couldn’t start artist playback.")
            }
        }
    }

    private fun setQueue(
        player: MediaController, songs: List<Song>, index: Int, shuffled: Boolean, quality: AudioQuality,
        artistQueue: ArtistQueue? = null
    ) {
        val playable = songs.mapIndexedNotNull { position, song ->
            playableQuality(song, quality)?.let { position to song.queueItem(it, artistQueue) }
        }
        if (playable.isEmpty()) return
        val items = playable.map { it.second }
        player.shuffleModeEnabled = shuffled
        if (shuffled) {
            player.setMediaItems(items, true)
        } else {
            player.setMediaItems(items, playable.indexOfFirst { it.first == index }.coerceAtLeast(0), 0L)
        }
        player.prepare()
        player.play()
    }

    @OptIn(UnstableApi::class)
    private fun enqueue(songs: List<Song>, quality: AudioQuality, playNext: Boolean) {
        val player = controller.takeIf { account.readyProfile() != null } ?: return
        val items = songs.mapNotNull { song ->
            playableQuality(song, quality)?.let { song.queueItem(it).toBundleIncludeLocalConfiguration() }
        }
        if (items.isEmpty()) return
        val response = player.sendCustomCommand(ENQUEUE, Bundle().apply {
            putBinder(ITEMS_KEY, BundleListRetriever(items))
            putBoolean(PLAY_NEXT_KEY, playNext)
        })
        response.addListener({
            if (!isDestroyed) {
                val success = runCatching { response.get().resultCode == SessionResult.RESULT_SUCCESS }
                    .getOrDefault(false)
                val message = when {
                    !success -> "Couldn’t add to the queue."
                    playNext -> "Added to play next"
                    else -> "Added to queue"
                }
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
        }, Executor { runOnUiThread(it) })
    }

    private fun openAudio(uri: Uri) {
        val profile = account.readyProfile() ?: return
        val player = controller ?: return
        cancelPlaybackRequests()
        fileJob = lifecycleScope.launch {
            playbackStatus = null
            try {
                val item = withContext(Dispatchers.IO) {
                    val title = contentResolver.query(
                        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                    queueItem(uri, title ?: "Local audio", mimeType = contentResolver.getType(uri))
                }
                if (account.readyProfile() != profile) return@launch
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: SecurityException) {
                    // The document can still play through its temporary grant.
                }
                player.setMediaItem(item)
                player.prepare()
                player.play()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                playbackStatus = error.messageForUser("Couldn’t open this audio file.")
            }
        }
    }

    override fun onDestroy() {
        MediaController.releaseFuture(controllerFuture)
        super.onDestroy()
    }

    private fun playableQuality(song: Song, preferred: AudioQuality): AudioQuality? = when {
        song.isLocal -> preferred
        network.state.value.offline -> {
            val alternatives = recordingAlternatives(song.id, recordingAliases.state.value)
            downloads.state.value.savedQuality(song, preferred, alternatives)
                ?: StreamCache.get(this).savedQuality(song, preferred, alternatives)
        }
        source != null -> preferred
        else -> null
    }

    private fun cancelPlaybackRequests() {
        fileJob?.cancel()
        catalogPlaybackJob?.cancel()
    }

    private fun Exception.messageForUser(fallback: String): String = when (this) {
        is MusicSourceException -> message ?: fallback
        is IOException -> "Couldn’t load the audio or catalog. Check the connection and try again."
        else -> fallback
    }

    private companion object {
        const val PICKER_ACCOUNT = "ondavi.pickerAccount"
        const val PICKER_GENERATION = "ondavi.pickerGeneration"
    }
}
