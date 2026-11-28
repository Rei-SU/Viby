package space.ondavi.android

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcast
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject
import java.util.UUID

internal class ConnectTransport(client: SupabaseClient, account: UUID, deviceId: String) {
    private val realtime = client.realtime
    private val channel = client.channel(ConnectProtocol.topic(account.toString())) {
        isPrivate = true
        broadcast { acknowledgeBroadcasts = true }
        presence {
            key = deviceId
        }
    }

    val available: Boolean get() = channel.status.value == RealtimeChannel.Status.SUBSCRIBED

    suspend fun run(
        onAvailable: (Boolean) -> Unit,
        onPresence: (List<JSONObject>) -> Unit,
        onMessage: (JSONObject) -> Unit
    ) {
        try {
            coroutineScope {
                val members = mutableMapOf<String, Pair<String, JSONObject>>()
                launch(start = CoroutineStart.UNDISPATCHED) {
                    channel.broadcastFlow<JsonObject>(ConnectProtocol.EVENT).collect { payload ->
                        onMessage(JSONObject(payload.toString()))
                    }
                }
                launch(start = CoroutineStart.UNDISPATCHED) {
                    channel.presenceChangeFlow().collect { change ->
                        for ((key, presence) in change.leaves) {
                            if (members[key]?.first == presence.presenceRef) members.remove(key)
                        }
                        for ((key, presence) in change.joins) {
                            members[key] = presence.presenceRef to JSONObject(presence.state.toString())
                        }
                        onPresence(members.values.map { it.second })
                    }
                }
                withTimeout(JOIN_TIMEOUT_MS) {
                    channel.subscribe(blockUntilSubscribed = true)
                    channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
                }
                channel.status.collect { status ->
                    val joined = status == RealtimeChannel.Status.SUBSCRIBED
                    onAvailable(joined)
                    if (!joined) {
                        members.clear()
                        onPresence(emptyList())
                        withTimeout(JOIN_TIMEOUT_MS) {
                            channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
                        }
                    }
                }
            }
        } finally {
            onAvailable(false)
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { realtime.removeChannel(channel) } }
        }
    }

    suspend fun track(device: ConnectDevice) {
        check(available)
        channel.track(ConnectProtocol.encodeDevice(device).asJsonObject())
    }

    suspend fun send(message: ConnectMessage) {
        check(available)
        channel.broadcast(ConnectProtocol.EVENT, ConnectProtocol.encode(message).asJsonObject())
    }

    private fun JSONObject.asJsonObject(): JsonObject = Json.parseToJsonElement(toString()).jsonObject

    private companion object {
        const val JOIN_TIMEOUT_MS = 15_000L
    }
}
