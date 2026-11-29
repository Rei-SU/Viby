package space.ondavi.android

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import org.json.JSONArray
import org.json.JSONObject

@Entity(
    tableName = "library_sync_records",
    primaryKeys = ["profileId", "kind", "recordId"],
    foreignKeys = [ForeignKey(
        entity = LibraryProfile::class, parentColumns = ["id"], childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class StoredAccountRecord(
    val profileId: String,
    val kind: AccountRecordKind,
    val recordId: String,
    val payload: String?,
    val updatedAt: Long,
    val deviceId: String,
    val deleted: Boolean,
    val pending: Boolean
) {
    val key: AccountRecordKey get() = AccountRecordKey(kind, recordId)

    fun pushJson(): JSONObject = JSONObject()
        .put("user_id", profileId)
        .put("kind", kind.wireName)
        .put("record_id", recordId)
        .put("payload", payload?.let(::JSONObject) ?: JSONObject.NULL)
        .put("updated_at", updatedAt)
        .put("device_id", deviceId)
        .put("deleted", deleted)
}

@Entity(
    tableName = "library_sync_cursor",
    foreignKeys = [ForeignKey(
        entity = LibraryProfile::class, parentColumns = ["id"], childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class AccountCursor(
    @PrimaryKey val profileId: String,
    val revision: Long = 0L,
    val lastSyncedAt: Long? = null
)

@Entity(
    tableName = "library_sync_conflicts",
    primaryKeys = ["profileId", "kind", "recordId"],
    foreignKeys = [ForeignKey(
        entity = LibraryProfile::class, parentColumns = ["id"], childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class AccountConflict(val profileId: String, val kind: AccountRecordKind, val recordId: String, val at: Long)

@Dao
internal interface AccountRecordDao {
    @Query("SELECT * FROM library_sync_records WHERE profileId = :profileId AND kind = :kind AND recordId = :id")
    suspend fun find(profileId: String, kind: AccountRecordKind, id: String): StoredAccountRecord?

    @Query("""
        SELECT * FROM library_sync_records WHERE profileId = :profileId AND pending = 1
        ORDER BY updatedAt, kind, recordId LIMIT :limit
    """)
    suspend fun pending(profileId: String, limit: Int): List<StoredAccountRecord>

    @Query("SELECT * FROM library_sync_records WHERE profileId = :profileId AND deleted = 0")
    suspend fun live(profileId: String): List<StoredAccountRecord>

    @Query("SELECT * FROM library_sync_records WHERE profileId = :profileId AND kind = 'Setting' AND deleted = 0")
    suspend fun settings(profileId: String): List<StoredAccountRecord>

    @Query("SELECT COUNT(*) FROM library_sync_records WHERE profileId = :profileId AND pending = 1")
    suspend fun pendingCount(profileId: String): Int

    @Query("SELECT * FROM library_sync_cursor WHERE profileId = :profileId")
    suspend fun cursor(profileId: String): AccountCursor?

    @Query("SELECT * FROM library_sync_conflicts WHERE profileId = :profileId ORDER BY at DESC, kind, recordId")
    suspend fun conflicts(profileId: String): List<AccountConflict>

    @Query("DELETE FROM library_sync_conflicts WHERE profileId = :profileId")
    suspend fun clearConflicts(profileId: String)

    @Upsert
    suspend fun upsert(records: List<StoredAccountRecord>)

    @Upsert
    suspend fun putCursor(cursor: AccountCursor)

    @Upsert
    suspend fun putConflicts(conflicts: List<AccountConflict>)
}

internal fun compareAccountRecordVersions(left: StoredAccountRecord, right: StoredAccountRecord): Int {
    val time = left.updatedAt.compareTo(right.updatedAt)
    if (time != 0) return time
    val device = left.deviceId.compareTo(right.deviceId)
    return if (device != 0) device else left.deleted.compareTo(right.deleted)
}

internal fun StoredAccountRecord.sameContents(other: StoredAccountRecord): Boolean =
    deleted == other.deleted && jsonValue(payload?.let(::JSONObject)) == jsonValue(other.payload?.let(::JSONObject))

private fun jsonValue(value: Any?): Any? = when (value) {
    is JSONObject -> value.keys().asSequence().associateWith { key -> jsonValue(value.opt(key)) }
    is JSONArray -> (0 until value.length()).map { jsonValue(value.opt(it)) }
    is Number -> value.toDouble()
    JSONObject.NULL -> null
    else -> value
}

internal fun StoredAccountRecord.hasValidBody(): Boolean {
    if (recordId.isBlank() || '\u0000' in recordId) return false
    if (deleted) return payload == null
    val value = payload?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return false
    return when (kind) {
        AccountRecordKind.Favorite -> value.optString("id") == recordId && value.accountSong() != null
        AccountRecordKind.Album -> value.accountAlbum(recordId) != null
        AccountRecordKind.History -> value.accountHistory(recordId, recordId) != null
        AccountRecordKind.Playlist -> value.optString("id") == recordId && value.optString("name").isNotBlank() &&
            value.opt("createdAt") is Number && value.opt("updatedAt") is Number
        AccountRecordKind.PlaylistTrack -> {
            val parent = value.optString("playlistId")
            val song = value.optJSONObject("track")?.accountSong()
            parent.isNotBlank() && song != null && recordId == "$parent:${song.id}" && value.optDouble("position").isFinite()
        }
        AccountRecordKind.Setting -> AccountSetting.entries.any { it.wireName == recordId && it.accepts(value.opt("value")) }
    }
}

internal enum class AccountSetting(val wireName: String) {
    AudioQuality("audioQuality"), Shuffle("shuffle"), Repeat("repeat"), Autoplay("autoplay"), DiscordPresence("discordPresence");

    fun accepts(value: Any?): Boolean = when (this) {
        AudioQuality -> value in listOf("best", "data-saver")
        Repeat -> value in listOf("off", "all", "one")
        Shuffle, Autoplay, DiscordPresence -> value is Boolean
    }
}

internal fun AccountDraft.toPending(
    profileId: String, deviceId: String, now: Long, existing: StoredAccountRecord?
): StoredAccountRecord? {
    val old = existing?.payload?.let(::JSONObject)
    if (payload != null) {
        when (key.kind) {
            AccountRecordKind.Playlist -> {
                val created = payload.optLong("createdAt").takeIf { it > 0 }
                    ?: old?.optLong("createdAt")?.takeIf { it > 0 } ?: now
                val updated = payload.optLong("updatedAt").takeIf { it > 0 }
                    ?: old?.optLong("updatedAt")?.takeIf { it > 0 } ?: created
                payload.remove("createdAt")
                payload.remove("updatedAt")
                payload.put("createdAt", created).put("updatedAt", updated)
            }
            AccountRecordKind.Album -> if (!payload.has("savedAt")) {
                payload.put("savedAt", old?.optLong("savedAt")?.takeIf { it > 0 } ?: now)
            }
            else -> Unit
        }
    }
    val merged = payload?.let { fresh ->
        if (old == null) fresh else {
            val combined = JSONObject(old.toString())
            fresh.keys().forEach { name ->
                val value = fresh.get(name)
                val previous = combined.optJSONObject(name)
                combined.put(name, if (kindHasNestedTrack(key.kind, name) && previous != null && value is JSONObject) {
                    JSONObject(previous.toString()).apply {
                        value.keys().forEach { field -> put(field, value.get(field)) }
                    }
                } else value)
            }
            combined
        }
    }
    val body = merged?.toString()
    if (existing != null && existing.deleted == (body == null) && jsonValue(old) == jsonValue(merged)) return null
    val updatedAt = maxOf(now, (existing?.updatedAt ?: 0L) + 1)
    return StoredAccountRecord(profileId, key.kind, key.id, body, updatedAt, deviceId, body == null, pending = true)
}

private fun kindHasNestedTrack(kind: AccountRecordKind, key: String): Boolean =
    kind == AccountRecordKind.PlaylistTrack && key == "track"
