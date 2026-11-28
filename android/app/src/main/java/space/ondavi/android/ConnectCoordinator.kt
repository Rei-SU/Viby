package space.ondavi.android

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.AtomicFile
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal enum class ConnectStatus { SignIn, Offline, Inactive, Connecting, Available, Unavailable }

internal data class ConnectUiState(
    val status: ConnectStatus = ConnectStatus.SignIn,
    val devices: List<ConnectDevice> = emptyList(),
    val remote: ConnectDevice? = null,
    val hasLocalTrack: Boolean = false,
    val busyDeviceId: String? = null,
    val error: String? = null
)

@OptIn(UnstableApi::class)
internal class ConnectCoordinator private constructor(context: Context) : Player.Listener {
    private val account = AccountCoordinator.get(context)
    private val network = NetworkMode.get(context)
    private val preferences = PlaybackPreferences.get(context)
    private val storage = context.getSharedPreferences("connect", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val values = MutableStateFlow(ConnectUiState())
    val state = values.asStateFlow()
    private val deviceId = readDeviceId(AtomicFile(File(context.noBackupFilesDir, "connect-device-id")))
    private var claimAccount: UUID? = null
    private var localClaim = ConnectClaim(deviceId, 0)
    private var seenClaimAt = 0L
    private var inbox = ConnectInbox(deviceId)
    private val peers = ConnectPeers(deviceId)
    private val clock = ConnectDeviceClock()
    private var player: Player? = null
    private var onNext: (() -> Boolean)? = null
    private var activityCount = 0
    private val foreground: Boolean get() = activityCount > 0
    private val connectionLock = Mutex()
    private var target: AccountProfile.Ready? = null
    private var connection: Job? = null
    private var room: Room? = null
    private var pending: PendingConnectHandoff? = null
    private var pendingTimer: Job? = null
    private var intendedPlayback: String? = null
    private var adopting: Job? = null

    init {
        scope.launch {
            combine(account.status, account.profile, network.state) { _, _, _ -> Unit }.collect {
                reconcile()
            }
        }
    }

    fun setForeground(active: Boolean) {
        activityCount = (activityCount + if (active) 1 else -1).coerceAtLeast(0)
        reconcile()
    }

    fun attachPlayer(player: Player, onNext: (() -> Boolean)? = null) {
        if (this.player === player) return
        this.player?.let(::detachPlayer)
        this.player = player
        this.onNext = onNext
        player.addListener(this)
        reconcile()
    }

    fun detachPlayer(player: Player) {
        if (player !== this.player) return
        player.removeListener(this)
        this.player = null
        onNext = null
        reconcile()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        reconcile()
        updateUi(values.value.status)
        room?.changes?.trySend(Unit)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        val ready = signedInProfile() ?: return
        updateClaimAccount(ready.id)
        if (isPlaying && intendedPlayback == null && currentTrack() != null) claimPlayback()
    }

    fun positionMs(device: ConnectDevice): Long = clock.position(device, elapsed(), epoch())

    fun dismissError() {
        values.value = values.value.copy(error = null)
    }

    fun remoteCommand(device: ConnectDevice, action: ConnectAction) {
        val connection = activeRoom() ?: return
        if (peers.devices.none { it.id == device.id }) return
        scope.launch { sendAction(connection, device.id, action) }
    }

    fun routeSelection(songs: List<Song>, index: Int, shuffled: Boolean): Boolean {
        val device = values.value.remote ?: return false
        val connection = activeRoom() ?: return false
        val selected = if (shuffled) songs.filter { catalogSongId.matches(it.id) }.shuffled() else songs
        val session = makeConnectSession(selected, if (shuffled) 0 else index, 0, true, shuffled, player.connectRepeat())
        if (session == null) {
            report("This track can only be played on this device.")
            return true
        }
        scope.launch { sendAction(connection, device.id, ConnectAction.TransferIn(session)) }
        return true
    }

    fun moveTo(device: ConnectDevice) {
        val connection = activeRoom() ?: return
        if (peers.devices.none { it.id == device.id }) return
        val source = player ?: return
        val session = transferSession(source) ?: run {
            report("This track can only be played on this device.")
            return
        }
        scope.launch { sendAction(connection, device.id, ConnectAction.TransferIn(session.copy(playing = true))) }
    }

    fun playHere(device: ConnectDevice) {
        val connection = activeRoom() ?: return
        if (!foreground || pending != null || adopting != null || device.snapshot.track == null) return
        if (peers.devices.none { it.id == device.id }) return
        dismissError()
        val request = PendingConnectHandoff(device.id, UUID.randomUUID().toString(), elapsed())
        pending = request
        values.value = values.value.copy(busyDeviceId = device.id)
        pendingTimer = scope.launch {
            delay(4_000)
            if (pending === request && request.expired(elapsed())) {
                clearPending()
                report("${device.name} did not answer.")
            }
        }
        scope.launch {
            if (!sendAction(connection, device.id, ConnectAction.HandoffRequest(request.requestId)) && pending === request) {
                clearPending()
            }
        }
    }

    private fun signedInProfile(): AccountProfile.Ready? {
        val signedIn = account.status.value as? AndroidAccountStatus.SignedIn ?: return null
        return account.readyProfile()?.takeIf { it.id == signedIn.userId }
    }

    private fun canStartPlayback(): Boolean = foreground || player.isEngaged()

    private fun Player?.isEngaged(): Boolean = this != null && playWhenReady &&
        (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

    private fun eligibleProfile(): AccountProfile.Ready? = signedInProfile()?.takeIf {
        !network.state.value.offline && player != null && (canStartPlayback() || intendedPlayback != null)
    }

    private fun reconcile() {
        val ready = signedInProfile()
        updateClaimAccount(ready?.id)
        val next = eligibleProfile()
        if (target == next && next != null && connection?.isActive == true) return
        connection?.cancel()
        connection = null
        room = null
        target = next
        resetConnection()
        updateUi(when {
            next != null -> ConnectStatus.Connecting
            ready == null -> ConnectStatus.SignIn
            network.state.value.offline -> ConnectStatus.Offline
            else -> ConnectStatus.Inactive
        })
        if (next != null) connection = scope.launch {
            connectionLock.withLock { connect(next) }
        }
    }

    private suspend fun connect(profile: AccountProfile.Ready) {
        val id = requireNotNull(profile.id)
        while (eligibleProfile() == profile) {
            val current = Room(profile, ConnectTransport(account.auth.client, id, deviceId))
            room = current
            try {
                coroutineScope {
                    launch { publishChanges(current) }
                    launch {
                        while (isActive) {
                            delay(if (player?.isPlaying == true) 10_000 else 30_000)
                            current.changes.trySend(Unit)
                        }
                    }
                    current.transport.run(
                        onAvailable = { available -> if (isCurrent(current)) availability(current, available) },
                        onPresence = { presence -> if (isCurrent(current)) updatePresence(presence) },
                        onMessage = { message -> if (activeRoom() === current) receive(current, message) }
                    )
                }
            } catch (_: TimeoutCancellationException) {
                // Restart after the SDK cannot join or reconnect in time.
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A Realtime failure must leave the local player usable.
            } finally {
                if (isCurrent(current)) {
                    room = null
                    resetConnection()
                    updateUi(ConnectStatus.Unavailable)
                }
            }
            delay(3_000)
        }
    }

    private fun updateClaimAccount(id: UUID?) {
        if (claimAccount == id) return
        claimAccount = id
        localClaim = ConnectClaim(deviceId, if (id == null) 0 else storage.getLong(claimKey(id), 0))
        seenClaimAt = 0
        inbox = ConnectInbox(deviceId)
        values.value = ConnectUiState()
    }

    private fun isCurrent(candidate: Room): Boolean = room === candidate && eligibleProfile() == candidate.profile

    private fun activeRoom(): Room? = room?.takeIf { isCurrent(it) && it.transport.available }

    private fun resetConnection() {
        clearPending()
        adopting?.cancel()
        adopting = null
        intendedPlayback = null
        peers.clear()
        clock.observe(emptyList(), elapsed())
    }

    private fun availability(current: Room, available: Boolean) {
        if (available) {
            current.lastPresence = null
            current.changes.trySend(Unit)
        } else resetConnection()
        updateUi(if (available) ConnectStatus.Available else ConnectStatus.Connecting)
    }

    private suspend fun publishChanges(current: Room) {
        for (ignored in current.changes) {
            if (activeRoom() === current) {
                val source = player ?: continue
                val now = elapsed()
                val device = ConnectDevice(deviceId, Build.MODEL.trim().take(80).ifBlank { "Android device" },
                    ANDROID_PLATFORM, snapshot(source))
                try {
                    val presenceAge = current.lastPresence?.let { now - it }
                    if (presenceAge == null || presenceAge >= PRESENCE_INTERVAL_MS) {
                        current.transport.track(device)
                        current.lastPresence = now
                    }
                    current.transport.send(ConnectMessage.State(device))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (activeRoom() === current) {
                        delay(2_000)
                        current.changes.trySend(Unit)
                    }
                }
            }
            delay(900)
        }
    }

    private fun snapshot(source: Player): ConnectSnapshot {
        val track = currentTrack()
        return ConnectSnapshot(track, source.isPlaying && track != null, if (track != null) source.currentPosition else 0,
            source.volume.toDouble(), source.volume == 0f, localClaim.at, epoch())
    }

    private fun currentTrack(): ConnectTrack? {
        val source = player ?: return null
        val track = source.currentMediaItem?.librarySong()?.toConnectTrack() ?: return null
        return if (source.duration > 0) track.copy(durationMs = source.duration) else track
    }

    private fun updatePresence(payloads: List<JSONObject>) {
        peers.presence(payloads)
        refreshPeers()
    }

    private fun refreshPeers() {
        val devices = peers.devices
        clock.observe(devices, elapsed())
        for (device in devices) if (device.snapshot.playing) {
            handleClaim(ConnectClaim(device.id, device.snapshot.claimAt))
        }
        updateUi(values.value.status)
    }

    private fun updateUi(status: ConnectStatus) {
        val devices = peers.devices.sortedWith(compareByDescending<ConnectDevice> { it.snapshot.playing }.thenBy { it.name })
        val hasLocalTrack = currentTrack() != null
        val remote = latestRemoteConnectDevice(devices, localClaim).takeUnless { player?.isPlaying == true && !hasLocalTrack }
        values.value = values.value.copy(status = status, devices = devices, remote = remote, hasLocalTrack = hasLocalTrack)
    }

    private fun receive(current: Room, json: JSONObject) {
        when (val message = inbox.receive(json, epoch(), elapsed())) {
            is ConnectMessage.State -> if (peers.broadcast(message.device)) refreshPeers()
            is ConnectMessage.Claim -> handleClaim(message.claim)
            is ConnectMessage.Command -> handleCommand(current, message.command)
            null -> Unit
        }
    }

    private fun handleClaim(claim: ConnectClaim) {
        seenClaimAt = maxOf(seenClaimAt, claim.at)
        if (claim > localClaim && intendedPlayback == null && player?.isPlaying == true && currentTrack() != null) {
            player?.pause()
        }
    }

    private fun claimPlayback(sourceClaimAt: Long = seenClaimAt) {
        val claim = confirmedConnectClaim(player?.isPlaying == true, localClaim, epoch(), maxOf(sourceClaimAt, seenClaimAt))
            ?: return
        localClaim = claim
        claimAccount?.let { id -> storage.edit { putLong(claimKey(id), claim.at) } }
        updateUi(values.value.status)
        val current = activeRoom() ?: return
        current.changes.trySend(Unit)
        scope.launch { send(current, ConnectMessage.Claim(claim), reportError = false) }
    }

    private fun handleCommand(current: Room, command: ConnectCommandEnvelope) {
        val source = player ?: return
        when (val action = command.action) {
            ConnectAction.Transport.Play -> if (canStartPlayback() && source.mediaItemCount > 0) {
                if (source.playbackState == Player.STATE_IDLE) source.prepare()
                if (source.playbackState == Player.STATE_ENDED) source.seekToDefaultPosition()
                source.play()
            }
            ConnectAction.Transport.Pause -> source.pause()
            ConnectAction.Transport.Next -> {
                if (source.hasNextMediaItem()) source.seekToNextMediaItem() else onNext?.invoke()
            }
            ConnectAction.Transport.Previous -> source.seekToPrevious()
            is ConnectAction.Volume -> source.volume = action.volume.toFloat()
            is ConnectAction.Seek -> if (action.matchesTrack(currentTrack()?.id)) {
                source.seekTo(if (source.duration > 0) action.positionMs.coerceAtMost(source.duration) else action.positionMs)
            }
            is ConnectAction.TransferOut, is ConnectAction.HandoffRequest -> {
                val session = transferSession(source) ?: return
                val requestId = (action as? ConnectAction.HandoffRequest)?.requestId
                scope.launch { sendAction(current, command.from, ConnectAction.TransferIn(session.copy(playing = true), requestId)) }
            }
            is ConnectAction.TransferIn -> receiveTransfer(current, command, action, source)
        }
    }

    private fun transferSession(source: Player): ConnectSession? {
        val order = source.queueIndices()
        return makeConnectSession(
            order.map { source.getMediaItemAt(it).librarySong() }, order.indexOf(source.currentMediaItemIndex),
            source.currentPosition, source.isPlaying, source.shuffleModeEnabled, source.connectRepeat()
        )
    }

    private fun receiveTransfer(current: Room, command: ConnectCommandEnvelope, action: ConnectAction.TransferIn, source: Player) {
        if (adopting != null || (action.session.playing && !canStartPlayback())) return
        if (action.requestId != null) {
            if (pending?.accept(command, elapsed()) != true) return
            pendingTimer?.cancel()
        }
        val queue = action.session.androidQueue()
        if (queue == null) {
            clearPending()
            report("This device could not play the selected track.")
            return
        }
        val items = queue.songs.map { it.queueItem(preferences.state.value.quality) }
        val occurrence = items[queue.index].mediaId
        val origin = peers.devices.firstOrNull { it.id == command.from }
        intendedPlayback = occurrence
        adopting = scope.launch(start = CoroutineStart.LAZY) {
            try {
                source.pause()
                source.setMediaItems(items, queue.index, queue.positionMs)
                if (action.session.shuffle && origin?.platform == ANDROID_PLATFORM && source is ExoPlayer) {
                    source.setQueueOrder(items.indices.toList())
                }
                source.shuffleModeEnabled = action.session.shuffle
                source.repeatMode = when (action.session.repeat) {
                    ConnectRepeat.Off -> Player.REPEAT_MODE_OFF
                    ConnectRepeat.All -> Player.REPEAT_MODE_ALL
                    ConnectRepeat.One -> Player.REPEAT_MODE_ONE
                }
                source.prepare()
                if (action.session.playing) {
                    source.play()
                    val started = withTimeoutOrNull(12_000) { source.awaitConnectPlayback(occurrence) } == true
                    if (!started || activeRoom() !== current) {
                        pauseAttempt(source, occurrence)
                        if (isCurrent(current)) report("Could not start playback here.")
                    } else {
                        val sourceClaimAt = peers.devices.firstOrNull { it.id == command.from }?.snapshot?.claimAt
                            ?: origin?.snapshot?.claimAt ?: 0
                        claimPlayback(sourceClaimAt)
                    }
                }
            } catch (cancelled: CancellationException) {
                pauseAttempt(source, occurrence)
                throw cancelled
            } catch (_: Exception) {
                pauseAttempt(source, occurrence)
                if (isCurrent(current)) report("Could not start playback here.")
            } finally {
                if (intendedPlayback == occurrence) {
                    intendedPlayback = null
                    adopting = null
                    clearPending()
                    current.changes.trySend(Unit)
                    reconcile()
                }
            }
        }
        adopting?.start()
    }

    private fun pauseAttempt(source: Player, occurrence: String) {
        if (player === source && source.currentMediaItem?.mediaId == occurrence) source.pause()
    }

    private suspend fun Player.awaitConnectPlayback(occurrence: String): Boolean {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val observer = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { changes.trySend(Unit) }
        }
        addListener(observer)
        try {
            while (currentMediaItem?.mediaId == occurrence && playerError == null) {
                if (isPlaying) return true
                if (!playWhenReady || playbackState == Player.STATE_ENDED) return false
                changes.receive()
            }
            return false
        } finally {
            removeListener(observer)
        }
    }

    private suspend fun sendAction(current: Room, target: String, action: ConnectAction): Boolean = send(current,
        ConnectMessage.Command(ConnectCommandEnvelope(UUID.randomUUID().toString(), deviceId, target, epoch(), action)))

    private suspend fun send(current: Room, message: ConnectMessage, reportError: Boolean = true): Boolean {
        if (activeRoom() !== current) return false
        return try {
            current.transport.send(message)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (reportError && isCurrent(current)) report("Could not reach the other device.")
            false
        }
    }

    private fun clearPending() {
        pendingTimer?.cancel()
        pendingTimer = null
        pending = null
        values.value = values.value.copy(busyDeviceId = null)
    }

    private fun report(message: String) {
        values.value = values.value.copy(error = message)
    }

    private fun claimKey(account: UUID): String = "claim_${deviceId}_$account"

    private class Room(val profile: AccountProfile.Ready, val transport: ConnectTransport) {
        val changes = Channel<Unit>(Channel.CONFLATED)
        var lastPresence: Long? = null
    }

    companion object {
        private const val ANDROID_PLATFORM = "Android"
        private const val PRESENCE_INTERVAL_MS = 10_000L
        @Volatile private var instance: ConnectCoordinator? = null

        fun get(context: Context): ConnectCoordinator = instance ?: synchronized(this) {
            instance ?: ConnectCoordinator(context.applicationContext).also { instance = it }
        }
    }
}

private fun Player?.connectRepeat(): ConnectRepeat = when (this?.repeatMode) {
    Player.REPEAT_MODE_ALL -> ConnectRepeat.All
    Player.REPEAT_MODE_ONE -> ConnectRepeat.One
    else -> ConnectRepeat.Off
}

private fun readDeviceId(file: AtomicFile): String {
    val saved = runCatching { UUID.fromString(file.readFully().decodeToString()) }.getOrNull()
    if (saved != null) return saved.toString()
    val value = UUID.randomUUID().toString()
    runCatching {
        val stream = file.startWrite()
        try {
            stream.write(value.encodeToByteArray())
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }
    return value
}

private fun elapsed(): Long = SystemClock.elapsedRealtime()
private fun epoch(): Long = System.currentTimeMillis()
