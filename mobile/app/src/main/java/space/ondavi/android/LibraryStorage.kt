package space.ondavi.android

import android.content.Context
import android.util.AtomicFile
import androidx.room.Dao
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

@Entity(tableName = "library_profiles")
internal data class LibraryProfile(
    @PrimaryKey val id: String,
    val adoptedBy: String? = null
)

internal enum class LibraryItemKind { Favorite, Album, Playlist, PlaylistTrack, History }

@Entity(
    tableName = "library_items",
    primaryKeys = ["profileId", "kind", "parentId", "id"],
    foreignKeys = [ForeignKey(
        entity = LibraryProfile::class, parentColumns = ["id"], childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class LibraryItem(
    val profileId: String,
    val kind: LibraryItemKind,
    val parentId: String,
    val id: String,
    val position: Long,
    val payload: String
)

@Dao
internal interface LibraryProfileDao {
    @Query("SELECT * FROM library_profiles WHERE id = :id")
    suspend fun find(id: String): LibraryProfile?

    @Insert
    suspend fun insert(profile: LibraryProfile)

    @Query("DELETE FROM library_profiles WHERE id = :id")
    suspend fun removeProfile(id: String)

    @Query("UPDATE library_profiles SET adoptedBy = :accountId WHERE id = :signedOutId")
    suspend fun markAdopted(signedOutId: String, accountId: String)

    @Query("SELECT * FROM library_items WHERE profileId = :profileId ORDER BY position, id")
    suspend fun items(profileId: String): List<LibraryItem>

    @Query("""
        INSERT INTO library_items (profileId, kind, parentId, id, position, payload)
        SELECT :targetId, kind, parentId, id, position, payload FROM library_items WHERE profileId = :sourceId
    """)
    suspend fun copyItems(sourceId: String, targetId: String)

    @Upsert
    suspend fun upsert(items: List<LibraryItem>)

    @Delete
    suspend fun remove(items: List<LibraryItem>)
}

@Database(
    entities = [
        LibraryProfile::class, LibraryItem::class, StoredAccountRecord::class, AccountCursor::class, AccountConflict::class
    ],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)]
)
internal abstract class LibraryDatabase : RoomDatabase() {
    abstract fun profiles(): LibraryProfileDao
    abstract fun accountRecords(): AccountRecordDao
}

internal class LibraryStorage(
    private val database: LibraryDatabase,
    private val legacyFile: AtomicFile,
    installId: () -> UUID = { UUID.randomUUID() }
) {
    private val profiles = database.profiles()
    private val outbox = database.accountRecords()
    private val deviceId by lazy { installId().toString() }

    suspend fun load(accountId: UUID? = null): LibrarySnapshot = database.withTransaction {
        val id = accountId?.toString() ?: SIGNED_OUT
        if (profiles.find(id) == null) initializeProfile(id)
        decodeItems(profiles.items(id))
    }

    suspend fun save(previous: LibrarySnapshot, next: LibrarySnapshot, accountId: UUID? = null) {
        database.withTransaction { writeChanges(accountId?.toString() ?: SIGNED_OUT, previous, next) }
    }

    suspend fun pending(accountId: UUID, limit: Int = 100): List<StoredAccountRecord> =
        outbox.pending(accountId.toString(), limit)

    suspend fun pendingCount(accountId: UUID): Int = outbox.pendingCount(accountId.toString())

    suspend fun sharedSettings(accountId: UUID): Map<AccountSetting, Any> =
        outbox.settings(accountId.toString()).mapNotNull { row ->
            val key = AccountSetting.entries.firstOrNull { it.wireName == row.recordId } ?: return@mapNotNull null
            val value = row.payload?.let(::JSONObject)?.opt("value") ?: return@mapNotNull null
            if (key.accepts(value)) key to value else null
        }.toMap()

    suspend fun changeSharedSetting(accountId: UUID, setting: AccountSetting, value: Any) = database.withTransaction {
        require(setting.accepts(value))
        enqueue(accountId.toString(), listOf(
            AccountDraft(AccountRecordKey(AccountRecordKind.Setting, setting.wireName), JSONObject().put("value", value))
        ))
    }

    suspend fun syncCursor(accountId: UUID): AccountCursor =
        outbox.cursor(accountId.toString()) ?: AccountCursor(accountId.toString())

    suspend fun applyPull(
        accountId: UUID,
        records: List<StoredAccountRecord>,
        revision: Long
    ): LibrarySnapshot = database.withTransaction {
        val id = accountId.toString()
        val current = decodeItems(profiles.items(id))
        val conflicts = mutableListOf<AccountConflict>()
        val winners = records.filter { remote ->
            require(remote.profileId == id && !remote.pending)
            if (!remote.hasValidBody()) return@filter false
            val local = outbox.find(id, remote.kind, remote.recordId)
            if (local == null) return@filter true
            val order = compareAccountRecordVersions(remote, local)
            if (order > 0 && local.pending && !local.sameContents(remote)) {
                conflicts += AccountConflict(id, local.kind, local.recordId, System.currentTimeMillis())
            }
            order > 0 || order == 0 && local.pending && local.sameContents(remote)
        }
        if (winners.isNotEmpty()) outbox.upsert(winners)
        if (conflicts.isNotEmpty()) outbox.putConflicts(conflicts)
        val cursor = syncCursor(accountId)
        if (revision > cursor.revision) outbox.putCursor(cursor.copy(revision = revision))
        if (winners.isEmpty()) current else projectAccountLibrary(outbox.live(id), current).also { merged ->
            writeChanges(id, current, merged, queueSync = false)
        }
    }

    suspend fun acknowledge(
        accountId: UUID,
        sent: List<StoredAccountRecord>,
        accepted: Map<AccountRecordKey, Long>
    ) = database.withTransaction {
        val id = accountId.toString()
        val verified = sent.mapNotNull { record ->
            require(record.profileId == id && record.pending)
            val acceptedAt = accepted[record.key] ?: return@mapNotNull null
            val current = outbox.find(id, record.kind, record.recordId)
            if (current == record) record.copy(updatedAt = acceptedAt, pending = false) else null
        }
        if (verified.isNotEmpty()) outbox.upsert(verified)
    }

    suspend fun reconcileRejected(
        accountId: UUID,
        sent: List<StoredAccountRecord>,
        winners: Map<AccountRecordKey, StoredAccountRecord>
    ): LibrarySnapshot = database.withTransaction {
        val id = accountId.toString()
        val current = decodeItems(profiles.items(id))
        val replaced = mutableListOf<StoredAccountRecord>()
        val conflicts = mutableListOf<AccountConflict>()
        for (record in sent) {
            require(record.profileId == id && record.pending)
            if (outbox.find(id, record.kind, record.recordId) != record) continue
            val winner = winners[record.key]?.takeIf { it.profileId == id && !it.pending && it.hasValidBody() }
                ?: error("The server did not return a winning record. Pending changes were kept.")
            if (!record.sameContents(winner)) {
                conflicts += AccountConflict(id, record.kind, record.recordId, System.currentTimeMillis())
            }
            replaced += winner
        }
        if (replaced.isEmpty()) return@withTransaction current
        outbox.upsert(replaced)
        if (conflicts.isNotEmpty()) outbox.putConflicts(conflicts)
        projectAccountLibrary(outbox.live(id), current).also { writeChanges(id, current, it, queueSync = false) }
    }

    suspend fun noteSyncCompleted(accountId: UUID) = database.withTransaction {
        val cursor = syncCursor(accountId)
        outbox.putCursor(cursor.copy(lastSyncedAt = System.currentTimeMillis()))
    }

    suspend fun conflicts(accountId: UUID) = outbox.conflicts(accountId.toString())

    suspend fun clearConflicts(accountId: UUID) = outbox.clearConflicts(accountId.toString())

    suspend fun removeAccountProfile(accountId: UUID) = profiles.removeProfile(accountId.toString())

    suspend fun accountExport(accountId: UUID, email: String): JSONObject = database.withTransaction {
        val id = accountId.toString()
        check(profiles.find(id) != null) { "Couldn’t open the account library." }
        val library = decodeItems(profiles.items(id))
        val rows = outbox.live(id).associateBy(StoredAccountRecord::key)
        accountExportPayload(accountId, email, library, rows, sharedSettings(accountId))
    }

    private suspend fun initializeProfile(id: String) {
        val signedOut = profiles.find(SIGNED_OUT) ?: LibraryProfile(SIGNED_OUT).also {
            profiles.insert(it)
            writeChanges(SIGNED_OUT, LibrarySnapshot(), importLegacyLibrary())
        }
        if (id == SIGNED_OUT) return
        profiles.insert(LibraryProfile(id))
        if (signedOut.adoptedBy == null) {
            profiles.copyItems(SIGNED_OUT, id)
            enqueue(id, profiles.items(id).mapNotNull { it.syncDraft(removed = false) }, newProfile = true)
            profiles.markAdopted(SIGNED_OUT, id)
        }
    }

    private suspend fun writeChanges(
        profileId: String, previous: LibrarySnapshot, next: LibrarySnapshot, queueSync: Boolean = true
    ) {
        val changes = LibraryChanges(profileId)
        changes.compare(LibraryItemKind.Favorite, previous.favorites, next.favorites, Song::id, Song::json)
        changes.compare(LibraryItemKind.Album, previous.albums, next.albums, CatalogEntry::id, CatalogEntry::savedAlbumJson)
        changes.compare(
            LibraryItemKind.History, previous.history, next.history, ListeningEntry::id, ListeningEntry::json,
            position = { entry, _ -> -entry.playedAt }
        )
        if (previous.playlists != next.playlists) {
            changes.compare(
                LibraryItemKind.Playlist,
                previous.playlists.map { it.copy(songs = emptyList()) },
                next.playlists.map { it.copy(songs = emptyList()) },
                LocalPlaylist::id, LocalPlaylist::json
            )
            val old = previous.playlists.associateBy(LocalPlaylist::id)
            val new = next.playlists.associateBy(LocalPlaylist::id)
            for (id in old.keys + new.keys) {
                changes.compare(
                    LibraryItemKind.PlaylistTrack, old[id]?.songs.orEmpty(), new[id]?.songs.orEmpty(),
                    Song::id, Song::json, parentId = id
                )
            }
        }
        if (changes.removals.isNotEmpty()) profiles.remove(changes.removals)
        if (changes.upserts.isNotEmpty()) profiles.upsert(changes.upserts)
        if (queueSync && profileId != SIGNED_OUT) {
            val changedPlaylists = (changes.removals + changes.upserts)
                .filter { it.kind == LibraryItemKind.PlaylistTrack }.mapTo(mutableSetOf(), LibraryItem::parentId)
            val positions = next.playlists.filter { it.id in changedPlaylists }.flatMap { playlist ->
                playlist.songs.filterNot(Song::isLocal).mapIndexedNotNull { index, song ->
                    LibraryItem(profileId, LibraryItemKind.PlaylistTrack, playlist.id, song.id,
                        index.toLong(), song.json().toString()).syncDraft(removed = false)
                }
            }
            val drafts = changes.removals.mapNotNull { it.syncDraft(removed = true) } +
                changes.upserts.filterNot { it.kind == LibraryItemKind.PlaylistTrack }
                    .mapNotNull { it.syncDraft(removed = false) } + positions
            enqueue(profileId, drafts)
        }
    }

    private suspend fun enqueue(profileId: String, drafts: List<AccountDraft>, newProfile: Boolean = false) {
        if (drafts.isEmpty()) return
        val now = System.currentTimeMillis()
        val records = drafts.associateBy(AccountDraft::key).values.mapNotNull { draft ->
            val existing = if (newProfile) null else outbox.find(profileId, draft.key.kind, draft.key.id)
            draft.toPending(profileId, deviceId, now, existing)
        }
        if (records.isNotEmpty()) outbox.upsert(records)
    }

    private fun importLegacyLibrary(): LibrarySnapshot {
        val bytes = try {
            legacyFile.readFully()
        } catch (error: FileNotFoundException) {
            if (legacyFile.baseFile.exists()) throw error
            return LibrarySnapshot()
        }
        return decodeLibrary(JSONObject(bytes.decodeToString()))
    }

    companion object {
        private const val SIGNED_OUT = "signed-out"

        fun open(context: Context): LibraryStorage = LibraryStorage(
            Room.databaseBuilder(context, LibraryDatabase::class.java, "library.db").build(),
            AtomicFile(File(context.filesDir, "library.json")),
            { readInstallId(AtomicFile(File(context.noBackupFilesDir, "sync-device-id"))) }
        )

        private fun readInstallId(file: AtomicFile): UUID {
            try {
                return UUID.fromString(file.readFully().decodeToString())
            } catch (_: FileNotFoundException) {
                val id = UUID.randomUUID()
                val stream = file.startWrite()
                try {
                    stream.write(id.toString().encodeToByteArray())
                    file.finishWrite(stream)
                } catch (error: Exception) {
                    file.failWrite(stream)
                    throw error
                }
                return id
            }
        }
    }
}

private class LibraryChanges(private val profileId: String) {
    val removals = mutableListOf<LibraryItem>()
    val upserts = mutableListOf<LibraryItem>()

    fun <T> compare(
        kind: LibraryItemKind,
        previous: List<T>,
        next: List<T>,
        id: (T) -> String,
        encode: (T) -> JSONObject,
        parentId: String = "",
        position: (T, Int) -> Long = { _, index -> index.toLong() }
    ) {
        if (previous == next) return
        val old = previous.withIndex().associateBy { id(it.value) }
        next.forEachIndexed { index, value ->
            val key = id(value)
            val prior = old[key]
            val rank = position(value, index)
            if (prior == null || prior.value != value || position(prior.value, prior.index) != rank) {
                upserts += LibraryItem(profileId, kind, parentId, key, rank, encode(value).toString())
            }
        }
        val retained = next.mapTo(mutableSetOf(), id)
        for (key in old.keys - retained) {
            removals += LibraryItem(profileId, kind, parentId, key, 0, "")
        }
    }
}

private fun decodeItems(items: List<LibraryItem>): LibrarySnapshot {
    val byKind = items.groupBy(LibraryItem::kind)
    val tracksByPlaylist = byKind[LibraryItemKind.PlaylistTrack].orEmpty().groupBy(LibraryItem::parentId)
    fun payloads(kind: LibraryItemKind) = JSONArray(byKind[kind].orEmpty().map { JSONObject(it.payload) })
    val playlists = byKind[LibraryItemKind.Playlist].orEmpty().map { item ->
        JSONObject(item.payload).put("songs", JSONArray(tracksByPlaylist[item.id].orEmpty().map { JSONObject(it.payload) }))
    }
    return decodeLibrary(JSONObject()
        .put("favorites", payloads(LibraryItemKind.Favorite))
        .put("albums", payloads(LibraryItemKind.Album))
        .put("history", payloads(LibraryItemKind.History))
        .put("playlists", JSONArray(playlists)))
}
