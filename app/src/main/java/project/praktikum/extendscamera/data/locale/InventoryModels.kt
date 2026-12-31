package project.praktikum.extendscamera.data.locale

import androidx.room.ColumnInfo
import java.util.Calendar
import kotlin.math.roundToLong

enum class StockAvailabilityStatus(val label: String) {
    TERSEDIA("Tersedia"),
    MENIPIS("Stok Menipis"),
    HABIS("Habis")
}

enum class ExpiryStatus(val label: String) {
    TIDAK_ADA("Tanpa EXP"),
    AMAN("Aman"),
    HAMPIR_EXP("Hampir EXP"),
    KRITIS("Kritis"),
    KEDALUWARSA("Kedaluwarsa")
}

data class ProductWithStock(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "barcode") val barcode: String?,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "sell_price") val sellPrice: Long,
    @ColumnInfo(name = "buy_price") val buyPrice: Long?,
    @ColumnInfo(name = "min_stock") val minStock: Int,
    @ColumnInfo(name = "has_expiry") val hasExpiry: Boolean,
    @ColumnInfo(name = "available_stock") val availableStock: Int,
    @ColumnInfo(name = "expired_stock") val expiredStock: Int,
    @ColumnInfo(name = "nearest_expiry") val nearestExpiry: Long?
)

data class ExpiryBatchDetail(
    @ColumnInfo(name = "batch_id") val batchId: Long,
    @ColumnInfo(name = "product_id") val productId: Long,
    @ColumnInfo(name = "product_name") val productName: String,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "qty_remaining") val qtyRemaining: Int,
    @ColumnInfo(name = "expiry_date") val expiryDate: Long,
    @ColumnInfo(name = "added_at") val addedAt: Long
)

data class CartItem(
    val productId: Long,
    val qty: Int
)

data class CheckoutResult(
    val transactionId: Long,
    val invoiceCode: String,
    val totalAmount: Long,
    val cashReceived: Long,
    val changeAmount: Long
)

data class DailySalesSummary(
    @ColumnInfo(name = "total_revenue") val totalRevenue: Long,
    @ColumnInfo(name = "total_transactions") val totalTransactions: Int,
    @ColumnInfo(name = "estimated_profit") val estimatedProfit: Long
)

data class TopProductItem(
    @ColumnInfo(name = "product_name") val productName: String,
    @ColumnInfo(name = "total_qty") val totalQty: Int,
    @ColumnInfo(name = "total_sales") val totalSales: Long
)

data class StockMovementHistoryItem(
    @ColumnInfo(name = "movement_id") val movementId: Long,
    @ColumnInfo(name = "batch_id") val batchId: Long,
    @ColumnInfo(name = "product_id") val productId: Long,
    @ColumnInfo(name = "product_name") val productName: String,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "qty") val qty: Int,
    @ColumnInfo(name = "note") val note: String?,
    @ColumnInfo(name = "timestamp") val timestamp: Long,
    @ColumnInfo(name = "expiry_date") val expiryDate: Long?
)

object StockStatusCalculator {
    private const val MILLIS_PER_DAY = 86_400_000L

    fun startOfDayMs(timeMs: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = timeMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun endOfDayMs(timeMs: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = timeMs
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        return cal.timeInMillis
    }

    fun addDaysFromTodayStart(days: Int): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = startOfDayMs()
            add(Calendar.DAY_OF_YEAR, days)
        }
        return cal.timeInMillis
    }

    fun daysUntilExpiry(expiryDateMs: Long, nowMs: Long = System.currentTimeMillis()): Long {
        val diffMs = startOfDayMs(expiryDateMs) - startOfDayMs(nowMs)
        return (diffMs.toDouble() / MILLIS_PER_DAY).roundToLong()
    }

    fun getAvailabilityStatus(availableStock: Int, minStock: Int): StockAvailabilityStatus {
        return when {
            availableStock <= 0 -> StockAvailabilityStatus.HABIS
            availableStock <= minStock -> StockAvailabilityStatus.MENIPIS
            else -> StockAvailabilityStatus.TERSEDIA
        }
    }

    fun getExpiryStatus(
        hasExpiry: Boolean,
        expiryDateMs: Long?,
        warningDays: Int = 7,
        criticalDays: Int = 3,
        nowMs: Long = System.currentTimeMillis()
    ): ExpiryStatus {
        if (!hasExpiry || expiryDateMs == null) return ExpiryStatus.TIDAK_ADA
        val daysLeft = daysUntilExpiry(expiryDateMs, nowMs)
        return when {
            daysLeft < 0 -> ExpiryStatus.KEDALUWARSA
            daysLeft <= criticalDays -> ExpiryStatus.KRITIS
            daysLeft <= warningDays -> ExpiryStatus.HAMPIR_EXP
            else -> ExpiryStatus.AMAN
        }
    }
}