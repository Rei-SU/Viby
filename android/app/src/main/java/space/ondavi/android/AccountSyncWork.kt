package space.ondavi.android

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.UUID
import java.util.concurrent.TimeUnit

class AccountSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val account = inputData.getString("account")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return Result.failure()
        val coordinator = AccountCoordinator.get(applicationContext)
        return if (coordinator.syncInBackground(account)) Result.success() else Result.retry()
    }
}

internal object AccountSyncWork {
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedulePeriodic(context: Context, account: UUID) {
        val work = PeriodicWorkRequestBuilder<AccountSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(network).setInputData(workDataOf("account" to account.toString())).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(periodic(account), ExistingPeriodicWorkPolicy.KEEP, work)
    }

    fun scheduleEdit(context: Context, account: UUID) {
        val work = OneTimeWorkRequestBuilder<AccountSyncWorker>()
            .setConstraints(network).setInputData(workDataOf("account" to account.toString()))
            .setInitialDelay(2, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork(edit(account), ExistingWorkPolicy.KEEP, work)
    }

    fun cancel(context: Context, account: UUID) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(periodic(account))
        manager.cancelUniqueWork(edit(account))
    }

    private fun edit(account: UUID) = "ondavi-account-edits-$account"
    private fun periodic(account: UUID) = "ondavi-account-sync-$account"
}
