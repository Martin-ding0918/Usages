package com.usages.app.worker

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.*
import com.usages.app.UsagesApplication
import com.usages.app.feature.widget.MultiAccountWidget
import com.usages.app.feature.widget.SingleAccountWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class QuotaSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? UsagesApplication ?: return Result.failure()
        val force = inputData.getBoolean(KEY_FORCE, false)
        return try {
            app.repository.refreshAll(force = force)
            com.usages.app.feature.widget.BentoGridWidget().updateAll(applicationContext)
            SingleAccountWidget().updateAll(applicationContext)
            MultiAccountWidget().updateAll(applicationContext)
            val settings = app.repository.settingsFlow.first()
            val accounts = app.repository.getAccountsWithQuotaOnce()
            QuotaAlertManager.updatePersistentStatusBrief(
                context = applicationContext,
                accounts = accounts,
                enabled = settings.enablePersistentStatusNotification
            )
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            Result.retry()
        } finally {
            // Only release idle proxy instances so any active foreground request is never interrupted
            app.proxyEngine.stopIfIdle()
        }
    }

    companion object {
        private const val UNIQUE_PERIODIC_NAME = "usages_periodic_sync"
        private const val KEY_FORCE = "force"

        fun schedulePeriodic(context: Context, intervalMinutes: Long) {
            val workManager = WorkManager.getInstance(context)
            if (intervalMinutes <= 0L) {
                workManager.cancelUniqueWork(UNIQUE_PERIODIC_NAME)
                return
            }
            val safeInterval = intervalMinutes.coerceAtLeast(15L)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<QuotaSyncWorker>(
                safeInterval, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            workManager.enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun enqueueOneTime(context: Context, force: Boolean = true) {
            val request = OneTimeWorkRequestBuilder<QuotaSyncWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workDataOf(KEY_FORCE to force))
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
