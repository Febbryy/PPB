package project.praktikum.extendscamera.utils

import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FormatUtils {
    private val localeId: Locale = Locale.forLanguageTag("id-ID")

    fun formatRupiah(amount: Long): String {
        val formatter = NumberFormat.getNumberInstance(localeId).apply {
            maximumFractionDigits = 0
        }
        return "Rp${formatter.format(amount)}"
    }

    fun formatDateShort(timeMs: Long): String {
        return SimpleDateFormat("dd MMM yyyy", localeId).format(Date(timeMs))
    }

    fun formatDateTimeShort(timeMs: Long): String {
        return SimpleDateFormat("dd MMM yyyy, HH:mm", localeId).format(Date(timeMs))
    }
}