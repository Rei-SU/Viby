package space.ondavi.android

import android.net.Uri
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

internal data class ConnectCredit(
    val text: String,
    val artistId: String? = null,
    val albumId: String? = null,
    val artistName: String? = null,
    val entity: String? = null
)

/** Desktop Track fields carried by Connect. Only the summary fields appear in a snapshot. */
internal data class ConnectTrack(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val artistId: String? = null,
    val album: String? = null,
    val thumbnail: String? = null,
    val albumId: String? = null,
    val releaseType: String? = null,
    val videoType: String? = null,
    val sourceId: String? = null,
    val artistParts: List<ConnectCredit> = emptyList()
)

internal data class ConnectSnapshot(
    val track: ConnectTrack?,
    val playing: Boolean,
    val positionMs: Long,
    val volume: Double,
    val muted: Boolean,
    val claimAt: Long,
    val updatedAt: Long
)

internal data class ConnectDevice(val id: String, val name: String, val platform: String, val snapshot: ConnectSnapshot)

internal enum class ConnectRepeat(val wire: String) { Off("off"), All("all"), One("one") }

internal data class ConnectSession(
    val track: ConnectTrack?,
    val queue: List<ConnectTrack>,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
    val shuffle: Boolean,
    val repeat: ConnectRepeat
)

internal sealed interface ConnectAction {
    val kind: String

    enum class Transport(override val kind: String) : ConnectAction {
        Play("play"), Pause("pause"), Next("next"), Previous("previous")
    }

    data class Volume(val volume: Double) : ConnectAction { override val kind = "volume" }
    data class Seek(val trackId: String, val positionMs: Long) : ConnectAction { override val kind = "seek" }
    data class TransferOut(val to: String) : ConnectAction { override val kind = "transfer-out" }
    data class HandoffRequest(val requestId: String) : ConnectAction { override val kind = "handoff-request" }
    data class TransferIn(val session: ConnectSession, val requestId: String? = null) : ConnectAction {
        override val kind = "transfer-in"
    }
}

internal data class ConnectCommandEnvelope(
    val id: String,
    val from: String,
    val target: String,
    val issuedAt: Long,
    val action: ConnectAction
)

internal data class ConnectClaim(val deviceId: String, val at: Long) : Comparable<ConnectClaim> {
    override fun compareTo(other: ConnectClaim): Int = compareValuesBy(this, other, ConnectClaim::at, ConnectClaim::deviceId)
}

internal sealed interface ConnectMessage {
    data class State(val device: ConnectDevice) : ConnectMessage
    data class Claim(val claim: ConnectClaim) : ConnectMessage
    data class Command(val command: ConnectCommandEnvelope) : ConnectMessage
}

internal object ConnectProtocol {
    const val EVENT = "device"
    const val MAX_COMMAND_AGE_MS = 120_000L
    const val MAX_COMMAND_AHEAD_MS = 60_000L
    const val MAX_QUEUE = 100
    private const val MAX_CREDITS = 12
    private const val MAX_SEEK_MS = 86_400_000L

    fun topic(accountId: String): String = "account:$accountId:devices"

    fun encode(message: ConnectMessage): JSONObject = when (message) {
        is ConnectMessage.State -> JSONObject().put("type", "state").put("device", encodeDevice(message.device))
        is ConnectMessage.Claim -> JSONObject().put("type", "claim").put("claim", JSONObject()
            .put("deviceId", message.claim.deviceId).put("at", message.claim.at))
        is ConnectMessage.Command -> JSONObject().put("type", "command").put("command", encodeCommand(message.command))
    }

    fun encodeDevice(device: ConnectDevice): JSONObject = JSONObject()
        .put("id", device.id).put("name", device.name).put("platform", device.platform)
        .put("track", device.snapshot.track?.let { trackJson(it, summary = true) } ?: JSONObject.NULL)
        .put("playing", device.snapshot.playing).put("position", device.snapshot.positionMs.seconds())
        .put("volume", device.snapshot.volume).put("muted", device.snapshot.muted)
        .put("claimAt", device.snapshot.claimAt).put("updatedAt", device.snapshot.updatedAt)

