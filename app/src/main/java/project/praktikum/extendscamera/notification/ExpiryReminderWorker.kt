package project.praktikum.extendscamera.notification

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import project.praktikum.extendscamera.data.locale.AppDatabase

class ExpiryReminderWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            val settings = NotificationSettingsManager(applicationContext)
            val db = AppDatabase.getInstance(applicationContext)
            val summary = ExpiryStockChecker.check(db, settings.getWarningDays())
            ExpiryNotificationHelper.showAlertNotification(applicationContext, summary)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
