package space.ondavi.android

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal class SupabaseAccountSync(private val auth: AccountAuth, accountId: UUID) : AccountSyncTransport {
    private val id = accountId.toString()
    private val columns = Columns.list("kind", "record_id", "payload", "updated_at", "device_id", "deleted", "rev")

    override suspend fun pull(after: Long, limit: Int): AccountPullPage {
        validateSession()
        val result = auth.client.from("sync_records").select(columns) {
            filter {
                eq("user_id", id)
                gt("rev", after)
            }
            order("rev", Order.ASCENDING)
            limit(limit.toLong())
        }
        validateSession()
        val rows = rows(result.data)
        val revision = rows.maxOfOrNull { it.getLong("rev") } ?: after
        return AccountPullPage(rows.mapNotNull(::record), revision, rows.size)
    }

    override suspend fun push(records: List<StoredAccountRecord>): Map<AccountRecordKey, Long> {
        require(records.all { it.profileId == id && it.pending })
        validateSession()
        val body = JSONObject().put("p_records", JSONArray(records.map(StoredAccountRecord::pushJson)))
        val result = auth.client.postgrest.rpc("sync_push", Json.parseToJsonElement(body.toString()).jsonObject)
        validateSession()
        val accepted = rows(result.data).mapNotNull { row ->
            val key = key(row) ?: return@mapNotNull null
            val at = row.optLong("updated_at", -1).takeIf { it >= 0 } ?: return@mapNotNull null
            key to at
        }.toMap()
        return accepted
    }

    override suspend fun winners(records: List<StoredAccountRecord>): Map<AccountRecordKey, StoredAccountRecord> {
        require(records.all { it.profileId == id && it.pending })
        return buildMap {
            for ((kind, rejected) in records.groupBy(StoredAccountRecord::kind)) {
                validateSession()
                val result = auth.client.from("sync_records").select(columns) {
                    filter {
                        eq("user_id", id)
                        eq("kind", kind.wireName)
                        isIn("record_id", rejected.map(StoredAccountRecord::recordId))
                    }
                }
                validateSession()
                rows(result.data).mapNotNull(::record).forEach { put(it.key, it) }
            }
        }
    }

    private fun validateSession() {
        val identity = auth.state.value as? AndroidAccountStatus.SignedIn
        check(identity?.userId?.toString() == id && auth.client.auth.currentUserOrNull()?.id == id) {
            "The account session changed. Sign in again to sync."
        }
    }

    private fun record(row: JSONObject): StoredAccountRecord? {
        val key = key(row) ?: return null
        val at = row.optLong("updated_at", -1).takeIf { it >= 0 } ?: return null
        val device = row.optString("device_id").takeIf(String::isNotBlank) ?: return null
        val deleted = row.opt("deleted") as? Boolean ?: return null
        val payload = if (deleted) null else row.optJSONObject("payload")?.toString() ?: return null
        return StoredAccountRecord(id, key.kind, key.id, payload, at, device, deleted, pending = false)
    }

    private fun rows(body: String): List<JSONObject> = JSONArray(body).let { rows ->
        (0 until rows.length()).map(rows::getJSONObject)
    }

    private fun key(row: JSONObject): AccountRecordKey? {
        val kind = AccountRecordKind.entries.firstOrNull { it.wireName == row.optString("kind") } ?: return null
        val recordId = row.optString("record_id").takeIf(String::isNotBlank) ?: return null
        return AccountRecordKey(kind, recordId)
    }
}