    fun decodeDevice(json: JSONObject): ConnectDevice? {
        val id = json.text("id", 64)?.takeIf { it.length >= 8 } ?: return null
        val name = json.text("name", 80) ?: return null
        val platform = json.text("platform", 20) ?: return null
        val position = json.finite("position")?.milliseconds() ?: return null
        val volume = json.finite("volume")?.coerceIn(0.0, 1.0) ?: return null
        val claimAt = json.finite("claimAt")?.coerceAtLeast(0.0)?.toLong() ?: return null
        val updatedAt = json.finite("updatedAt")?.coerceAtLeast(0.0)?.toLong() ?: return null
        val track = if (json.isNull("track")) null else {
            json.optJSONObject("track")?.let { decodeTrack(it, summary = true) } ?: return null
        }
        return ConnectDevice(id, name, platform, ConnectSnapshot(
            track, json.opt("playing") == true, position, volume, json.opt("muted") == true, claimAt, updatedAt
        ))
    }

    fun decode(json: JSONObject, selfId: String, nowEpochMs: Long): ConnectMessage? {
        return when (json.opt("type") as? String) {
            "state" -> json.optJSONObject("device")?.let(::decodeDevice)?.takeIf { it.id != selfId }
                ?.let(ConnectMessage::State)
            "claim" -> json.optJSONObject("claim")?.let { claim ->
                val id = claim.text("deviceId", 64)?.takeIf { it != selfId } ?: return null
                val at = claim.finite("at")?.coerceAtLeast(0.0)?.toLong() ?: return null
                ConnectMessage.Claim(ConnectClaim(id, at))
            }
            "command" -> json.optJSONObject("command")?.let { decodeCommand(it, selfId, nowEpochMs) }
                ?.let(ConnectMessage::Command)
            else -> null
        }
    }

    private fun encodeCommand(command: ConnectCommandEnvelope): JSONObject = JSONObject()
        .put("id", command.id).put("from", command.from).put("target", command.target)
        .put("issuedAt", command.issuedAt).put("kind", command.action.kind).apply {
            when (val action = command.action) {
                is ConnectAction.Transport -> Unit
                is ConnectAction.Volume -> put("volume", action.volume.coerceIn(0.0, 1.0))
                is ConnectAction.Seek -> put("trackId", action.trackId)
                    .put("position", action.positionMs.coerceIn(0L, MAX_SEEK_MS).seconds())
                is ConnectAction.TransferOut -> put("to", action.to)
                is ConnectAction.HandoffRequest -> put("requestId", action.requestId)
                is ConnectAction.TransferIn -> put("session", sessionJson(action.session)).put("requestId", action.requestId)
            }
        }

    private fun decodeCommand(json: JSONObject, selfId: String, nowEpochMs: Long): ConnectCommandEnvelope? {
        if (json.opt("target") != selfId) return null
        val id = json.text("id", 64) ?: return null
        val from = json.text("from", 64) ?: return null
        val timestamp = json.finite("issuedAt") ?: return null
        if (timestamp < nowEpochMs.toDouble() - MAX_COMMAND_AGE_MS ||
            timestamp > nowEpochMs.toDouble() + MAX_COMMAND_AHEAD_MS) return null
        val action = when (val kind = json.opt("kind") as? String) {
            "play", "pause", "next", "previous" -> ConnectAction.Transport.entries.first { it.kind == kind }
            "volume" -> ConnectAction.Volume(json.finite("volume")?.coerceIn(0.0, 1.0) ?: return null)
            "seek" -> ConnectAction.Seek(
                json.text("trackId", 64) ?: return null,
                json.finite("position")?.milliseconds()?.coerceAtMost(MAX_SEEK_MS) ?: return null
            )
            "transfer-out" -> ConnectAction.TransferOut(json.text("to", 64) ?: return null)
            "handoff-request" -> {
                if (from == selfId) return null
                ConnectAction.HandoffRequest(json.text("requestId", 64) ?: return null)
            }
            "transfer-in" -> {
                if (from == selfId) return null
                val session = json.optJSONObject("session")?.let(::decodeSession) ?: return null
                val request = json.text("requestId", 64)
                if (json.has("requestId") && request == null) return null
                ConnectAction.TransferIn(session, request)
            }
            else -> return null
        }
        return ConnectCommandEnvelope(id, from, selfId, timestamp.toLong(), action)
    }

