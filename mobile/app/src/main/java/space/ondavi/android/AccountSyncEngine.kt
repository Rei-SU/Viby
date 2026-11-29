package space.ondavi.android

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.UUID

internal data class AccountPullPage(val records: List<StoredAccountRecord>, val revision: Long, val count: Int)

internal interface AccountSyncTransport {
    suspend fun pull(after: Long, limit: Int): AccountPullPage
    suspend fun push(records: List<StoredAccountRecord>): Map<AccountRecordKey, Long>
    suspend fun winners(records: List<StoredAccountRecord>): Map<AccountRecordKey, StoredAccountRecord>
}

internal class AccountSyncEngine(
    private val storage: LibraryStorage,
    private val applyPull: suspend (UUID, List<StoredAccountRecord>, Long) -> Unit = { id, records, revision ->
        storage.applyPull(id, records, revision)
    },
    private val reconcile: suspend (UUID, List<StoredAccountRecord>, Map<AccountRecordKey, StoredAccountRecord>) -> Unit =
        { id, sent, winners -> storage.reconcileRejected(id, sent, winners) }
) {
    suspend fun sync(account: UUID, remote: AccountSyncTransport) {
        pull(account, remote)
        push(account, remote)
        storage.noteSyncCompleted(account)
    }

    private suspend fun pull(account: UUID, remote: AccountSyncTransport) {
        var revision = storage.syncCursor(account).revision
        repeat(200) {
            val page = remote.pull(revision, PULL_SIZE)
            currentCoroutineContext().ensureActive()
            if (page.count == 0) return
            check(page.revision > revision) { "The server did not advance the sync cursor." }
            applyPull(account, page.records, page.revision)
            revision = page.revision
            if (page.count < PULL_SIZE) return
        }
        error("The account library is still being downloaded. Sync can continue from the saved position.")
    }

    private suspend fun push(account: UUID, remote: AccountSyncTransport) {
        repeat(100) {
            val batch = storage.pending(account, PUSH_SIZE)
            if (batch.isEmpty()) return
            val accepted = remote.push(batch)
            currentCoroutineContext().ensureActive()
            storage.acknowledge(account, batch, accepted)
            val rejected = batch.filterNot { it.key in accepted }
            if (rejected.isNotEmpty()) {
                val winners = remote.winners(rejected)
                currentCoroutineContext().ensureActive()
                reconcile(account, rejected, winners)
            }
            if (batch.size < PUSH_SIZE) return
        }
    }

    private companion object {
        const val PULL_SIZE = 500
        const val PUSH_SIZE = 100
    }
}
