package project.praktikum.extendscamera.notification

import android.content.Context

class NotificationSettingsManager(context: Context) {

    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getHour(): Int = prefs.getInt(KEY_HOUR, DEFAULT_HOUR)

    fun getMinute(): Int = prefs.getInt(KEY_MINUTE, DEFAULT_MINUTE)

    fun setTime(hour: Int, minute: Int) {
        prefs.edit().putInt(KEY_HOUR, hour).putInt(KEY_MINUTE, minute).apply()
    }

    fun getWarningDays(): Int = prefs.getInt(KEY_WARNING_DAYS, DEFAULT_WARNING_DAYS)

    fun setWarningDays(days: Int) {
        prefs.edit().putInt(KEY_WARNING_DAYS, days.coerceAtLeast(1)).apply()
    }

    fun formatTimeLabel(): String = String.format("%02d:%02d", getHour(), getMinute())

    companion object {
        private const val PREF_NAME = "expiry_notification_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_HOUR = "hour"
        private const val KEY_MINUTE = "minute"
        private const val KEY_WARNING_DAYS = "warning_days"

        const val DEFAULT_HOUR = 8
        const val DEFAULT_MINUTE = 0
        const val DEFAULT_WARNING_DAYS = 7
    }
}