    fun decodeSession(json: JSONObject): ConnectSession? {
        val track = if (json.isNull("track")) null else {
            json.optJSONObject("track")?.let(::decodeTrack) ?: return null
        }
        val source = json.optJSONArray("queue") ?: return null
        val count = minOf(source.length(), MAX_QUEUE)
        val wireIndex = json.finite("index")?.toInt()?.coerceIn(0, (count - 1).coerceAtLeast(0)) ?: return null
        val rows = (0 until count).mapNotNull { index ->
            source.optJSONObject(index)?.let(::decodeTrack)?.let { IndexedValue(index, it) }
        }
        val queue = rows.map(IndexedValue<ConnectTrack>::value)
        if (queue.isEmpty() && track == null) return null
        val index = if (queue.isEmpty()) 0 else {
            rows.indexOfFirst { it.index == wireIndex }.takeIf { it >= 0 } ?: return null
        }
        val position = json.finite("position")?.milliseconds() ?: return null
        val repeat = ConnectRepeat.entries.firstOrNull { it.wire == json.opt("repeat") } ?: ConnectRepeat.Off
        return ConnectSession(track, queue, index, position, json.opt("playing") != false, json.opt("shuffle") == true, repeat)
    }

    private fun sessionJson(session: ConnectSession): JSONObject {
        val start = if (session.queue.isEmpty()) 0 else {
            (session.index.coerceAtLeast(0) - 20).coerceIn(0, (session.queue.size - MAX_QUEUE).coerceAtLeast(0))
        }
        val queue = session.queue.drop(start).take(MAX_QUEUE)
        val index = (session.index - start).coerceIn(0, queue.lastIndex.coerceAtLeast(0))
        return JSONObject()
            .put("track", session.track?.let(::trackJson) ?: JSONObject.NULL)
            .put("queue", JSONArray(queue.map(::trackJson))).put("index", index)
            .put("position", session.positionMs.seconds()).put("playing", session.playing)
            .put("shuffle", session.shuffle).put("repeat", session.repeat.wire)
    }

    private fun decodeTrack(json: JSONObject, summary: Boolean = false): ConnectTrack? {
        val id = json.text("id", 64) ?: return null
        val title = json.text("title", 300) ?: return null
        val artist = json.text("artist", 300) ?: return null
        val duration = json.finite("durationSec")?.milliseconds() ?: return null
        val track = ConnectTrack(id, title, artist, duration, json.text("artistId", 64), json.text("album", 300),
            json.text("thumbnail", 2000))
        if (summary) return track
        val parts = json.optJSONArray("artistParts")
        return track.copy(
            albumId = json.text("albumId", 64), releaseType = json.text("releaseType", 40),
            videoType = (json.opt("videoType") as? String)?.takeIf { it in listOf("audio", "video", "ugc") },
            sourceId = json.text("sourceId", 64),
            artistParts = if (parts == null) emptyList() else (0 until minOf(parts.length(), MAX_CREDITS)).mapNotNull { index ->
                val part = parts.optJSONObject(index) ?: return@mapNotNull null
                val name = part.text("text", 200) ?: return@mapNotNull null
                ConnectCredit(name, part.text("artistId", 64), part.text("albumId", 64), part.text("artistName", 200),
                    (part.opt("entity") as? String)?.takeIf { it == "artist" || it == "album" })
            }
        )
    }

    private fun trackJson(track: ConnectTrack, summary: Boolean = false): JSONObject = JSONObject()
        .put("id", track.id).put("title", track.title).put("artist", track.artist).put("durationSec", track.durationMs.seconds())
        .put("artistId", track.artistId).put("album", track.album).put("thumbnail", track.thumbnail).apply {
            if (!summary) {
                put("albumId", track.albumId).put("releaseType", track.releaseType).put("videoType", track.videoType)
                    .put("sourceId", track.sourceId)
                if (track.artistParts.isNotEmpty()) put("artistParts", JSONArray(track.artistParts.take(MAX_CREDITS).map {
                    JSONObject().put("text", it.text).put("artistId", it.artistId).put("albumId", it.albumId)
                        .put("artistName", it.artistName).put("entity", it.entity)
                }))
            }
        }
}

/** Build a transfer without exposing private document URIs. An unplayable current track blocks the handoff. */
internal fun makeConnectSession(
    queue: List<Song?>, index: Int, positionMs: Long, playing: Boolean, shuffle: Boolean, repeat: ConnectRepeat
): ConnectSession? {
    val current = queue.getOrNull(index)?.toConnectTrack() ?: return null
    val tracks = queue.mapIndexedNotNull { at, song -> song?.toConnectTrack()?.let { IndexedValue(at, it) } }
    return ConnectSession(current, tracks.map(IndexedValue<ConnectTrack>::value), tracks.indexOfFirst { it.index == index },
        positionMs, playing, shuffle, repeat)
}

