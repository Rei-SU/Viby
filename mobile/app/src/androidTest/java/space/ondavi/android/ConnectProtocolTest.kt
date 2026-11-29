package space.ondavi.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectProtocolTest {
    private val local = "android-device-0001"
    private val peer = "desktop-device-0002"
    private val epoch = 1_700_000_000_000L
    private val track = ConnectTrack("aaaaaaaaaaa", "Track", "Artist", 240_250, artistId = "UCartist")

    @Test
    fun desktopStateUsesSecondsForPlaybackAndEpochMillisecondsForClaims() {
        val incoming = JSONObject("""{
            "type":"state","device":{
                "id":"desktop-device-0002","name":"Desktop","platform":"Windows",
                "track":{"id":"aaaaaaaaaaa","title":"Track","artist":"Artist","artistId":"UCartist",
                    "durationSec":240.25,"album":"An album","albumId":"MPREnotASummaryField"},
                "position":38.525,"volume":0.6,"muted":false,"playing":true,
                "claimAt":1700000000000,"updatedAt":1700000000100
            }
        }""")
        val device = (ConnectProtocol.decode(incoming, local, epoch) as ConnectMessage.State).device
        assertEquals(38_525L, device.snapshot.positionMs)
        assertEquals(240_250L, device.snapshot.track?.durationMs)
        assertEquals(epoch, device.snapshot.claimAt)
        assertEquals(epoch + 100, device.snapshot.updatedAt)
        assertNull(device.snapshot.track?.albumId)
        val wire = ConnectProtocol.encode(ConnectMessage.State(device)).getJSONObject("device")
        assertEquals(38.525, wire.getDouble("position"), 0.0001)
        assertEquals(240.25, wire.getJSONObject("track").getDouble("durationSec"), 0.0001)
        assertFalse(wire.has("snapshot"))
        assertEquals("account:account-id:devices", ConnectProtocol.topic("account-id"))
        assertEquals("device", ConnectProtocol.EVENT)
    }

    @Test
    fun commandInboxRejectsReplayWrongTargetAgeAndMalformedValues() {
        val inbox = ConnectInbox(local)
        val message = command(ConnectAction.Seek(track.id, 2_250))
        val wire = ConnectProtocol.encode(ConnectMessage.Command(message))
        assertEquals(ConnectMessage.Command(message), inbox.receive(wire, epoch, 100))
        assertNull(inbox.receive(wire, epoch + 100, 200))
        val seek = message.action as ConnectAction.Seek
        assertTrue(seek.matchesTrack(track.id))
        assertFalse(seek.matchesTrack("bbbbbbbbbbb"))

        fun decode(command: ConnectCommandEnvelope) = ConnectProtocol.decode(
            ConnectProtocol.encode(ConnectMessage.Command(command)), local, epoch
        )
        assertNull(decode(message.copy(target = peer)))
        assertNull(decode(message.copy(issuedAt = epoch - ConnectProtocol.MAX_COMMAND_AGE_MS - 1)))
        assertNull(decode(message.copy(issuedAt = epoch + ConnectProtocol.MAX_COMMAND_AHEAD_MS + 1)))
        assertNotNull(decode(message.copy(issuedAt = epoch - ConnectProtocol.MAX_COMMAND_AGE_MS)))
        wire.getJSONObject("command").put("position", "2.25")
        assertNull(ConnectProtocol.decode(wire, local, epoch))
    }

    @Test
    fun handoffWindowKeepsTheSelectedOccurrenceAndFullTrackWireFields() {
        val selected = track.copy(albumId = "MPREalbum", videoType = "audio", sourceId = "bbbbbbbbbbb",
            artistParts = listOf(ConnectCredit("Guest", artistId = "UCguest", entity = "artist")))
        val queue = List(140) { index -> if (index == 131) selected else track.copy(title = "Song $index") }
        val session = ConnectSession(selected, queue, 131, 23_721, true, true, ConnectRepeat.One)
        val transfer = command(ConnectAction.TransferIn(session, "request-1"))
        val wire = ConnectProtocol.encode(ConnectMessage.Command(transfer))
        val body = wire.getJSONObject("command").getJSONObject("session")
        assertEquals(100, body.getJSONArray("queue").length())
        assertEquals(91, body.getInt("index"))
        assertEquals("MPREalbum", body.getJSONObject("track").getString("albumId"))
        assertEquals("bbbbbbbbbbb", body.getJSONObject("track").getString("sourceId"))
        val decoded = (ConnectProtocol.decode(wire, local, epoch) as ConnectMessage.Command).command.action
            as ConnectAction.TransferIn
        assertEquals(selected, decoded.session.queue[decoded.session.index])
        assertEquals(23_721L, decoded.session.positionMs)
        assertEquals(ConnectRepeat.One, decoded.session.repeat)
        assertEquals("request-1", decoded.requestId)

        val raw = body.getJSONArray("queue")
        val altered = JSONArray().put(JSONObject())
        for (index in 1 until raw.length()) altered.put(raw.getJSONObject(index))
        body.put("queue", altered)
        val filtered = ConnectProtocol.decodeSession(body) ?: error("The current row is valid")
        assertEquals(selected, filtered.queue[filtered.index])
        body.put("index", 0)
        assertNull(ConnectProtocol.decodeSession(body))
    }

    @Test
    fun transferDropsPrivateDocumentUrisButKeepsTheCurrentSong() {
        val document = Song("content://music/private", "Private", "Artist")
        val song = Song(track.id, track.title, track.artist, metadata = TrackMetadata(durationMs = track.durationMs))
        val session = makeConnectSession(listOf(document, song), 1, 500, true, false, ConnectRepeat.Off)
            ?: error("The current song is transferable")
        assertEquals(listOf(track.id), session.queue.map(ConnectTrack::id))
        assertEquals(0, session.index)
        assertEquals(listOf(song), session.androidQueue()?.songs)
        assertNull(makeConnectSession(listOf(document, song), 0, 0, true, false, ConnectRepeat.Off))
        assertNull(session.copy(track = ConnectTrack(document.id, document.title, document.artist, 0), queue = emptyList())
            .androidQueue())
    }

    @Test
    fun confirmsHandoffOnlyAfterMatchingResponseAndActualPlayback() {
        val session = ConnectSession(track, listOf(track), 0, 0, true, false, ConnectRepeat.Off)
        val pending = PendingConnectHandoff(peer, "request-1", 100)
        val response = command(ConnectAction.TransferIn(session, "request-1"))
        assertFalse(pending.accept(response.copy(from = "different-device"), 101))
        assertFalse(pending.accept(response.copy(action = ConnectAction.TransferIn(session, "different-request")), 101))
        assertTrue(pending.accept(response, 102))
        assertFalse(pending.accept(response, 103))
        assertFalse(pending.expired(4_101))
        val timeout = PendingConnectHandoff(peer, "request-1", 100)
        assertTrue(timeout.expired(4_100))
        assertFalse(timeout.accept(response, 4_100))
        val claim = ConnectClaim(local, epoch)
        assertNull(confirmedConnectClaim(false, claim, epoch, epoch + 2_000))
        assertEquals(epoch + 2_001, confirmedConnectClaim(true, claim, epoch, epoch + 2_000)?.at)
        assertTrue(ConnectClaim(peer, epoch) > claim)
    }

    @Test
    fun presenceAndMonotonicClockIgnoreOlderSamplesAndForgetDepartedPeers() {
        val initial = device(positionMs = 10_000, updatedAt = epoch)
        val newest = device(positionMs = 11_000, updatedAt = epoch + 1_000)
        val peers = ConnectPeers(local)
        assertTrue(peers.broadcast(newest))
        assertFalse(peers.broadcast(initial))
        peers.presence(listOf(ConnectProtocol.encodeDevice(initial)))
        assertEquals(listOf(newest), peers.devices)

        val clock = ConnectDeviceClock()
        clock.observe(listOf(initial), 100_000)
        clock.observe(listOf(initial), 101_000)
        assertEquals(12_000L, clock.position(initial, 102_000, epoch - 400_000))
        clock.observe(listOf(newest), 101_100)
        assertEquals(epoch + 1_095, clock.stamp(peer, 101_100, epoch - 400_000))
        assertEquals(11_095L, clock.position(newest, 101_100, epoch - 400_000))
        assertEquals(240_250L, clock.position(newest, 900_000, epoch))
        val advanced = newest.snapshot.advance(101_000, 102_000)
        assertEquals(12_000L, advanced.positionMs)
        assertEquals(epoch + 2_000, advanced.updatedAt)
        peers.presence(emptyList())
        assertTrue(peers.devices.isEmpty())
        clock.observe(emptyList(), 102_000)
        assertEquals(epoch, clock.stamp(peer, 102_000, epoch))
    }

    private fun command(action: ConnectAction) = ConnectCommandEnvelope("test-command", peer, local, epoch, action)

    private fun device(positionMs: Long, updatedAt: Long) = ConnectDevice(peer, "Desktop", "Windows",
        ConnectSnapshot(track, true, positionMs, 1.0, false, epoch, updatedAt))
}
