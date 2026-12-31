package project.praktikum.extendscamera.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import project.praktikum.extendscamera.PosHomeActivity
import project.praktikum.extendscamera.R

object ExpiryNotificationHelper {

    const val CHANNEL_ID = "expiry_stock_alert_channel"
    const val EXTRA_OPEN_TAB = "extra_open_tab"
    const val TAB_TARGET_EXP = "EXP"
    const val TAB_TARGET_STOK = "STOK"

    private const val NOTIFICATION_ID = 1001

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Pengingat EXP & Stok",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifikasi harian untuk barang mendekati kedaluwarsa, kedaluwarsa, dan stok menipis."
                enableVibration(true)
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun showAlertNotification(
        context: Context,
        summary: ExpiryStockAlertSummary,
        forceShowEvenIfSafe: Boolean = false
    ): Boolean {
        createNotificationChannel(context)
        if (!canPostNotifications(context)) return false
        if (!forceShowEvenIfSafe && !summary.hasUrgentIssue) return false

        val openTab = when {
            summary.expiredBatchCount > 0 || summary.criticalBatchCount > 0 ||
                    summary.warningBatchCount > 0 -> TAB_TARGET_EXP
            summary.lowStockCount > 0 -> TAB_TARGET_STOK
            else -> TAB_TARGET_EXP
        }

        val intent = Intent(context, PosHomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, openTab)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title: String
        val contentText: String
        val accentColor: Int

        if (summary.hasUrgentIssue) {
            title = "Pengingat Stok & Kedaluwarsa"
            val parts = mutableListOf<String>()
            if (summary.expiredBatchCount > 0) parts.add("${summary.expiredBatchCount} batch EXP habis")
            if (summary.criticalBatchCount > 0) parts.add("${summary.criticalBatchCount} kritis")
            if (summary.warningBatchCount > 0) parts.add("${summary.warningBatchCount} hampir EXP")
            if (summary.lowStockCount > 0) parts.add("${summary.lowStockCount} stok menipis/habis")
            contentText = parts.joinToString(", ")
            accentColor = if (summary.expiredBatchCount > 0 || summary.criticalBatchCount > 0) {
                Color.parseColor("#B91C1C")
            } else {
                Color.parseColor("#B45309")
            }
        } else {
            title = "Stok & Kedaluwarsa Aman"
            contentText = "Tidak ada barang EXP dalam ${summary.warningDays} hari ke depan dan tidak ada stok menipis."
            accentColor = Color.parseColor("#15803D")
        }

        val inboxStyle = NotificationCompat.InboxStyle()
        inboxStyle.setBigContentTitle(title)

        val lines = mutableListOf<String>()
        if (summary.expiredBatchCount > 0) {
            lines.add("Kedaluwarsa: ${summary.expiredBatchCount} batch (${summary.expiredUnitCount} pcs belum ditarik)")
        }
        if (summary.criticalBatchCount > 0) {
            lines.add("Kritis (<=3 hari): ${summary.criticalBatchCount} batch aktif")
        }
        if (summary.warningBatchCount > 0) {
            lines.add("Hampir EXP (<=${summary.warningDays} hari): ${summary.warningBatchCount} batch")
        }
        lines.addAll(summary.urgentBatchDescriptions.take(4))
        if (summary.lowStockCount > 0) {
            lines.add("Stok menipis/habis: ${summary.lowStockCount} produk")
            summary.lowStockProducts.take(4).forEach { p ->
                lines.add("• ${p.name}: sisa ${p.availableStock} (batas ${p.minStock})")
            }
        }
        if (lines.isEmpty()) {
            lines.add("Semua stok layak jual tersedia dan tanggal EXP masih aman.")
        }
        lines.forEach { inboxStyle.addLine(it) }
        inboxStyle.setSummaryText("Ketuk untuk membuka aplikasi")

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_alert)
            .setColor(accentColor)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(inboxStyle)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
