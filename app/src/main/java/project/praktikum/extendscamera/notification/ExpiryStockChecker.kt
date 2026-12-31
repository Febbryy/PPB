package project.praktikum.extendscamera.notification

import project.praktikum.extendscamera.data.locale.AppDatabase
import project.praktikum.extendscamera.data.locale.ExpiryStatus
import project.praktikum.extendscamera.data.locale.ProductWithStock
import project.praktikum.extendscamera.data.locale.StockAvailabilityStatus
import project.praktikum.extendscamera.data.locale.StockStatusCalculator

data class ExpiryStockAlertSummary(
    val expiredBatchCount: Int,
    val expiredUnitCount: Int,
    val criticalBatchCount: Int,
    val warningBatchCount: Int,
    val warningDays: Int,
    val lowStockProducts: List<ProductWithStock>,
    val urgentBatchDescriptions: List<String>
) {
    val lowStockCount: Int get() = lowStockProducts.size
    val hasUrgentIssue: Boolean
        get() = expiredBatchCount > 0 || criticalBatchCount > 0 || warningBatchCount > 0 || lowStockCount > 0
}

object ExpiryStockChecker {

    suspend fun check(db: AppDatabase, warningDays: Int = 7): ExpiryStockAlertSummary {
        val todayStart = StockStatusCalculator.startOfDayMs()
        val maxExpiryMs = StockStatusCalculator.addDaysFromTodayStart(warningDays.coerceAtLeast(1))

        val candidateBatches = db.inventoryDao().getExpiryBatchesUntil(maxExpiryMs)
        val allProducts = db.inventoryDao().getProductsWithStockOnce(todayStart)

        var expiredBatchCount = 0
        var expiredUnitCount = 0
        var criticalBatchCount = 0
        var warningBatchCount = 0
        val descriptions = mutableListOf<String>()

        val safeWarningDays = warningDays.coerceAtLeast(1)
        for (batch in candidateBatches) {
            val daysLeft = StockStatusCalculator.daysUntilExpiry(batch.expiryDate)
            val status = StockStatusCalculator.getExpiryStatus(
                hasExpiry = true,
                expiryDateMs = batch.expiryDate,
                warningDays = safeWarningDays,
                criticalDays = 3
            )
            val label = when (status) {
                ExpiryStatus.KEDALUWARSA -> {
                    expiredBatchCount++
                    expiredUnitCount += batch.qtyRemaining
                    "Kedaluwarsa"
                }
                ExpiryStatus.KRITIS -> {
                    criticalBatchCount++
                    "Kritis"
                }
                ExpiryStatus.HAMPIR_EXP -> {
                    warningBatchCount++
                    "Hampir EXP"
                }
                else -> continue
            }
            if (descriptions.size < 8) {
                val dayInfo = when {
                    daysLeft < 0 -> "lewat ${-daysLeft} hari"
                    daysLeft == 0L -> "hari ini"
                    else -> "sisa $daysLeft hari"
                }
                descriptions.add("${batch.productName} ($dayInfo, ${batch.qtyRemaining} pcs) [$label]")
            }
        }

        val lowStockProducts = allProducts.filter { p ->
            StockStatusCalculator.getAvailabilityStatus(p.availableStock, p.minStock) !=
                    StockAvailabilityStatus.TERSEDIA
        }

        return ExpiryStockAlertSummary(
            expiredBatchCount = expiredBatchCount,
            expiredUnitCount = expiredUnitCount,
            criticalBatchCount = criticalBatchCount,
            warningBatchCount = warningBatchCount,
            warningDays = safeWarningDays,
            lowStockProducts = lowStockProducts,
            urgentBatchDescriptions = descriptions
        )
    }
}