internal fun Song.toConnectTrack(): ConnectTrack? {
    if (!catalogSongId.matches(id)) return null
    val credits = metadata.artists.map { credit ->
        ConnectCredit(credit.title, artistId = credit.id.takeIf(String::isNotBlank), entity = "artist")
    }
    return ConnectTrack(
        id, title.ifBlank { "Audio" }, artist.ifBlank { "Unknown artist" }, metadata.durationMs ?: 0L,
        artistId = credits.firstOrNull()?.artistId,
        album = metadata.album?.title,
        thumbnail = artwork?.takeIf { it.scheme == "https" }?.toString(),
        albumId = metadata.album?.id?.takeIf(String::isNotBlank),
        videoType = when (metadata.recordingKind) {
            RecordingKind.Audio -> "audio"
            RecordingKind.MusicVideo -> "video"
            RecordingKind.Upload -> "ugc"
            null -> null
        },
        artistParts = credits
    )
}

internal fun ConnectTrack.toAndroidSong(): Song? {
    if (!catalogSongId.matches(id)) return null
    val link = album?.let { CatalogLink(albumId.orEmpty(), it) }
    val credits = artistParts.mapNotNull { part ->
        if (part.entity == "artist" || part.artistId != null) CatalogLink(part.artistId.orEmpty(), part.text) else null
    }.ifEmpty { artistId?.let { listOf(CatalogLink(it, artist)) }.orEmpty() }
    return Song(id, title, artist, androidArtwork(), metadata = TrackMetadata(
        album = link, artists = credits, durationMs = durationMs.takeIf { it > 0 },
        recordingKind = when (videoType) {
            "audio" -> RecordingKind.Audio
            "video" -> RecordingKind.MusicVideo
            "ugc" -> RecordingKind.Upload
            else -> null
        }
    ))
}

internal fun ConnectTrack.androidArtwork(): Uri? = thumbnail?.toUri()?.takeIf {
    it.scheme == "https" && !it.host.isNullOrBlank()
}

internal data class ConnectAndroidQueue(val songs: List<Song>, val index: Int, val positionMs: Long)

internal fun ConnectSession.androidQueue(): ConnectAndroidQueue? {
    val tracks = queue.ifEmpty { listOfNotNull(track) }
    val current = tracks.getOrNull(index)?.toAndroidSong() ?: return null
    val rows = tracks.mapIndexedNotNull { i, item -> item.toAndroidSong()?.let { IndexedValue(i, it) } }
    val position = current.metadata.durationMs?.let { positionMs.coerceIn(0L, it) } ?: positionMs.coerceAtLeast(0L)
    return ConnectAndroidQueue(rows.map(IndexedValue<Song>::value), rows.indexOfFirst { it.index == index }, position)
}

/** Replay protection lasts for the entire period a command can still pass the epoch-age check. */
internal class ConnectInbox(private val selfId: String) {
    private val commands = linkedMapOf<Pair<String, String>, Long>()

    @Synchronized
    fun receive(json: JSONObject, nowEpochMs: Long, elapsedMs: Long): ConnectMessage? {
        val message = ConnectProtocol.decode(json, selfId, nowEpochMs) ?: return null
        if (message !is ConnectMessage.Command) return message
        val replayWindow = ConnectProtocol.MAX_COMMAND_AGE_MS + ConnectProtocol.MAX_COMMAND_AHEAD_MS
        val iterator = commands.entries.iterator()
        while (iterator.hasNext()) {
            if (elapsedMs - iterator.next().value > replayWindow) iterator.remove() else break
        }
        val key = message.command.from to message.command.id
        if (key in commands || commands.size >= MAX_REMEMBERED_COMMANDS) return null
        commands[key] = elapsedMs
        return message
    }

    private companion object {
        const val MAX_REMEMBERED_COMMANDS = 4_096
    }
}

/** Called for each Realtime Presence sync and state broadcast on an account's channel. */
internal class ConnectPeers(private val selfId: String) {
    private var current = mutableMapOf<String, ConnectDevice>()
    val devices: List<ConnectDevice> get() = current.values.toList()

    fun presence(payloads: List<JSONObject>) {
        val peers = mutableMapOf<String, ConnectDevice>()
        for (payload in payloads) {
            val device = ConnectProtocol.decodeDevice(payload)?.takeIf { it.id != selfId } ?: continue
            val previous = peers[device.id] ?: current[device.id]
            peers[device.id] = if (previous == null || device.snapshot.updatedAt >= previous.snapshot.updatedAt) {
                device
            } else previous
        }
        current = peers
    }

    fun broadcast(device: ConnectDevice): Boolean {
        if (device.id == selfId) return false
        val previous = current[device.id]
        if (previous != null && device.snapshot.updatedAt < previous.snapshot.updatedAt) return false
        current[device.id] = device
        return true
    }

