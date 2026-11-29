package space.ondavi.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.AtomicFile
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LibraryStorageTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val databaseName = "library-test-${UUID.randomUUID()}.db"
    private val legacy = File.createTempFile("library-test-", ".json", context.cacheDir)
    private var database = openDatabase()

    @After
    fun cleanUp() {
        database.close()
        context.deleteDatabase(databaseName)
        AtomicFile(legacy).delete()
    }

    @Test
    fun legacyLibraryImportsOnceAndChangesSurviveReopen() = runBlocking {
        legacy.writeText(legacyLibrary)
        val storage = storage()
        val imported = storage.load()
        assertEquals(listOf("aaaaaaaaaaa"), imported.favorites.map(Song::id))
        assertEquals(listOf("content://test/audio/2", "aaaaaaaaaaa"), imported.playlists.single().songs.map(Song::id))
        assertEquals("Album", imported.albums.single().title)
        assertEquals(36_000L, imported.history.single().listenedMs)
        assertEquals(180_000L, imported.favorites.single().metadata.durationMs)

        val playlist = imported.playlists.single()
        val edited = imported.copy(favorites = emptyList(), playlists = listOf(playlist.copy(songs = playlist.songs.reversed())))
        storage.save(imported, edited)
        reopen()
        assertEquals(edited, storage().load())
        assertEquals(legacyLibrary, legacy.readText())
    }

    @Test
    fun onlyOneAccountAdoptsAndProfileEditsAreIsolated() = runBlocking {
        legacy.writeText(legacyLibrary)
        val storage = storage()
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val a = async { storage.load(first) }
        val b = async { storage.load(second) }
        val profiles = mapOf(first to a.await(), second to b.await())
        val adopter = profiles.entries.single { it.value.playlists.isNotEmpty() }.key
        val other = profiles.keys.single { it != adopter }
        val signedOut = storage.load()
        assertEquals(signedOut, profiles.getValue(adopter))
        assertEquals(LibrarySnapshot(), profiles.getValue(other))

        storage.save(signedOut, signedOut.copy(playlists = emptyList()), adopter)
        reopen()
        assertEquals(signedOut, storage().load())
        assertEquals(signedOut.copy(playlists = emptyList()), storage().load(adopter))
        assertEquals(LibrarySnapshot(), storage().load(other))
        assertEquals(LibrarySnapshot(), storage().load(UUID.randomUUID()))
    }

    @Test
    fun malformedLegacyLibraryCanBeRetriedAfterRepair() = runBlocking {
        legacy.writeText("{")
        assertTrue(runCatching { storage().load() }.exceptionOrNull() is JSONException)
        legacy.writeText(legacyLibrary)
        assertEquals("Playlist", storage().load().playlists.single().name)
    }

    @Test
    fun cleanInstallStartsWithAnEmptyLibrary() = runBlocking {
        AtomicFile(legacy).delete()
        assertEquals(LibrarySnapshot(), storage().load())
    }

    @Test
    fun upgradingAnExistingRoomLibraryKeepsDataAndAddsTheOutbox() = runBlocking {
        database.close()
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val schema = testContext.assets.open("space.ondavi.android.LibraryDatabase/1.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("database")
        }
        val path = context.getDatabasePath(databaseName)
        path.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            val tables = schema.getJSONArray("entities")
            for (index in 0 until tables.length()) {
                val table = tables.getJSONObject(index)
                old.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (index in 0 until setup.length()) old.execSQL(setup.getString(index))
            old.execSQL("INSERT INTO library_profiles (id) VALUES ('signed-out')")
            old.execSQL(
                "INSERT INTO library_items (profileId, kind, parentId, id, position, payload) VALUES (?, ?, ?, ?, ?, ?)",
                arrayOf<Any>("signed-out", "Favorite", "", "aaaaaaaaaaa", 0, JSONObject()
                    .put("id", "aaaaaaaaaaa").put("title", "Existing song").toString())
            )
            old.version = 1
        }
        database = openDatabase()
        val store = storage()
        assertEquals("Existing song", store.load().favorites.single().title)
        val account = UUID.randomUUID()
        store.load(account)
        assertEquals("aaaaaaaaaaa", store.pending(account).single().recordId)
    }

    @Test
    fun adoptingAndEditingAnAccountWritesDesktopRecordsToADurableOutbox() = runBlocking {
        legacy.writeText(legacyLibrary)
        val account = UUID.randomUUID()
        val other = UUID.randomUUID()
        val store = storage()
        val initial = store.load(account)
        store.load(other)
        val pending = store.pending(account)
        val history = pending.single { it.kind == AccountRecordKind.History }
        val historyJson = history.pushJson()
        assertEquals("aaaaaaaaaaa:1700000000000", historyJson.getString("record_id"))
        assertEquals(36_000L, historyJson.getJSONObject("payload").getLong("listenedMs"))
        assertEquals(1, pending.count { it.kind == AccountRecordKind.PlaylistTrack })
        assertTrue(pending.none { it.recordId.contains("content://") })
        assertEquals(emptyList<StoredAccountRecord>(), store.pending(other))

        store.save(initial, initial.copy(favorites = emptyList(), history = emptyList()), account)
        reopen()
        val persisted = storage().pending(account)
        assertEquals(5, persisted.size)
        assertTrue(persisted.single { it.kind == AccountRecordKind.Favorite }.deleted)
        assertEquals(history, persisted.single { it.kind == AccountRecordKind.History })
        assertEquals(1, storage().load().favorites.size)
    }

    @Test
    fun pullsDesktopRecordsBeforePushAndReconcilesTheExactRejectedKey() = runBlocking {
        AtomicFile(legacy).delete()
        val account = UUID.randomUUID()
        val store = storage()
        val empty = store.load(account)
        val song = Song("aaaaaaaaaaa", "Local edit", "Artist")
        store.save(empty, empty.copy(favorites = listOf(song)), account)
        val playlistId = UUID.randomUUID().toString()
        val remoteDevice = UUID.randomUUID().toString()
        fun remote(kind: AccountRecordKind, id: String, body: JSONObject, updatedAt: Long = 100) =
            StoredAccountRecord(account.toString(), kind, id, body.toString(), updatedAt, remoteDevice, deleted = false, pending = false)
        fun playlistTrack(track: Song, position: Double) = remote(
            AccountRecordKind.PlaylistTrack, "$playlistId:${track.id}",
            JSONObject().put("playlistId", playlistId).put("track", track.accountTrack()).put("position", position)
        )
        val first = Song("bbbbbbbbbbb", "Earlier", "Artist")
        val second = Song("ccccccccccc", "Later", "Artist")
        val playlist = remote(AccountRecordKind.Playlist, playlistId, JSONObject()
            .put("id", playlistId).put("name", "Desktop playlist").put("createdAt", 90).put("updatedAt", 100))
        val winner = remote(AccountRecordKind.Favorite, song.id, song.copy(title = "Server winner").accountTrack(), updatedAt = 900)
        val requests = mutableListOf<String>()
        val transport = object : AccountSyncTransport {
            override suspend fun pull(after: Long, limit: Int): AccountPullPage {
                requests += "pull:$after"
                return if (after == 0L) AccountPullPage(listOf(playlistTrack(second, 0.75)), 6L, limit)
                else AccountPullPage(listOf(playlist, playlistTrack(first, 0.5)), 10L, 2)
            }

            override suspend fun push(records: List<StoredAccountRecord>): Map<AccountRecordKey, Long> {
                requests += "push"
                assertEquals(listOf(winner.key), records.map(StoredAccountRecord::key))
                return emptyMap()
            }

            override suspend fun winners(records: List<StoredAccountRecord>): Map<AccountRecordKey, StoredAccountRecord> {
                requests += "reconcile"
                assertEquals(listOf(winner.key), records.map(StoredAccountRecord::key))
                return mapOf(winner.key to winner)
            }
        }
        AccountSyncEngine(store).sync(account, transport)
        assertEquals(listOf("pull:0", "pull:6", "push", "reconcile"), requests)
        reopen()
        val merged = storage().load(account)
        assertEquals("Server winner", merged.favorites.single().title)
        assertEquals(listOf(first, second), merged.playlists.single().songs)
        assertEquals(10L, storage().syncCursor(account).revision)
        assertEquals(0, storage().pendingCount(account))
        assertEquals(song.id, storage().conflicts(account).single().recordId)
    }

    @Test
    fun readsTheSameLibraryAndListeningTimeAsTheDesktopFixture() = runBlocking {
        AtomicFile(legacy).delete()
        val account = UUID.randomUUID()
        val store = storage()
        store.load(account)
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val fixtures = testContext.assets.open("records.json").bufferedReader().use { JSONArray(it.readText()) }
        val device = UUID.randomUUID().toString()
        val records = (0 until fixtures.length()).map { index ->
            val row = fixtures.getJSONObject(index)
            StoredAccountRecord(
                account.toString(),
                AccountRecordKind.entries.single { it.wireName == row.getString("kind") },
                row.getString("record_id"), row.getJSONObject("payload").toString(),
                1_700_000_005_000L + index, device, deleted = false, pending = false
            )
        }
        val library = store.applyPull(account, records, records.size.toLong())
        assertEquals("aaaaaaaaaaa", library.favorites.single().id)
        assertEquals("MPREshared", library.albums.single().id)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), library.playlists.single().songs.map(Song::id))
        assertEquals(125L, library.history.sumOf(ListeningEntry::summarySeconds))
        assertEquals("data-saver", store.sharedSettings(account)[AccountSetting.AudioQuality])
        assertEquals(0, store.pendingCount(account))
    }

    @Test
    fun importsFullHistoryLargerThanOneCursorWindow() = runBlocking {
        val song = Song("aaaaaaaaaaa", "Title".repeat(120), "Artist")
        val history = (5_000 downTo 1).map { index ->
            ListeningEntry("listen-$index", song, 1_700_000_000_000L + index, listenedMs = 30_000L)
        }
        legacy.writeText(JSONObject().put("history", JSONArray(history.map(ListeningEntry::json))).toString())
        assertEquals(history, storage().load().history)
        reopen()
        assertEquals(history, storage().load().history)
    }

    private fun openDatabase() = Room.databaseBuilder(context, LibraryDatabase::class.java, databaseName).build()
    private fun storage() = LibraryStorage(database, AtomicFile(legacy))

    private fun reopen() {
        database.close()
        database = openDatabase()
    }

    private val legacyLibrary = """
        {
          "favorites": [{"id":"aaaaaaaaaaa","title":"Song","artist":"Artist","metadata":{"durationMs":180000}}],
          "albums": [{"id":"release-id","title":"Album","subtitle":"Artist","artwork":"https://example.com/album"}],
          "playlists": [{"id":"playlist-id","name":"Playlist","songs":[
            {"id":"content://test/audio/2","title":"Local song","artist":"","mimeType":"audio/mpeg"},
            {"id":"aaaaaaaaaaa","title":"Song","artist":"Artist"}
          ]}],
          "history": [{"id":"listen-id","playedAt":1700000000000,"listenedMs":36000,
            "song":{"id":"aaaaaaaaaaa","title":"Song","artist":"Artist"}}]
        }
    """.trimIndent()
}
