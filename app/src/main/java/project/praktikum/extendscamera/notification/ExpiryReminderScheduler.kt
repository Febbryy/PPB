package project.praktikum.extendscamera.notification

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.Calendar
import java.util.concurrent.TimeUnit

object ExpiryReminderScheduler {

    private const val WORK_NAME = "daily_expiry_stock_reminder"

    fun syncSchedule(context: Context) {
        val settings = NotificationSettingsManager(context)
        if (settings.isEnabled()) {
            scheduleDaily(context, updateExisting = false)
        } else {
            cancel(context)
        }
    }

    /**
     * Menjadwalkan WorkManager harian pada jam:menit yang dipilih.
     * initialDelay dihitung ke kemunculan jam:menit berikutnya agar notifikasi
     * datang pada jam yang konsisten setiap hari.
     */
    fun scheduleDaily(context: Context, updateExisting: Boolean = true) {
        val settings = NotificationSettingsManager(context)
        val delayMs = computeInitialDelayMs(settings.getHour(), settings.getMinute())

        val request = PeriodicWorkRequestBuilder<ExpiryReminderWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .addTag(WORK_NAME)
            .build()

        val policy = if (updateExisting) {
            ExistingPeriodicWorkPolicy.UPDATE
        } else {
            ExistingPeriodicWorkPolicy.KEEP
        }

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            policy,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    private fun computeInitialDelayMs(hour: Int, minute: Int): Long {
        val now = Calendar.getInstance()
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (!after(now)) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return (next.timeInMillis - now.timeInMillis).coerceAtLeast(60_000L)
    }
}
