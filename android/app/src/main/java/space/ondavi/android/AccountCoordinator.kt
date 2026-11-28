package space.ondavi.android

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal sealed interface AccountProfile {
    data object Opening : AccountProfile
    data object Unavailable : AccountProfile
    data class Ready(val id: UUID?, val generation: Long) : AccountProfile
}

internal enum class AccountSyncPhase { Idle, Offline, Syncing, Failed }

internal data class AccountSyncStatus(
    val account: UUID? = null,
    val phase: AccountSyncPhase = AccountSyncPhase.Idle,
    val lastSyncedAt: Long? = null,
    val pending: Int = 0,
    val conflicts: List<AccountConflict> = emptyList()
)

internal data class AccountSharedSettings(val profileId: UUID, val values: Map<AccountSetting, Any>)

internal class AccountCoordinator private constructor(private val context: Context) {
    internal val auth = AccountAuth.get(context)
    val status = auth.state
    val library = LocalLibrary.get(context)
    private val network = NetworkMode.get(context)
    private val preferences = PlaybackPreferences.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val engine = AccountSyncEngine(
        library.storage,
        applyPull = { id, records, revision ->
            library.applyAccountPull(id, records, revision)
            if (records.any { it.kind == AccountRecordKind.Setting }) refreshSettings(id)
        },
        reconcile = { id, sent, winners ->
            library.reconcileAccount(id, sent, winners)
            if (sent.any { it.kind == AccountRecordKind.Setting }) refreshSettings(id)
        }
    )
    private val selected = MutableStateFlow<AccountProfile>(AccountProfile.Opening)
    val profile = selected.asStateFlow()
    private val syncStatus = MutableStateFlow(AccountSyncStatus())
    val sync = syncStatus.asStateFlow()
    private val activeSettings = MutableStateFlow<AccountSharedSettings?>(null)
    val sharedSettings = activeSettings.asStateFlow()
    private val retry = MutableStateFlow(0)
    private val foreground = MutableStateFlow(false)
    private val requests = Channel<UUID>(Channel.CONFLATED)
    private val syncLock = Mutex()
    private var activityCount = 0
    private var generation = 0L
    private var playback: PlaybackBinding? = null

    init {
        scope.launch {
            combine(status, retry) { state, retryVersion ->
                if (state is AndroidAccountStatus.Starting) OpeningRequest(null, retryVersion, starting = true)
                else OpeningRequest((state as? AndroidAccountStatus.SignedIn)?.userId, retryVersion)
            }.distinctUntilChanged().collect { request ->
                if (!request.starting) openProfile(request.account)
            }
        }
        scope.launch {
            combine(profile, status, network.state) { selected, current, connection ->
                val ready = selected as? AccountProfile.Ready
                (current as? AndroidAccountStatus.SignedIn)?.userId?.takeIf { it == ready?.id }
                    ?.let { SyncTarget(it, connection.offline) }
            }.distinctUntilChanged().collectLatest { target ->
                if (target == null) {
                    syncStatus.value = AccountSyncStatus()
                } else if (target.offline) {
                    updateSyncStatus(target.id, AccountSyncPhase.Offline)
                } else {
                    runSync(target.id)
                    for (account in requests) {
                        if (account == target.id) runSync(account)
                    }
                }
            }
        }
        scope.launch {
            foreground.collectLatest { visible ->
                if (!visible) return@collectLatest
                while (true) {
                    requestSync()
                    delay(60_000)
                }
            }
        }
        scope.launch {
            library.edits.collectLatest { id ->
                delay(500)
                if (readyProfile()?.id == id) {
                    AccountSyncWork.scheduleEdit(context, id)
                    if (network.state.value.offline) updateSyncStatus(id, AccountSyncPhase.Offline)
                    else requests.trySend(id)
                }
            }
        }
    }

    fun readyProfile(): AccountProfile.Ready? {
        val ready = profile.value as? AccountProfile.Ready ?: return null
        val current = status.value
        return ready.takeIf {
            current != AndroidAccountStatus.Starting &&
                (current as? AndroidAccountStatus.SignedIn)?.userId == it.id
        }
    }

    fun setForeground(visible: Boolean) {
        activityCount = (activityCount + if (visible) 1 else -1).coerceAtLeast(0)
        foreground.value = activityCount > 0
    }

    fun requestSync() {
        val id = readyProfile()?.id ?: return
        if (!network.state.value.offline) requests.trySend(id)
    }

    fun retryProfile() {
        if (profile.value == AccountProfile.Unavailable) retry.value++
    }

    suspend fun clearConflicts() {
        val id = readyProfile()?.id ?: return
        library.storage.clearConflicts(id)
        if (readyProfile()?.id == id) updateSyncStatus(id, syncStatus.value.phase)
    }

    suspend fun writeSharedSetting(profile: AccountProfile.Ready, setting: AccountSetting, value: Any) {
        val id = profile.id ?: return
        if (readyProfile() != profile) return
        library.storage.changeSharedSetting(id, setting, value)
        refreshSettings(id)
        if (readyProfile() != profile) return
        AccountSyncWork.scheduleEdit(context, id)
        requestSync()
    }