    fun clear() {
        current.clear()
    }
}

internal fun latestRemoteConnectDevice(devices: List<ConnectDevice>, local: ConnectClaim): ConnectDevice? = devices
    .filter { it.id != local.deviceId && it.snapshot.track != null && ConnectClaim(it.id, it.snapshot.claimAt) > local }
    .maxWithOrNull(compareBy<ConnectDevice> { it.snapshot.claimAt }.thenBy { it.id })

/** The returned claim can only be issued after a successful player start. */
internal fun confirmedConnectClaim(
    started: Boolean,
    local: ConnectClaim,
    nowEpochMs: Long,
    sourceClaimAt: Long
): ConnectClaim? = if (!started) null else {
    val previous = maxOf(local.at, sourceClaimAt).coerceAtMost(Long.MAX_VALUE - 1)
    ConnectClaim(local.deviceId, maxOf(nowEpochMs, previous + 1))
}

internal fun ConnectAction.Seek.matchesTrack(currentTrackId: String?): Boolean = currentTrackId == trackId

internal class PendingConnectHandoff(val deviceId: String, val requestId: String, startedAtElapsedMs: Long) {
    private val deadline = startedAtElapsedMs + 4_000
    private var accepted = false

    fun accept(command: ConnectCommandEnvelope, elapsedMs: Long): Boolean {
        val transfer = command.action as? ConnectAction.TransferIn ?: return false
        if (accepted || elapsedMs >= deadline || command.from != deviceId || transfer.requestId != requestId) return false
        accepted = true
        return true
    }

    fun expired(elapsedMs: Long): Boolean = !accepted && elapsedMs >= deadline
}

/** Estimates remote epoch time using a local monotonic clock, including across wall-clock changes. */
internal class ConnectDeviceClock {
    private data class Estimate(val lastSeen: Long, val offset: Double)
    private val estimates = mutableMapOf<String, Estimate>()

    fun observe(devices: List<ConnectDevice>, elapsedMs: Long) {
        val live = mutableSetOf<String>()
        for (device in devices) {
            live.add(device.id)
            val previous = estimates[device.id]
            val timestamp = device.snapshot.updatedAt
            if (previous != null && timestamp <= previous.lastSeen) continue
            val candidate = elapsedMs.toDouble() - timestamp
            val offset = if (previous == null || candidate <= previous.offset) candidate
            else previous.offset + (candidate - previous.offset) * 0.05
            estimates[device.id] = Estimate(timestamp, offset)
        }
        estimates.keys.retainAll(live)
    }

    fun stamp(deviceId: String, elapsedMs: Long, nowEpochMs: Long): Long =
        estimates[deviceId]?.let { (elapsedMs - it.offset).roundToLong() } ?: nowEpochMs

    fun position(device: ConnectDevice, elapsedMs: Long, nowEpochMs: Long): Long {
        val snapshot = device.snapshot
        if (!snapshot.playing) return snapshot.positionMs
        val elapsed = (stamp(device.id, elapsedMs, nowEpochMs) - snapshot.updatedAt).coerceAtLeast(0L)
        return snapshot.advancedPosition(elapsed)
    }
}

/** Advance a locally measured sample before advertising it, even when the wall clock jumps. */
internal fun ConnectSnapshot.advance(sampleElapsedMs: Long, elapsedMs: Long): ConnectSnapshot {
    if (!playing || elapsedMs <= sampleElapsedMs) return this
    val elapsed = elapsedMs - sampleElapsedMs
    return copy(positionMs = advancedPosition(elapsed), updatedAt = updatedAt.saturatingAdd(elapsed))
}

private fun ConnectSnapshot.advancedPosition(elapsedMs: Long): Long {
    val advanced = positionMs.saturatingAdd(elapsedMs)
    val duration = track?.durationMs ?: 0L
    return if (duration > 0) minOf(advanced, duration) else advanced
}

private fun Long.saturatingAdd(positive: Long): Long = if (this > Long.MAX_VALUE - positive) Long.MAX_VALUE else this + positive
private fun JSONObject.text(key: String, max: Int): String? = (opt(key) as? String)?.trim()?.take(max)?.takeIf(String::isNotEmpty)
private fun JSONObject.finite(key: String): Double? = (opt(key) as? Number)?.toDouble()?.takeIf(Double::isFinite)
private fun Double.milliseconds(): Long = (coerceAtLeast(0.0) * 1_000).roundToLong()
private fun Long.seconds(): Double = coerceAtLeast(0L) / 1_000.0
