package dev.miyabisun.homebutler

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class BriefingSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val config = ButlerConfigStore(applicationContext).load()
        if (!config.briefingNotificationsEnabled) {
            return Result.success()
        }
        return when (BriefingSyncCoordinator.syncBriefingCatchUp(applicationContext)) {
            is ApiResult.Success -> Result.success()
            is ApiResult.TransientError -> Result.retry()
            is ApiResult.PermanentError -> Result.success()
        }
    }
}

object BriefingSyncScheduler {
    const val PERIODIC_WORK_NAME = "home_butler_briefing_periodic"
    const val CATCHUP_WORK_NAME = "home_butler_briefing_catchup"

    fun syncSchedule(context: Context) {
        val appContext = context.applicationContext
        val wm = WorkManager.getInstance(appContext)
        val enabled = ButlerConfigStore(appContext).load().briefingNotificationsEnabled
        if (!enabled) {
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
            wm.cancelUniqueWork(CATCHUP_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val periodic = PeriodicWorkRequestBuilder<BriefingSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        wm.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodic,
        )
    }

    fun enqueueImmediateCatchUp(context: Context) {
        val appContext = context.applicationContext
        if (!ButlerConfigStore(appContext).load().briefingNotificationsEnabled) {
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<BriefingSyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(appContext)
            .enqueueUniqueWork(CATCHUP_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
}