    suspend fun syncInBackground(id: UUID): Boolean = withContext(Dispatchers.Main.immediate) {
        val ready = withTimeoutOrNull(15_000) { profile.first { it != AccountProfile.Opening } }
        val session = status.value
        if (session != AndroidAccountStatus.Starting && (session as? AndroidAccountStatus.SignedIn)?.userId != id) {
            return@withContext true
        }
        if ((ready as? AccountProfile.Ready)?.id != id || network.state.value.offline) return@withContext false
        runSync(id) && library.storage.pendingCount(id) == 0
    }

    suspend fun exportTo(account: UUID, uri: Uri) {
        val identity = status.value as? AndroidAccountStatus.SignedIn
        check(identity?.userId == account && readyProfile()?.id == account) { "The account changed before export." }
        withContext(Dispatchers.IO) {
            val payload = library.storage.accountExport(account, identity.email)
            check((status.value as? AndroidAccountStatus.SignedIn)?.userId == account) { "The account changed before export." }
            val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Couldn’t open the export file." }
            output.bufferedWriter().use { it.write(payload.toString(2)) }
        }
    }

    suspend fun deleteCurrentAccount() {
        val current = checkNotNull(readyProfile())
        val id = checkNotNull(current.id)
        selected.value = AccountProfile.Opening
        AccountSyncWork.cancel(context, id)
        try {
            playback?.clear()?.join()
            syncLock.withLock { auth.deleteAccount(id) }
            withContext(Dispatchers.IO) {
                library.storage.removeAccountProfile(id)
                context.deleteSharedPreferences("playback-$id")
            }
        } catch (error: Exception) {
            if ((status.value as? AndroidAccountStatus.SignedIn)?.userId == id) {
                playback?.restore?.invoke(id)
                selected.value = current
                AccountSyncWork.schedulePeriodic(context, id)
            }
            throw error
        }
    }

    fun attachPlayback(clear: () -> Job?, restore: (UUID?) -> Unit): () -> Unit {
        val binding = PlaybackBinding(clear, restore)
        playback = binding
        readyProfile()?.let { binding.restore(it.id) }
        return { if (playback === binding) playback = null }
    }

    private suspend fun openProfile(account: UUID?) {
        val expected = status.value
        if (expected == AndroidAccountStatus.Starting || (expected as? AndroidAccountStatus.SignedIn)?.userId != account) {
            return
        }
        val previous = selected.value as? AccountProfile.Ready
        if (previous != null && previous.id == account) return
        previous?.id?.let { AccountSyncWork.cancel(context, it) }
        selected.value = AccountProfile.Opening
        activeSettings.value = null
        try {
            playback?.clear()?.join()
            library.switchAccount(account)
            val settings = account?.let { AccountSharedSettings(it, library.storage.sharedSettings(it)) }
            val current = status.value
            if (current != AndroidAccountStatus.Starting && (current as? AndroidAccountStatus.SignedIn)?.userId == account) {
                val ready = AccountProfile.Ready(account, ++generation)
                activeSettings.value = settings
                applyPlaybackPreferences(ready, settings)
                playback?.restore?.invoke(account)
                selected.value = ready
                if (account != null) AccountSyncWork.schedulePeriodic(context, account)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            selected.value = AccountProfile.Unavailable
        }
    }

    private suspend fun refreshSettings(id: UUID) {
        val settings = library.storage.sharedSettings(id)
        val profile = readyProfile()?.takeIf { it.id == id } ?: return
        val next = AccountSharedSettings(id, settings)
        activeSettings.value = next
        applyPlaybackPreferences(profile, next)
    }

    private fun applyPlaybackPreferences(profile: AccountProfile.Ready, settings: AccountSharedSettings?) {
        if (settings == null) {
            preferences.useAccount(null)
        } else {
            preferences.useAccount(settings.values) { setting, value ->
                scope.launch {
                    try {
                        writeSharedSetting(profile, setting, value)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        updateSyncStatus(settings.profileId, AccountSyncPhase.Failed)
                    }
                }
            }
        }
    }

    private suspend fun runSync(id: UUID): Boolean = syncLock.withLock {
        if (readyProfile()?.id != id || network.state.value.offline) return@withLock false
        try {
            updateSyncStatus(id, AccountSyncPhase.Syncing)
            engine.sync(id, SupabaseAccountSync(auth, id))
            updateSyncStatus(id, AccountSyncPhase.Idle)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            updateSyncStatus(id, if (network.state.value.offline) AccountSyncPhase.Offline else AccountSyncPhase.Failed)
            false
        }
    }

    private suspend fun updateSyncStatus(id: UUID, phase: AccountSyncPhase) {
        val details = try {
            AccountSyncStatus(
                id,
                phase,
                library.storage.syncCursor(id).lastSyncedAt,
                library.storage.pendingCount(id),
                library.storage.conflicts(id)
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            AccountSyncStatus(id, AccountSyncPhase.Failed)
        }
        if (readyProfile()?.id == id) syncStatus.value = details
    }

    private data class OpeningRequest(val account: UUID?, val retry: Int, val starting: Boolean = false)
    private data class SyncTarget(val id: UUID, val offline: Boolean)
    private data class PlaybackBinding(val clear: () -> Job?, val restore: (UUID?) -> Unit)

    companion object {
        @Volatile private var instance: AccountCoordinator? = null

        fun get(context: Context): AccountCoordinator = instance ?: synchronized(this) {
            instance ?: AccountCoordinator(context.applicationContext).also { instance = it }
        }
    }
}
