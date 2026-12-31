package project.praktikum.extendscamera.data.locale

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Dao
abstract class PosDao {

    @Query("SELECT * FROM products WHERE id = :productId LIMIT 1")
    abstract suspend fun getProductById(productId: Long): ProductEntity?

    @Query(
        """
        SELECT * FROM stock_batches
        WHERE product_id = :productId
          AND qty_remaining > 0
          AND (:ignoreExpiry = 1 OR expiry_date IS NULL OR expiry_date >= :startOfTodayMs)
        ORDER BY
          CASE WHEN expiry_date IS NULL THEN 1 ELSE 0 END ASC,
          expiry_date ASC,
          added_at ASC,
          id ASC
        """
    )
    abstract suspend fun getSellableBatchesFefo(
        productId: Long,
        ignoreExpiry: Boolean,
        startOfTodayMs: Long
    ): List<StockBatchEntity>

    @Query("UPDATE stock_batches SET qty_remaining = :qtyRemaining WHERE id = :batchId")
    abstract suspend fun updateBatchQtyRemaining(batchId: Long, qtyRemaining: Int)

    @Insert
    abstract suspend fun insertTransaction(transaction: TransactionEntity): Long

    @Insert
    abstract suspend fun insertTransactionItems(items: List<TransactionItemEntity>)

    @Query("SELECT * FROM transaction_items WHERE transaction_id = :transactionId ORDER BY id ASC")
    abstract suspend fun getTransactionItems(transactionId: Long): List<TransactionItemEntity>

    @Query("SELECT * FROM transactions WHERE id = :transactionId LIMIT 1")
    abstract suspend fun getTransactionById(transactionId: Long): TransactionEntity?

    @Insert
    abstract suspend fun insertMovements(movements: List<StockMovementEntity>)

    @Query(
        """
        SELECT * FROM transactions
        WHERE created_at BETWEEN :startMs AND :endMs
        ORDER BY created_at DESC
        """
    )
    abstract fun observeTransactions(startMs: Long, endMs: Long): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT
            COALESCE(SUM(ti.subtotal), 0) AS total_revenue,
            COUNT(DISTINCT t.id) AS total_transactions,
            COALESCE(SUM(CASE WHEN ti.buy_price_snapshot IS NOT NULL
                THEN (ti.unit_price - ti.buy_price_snapshot) * ti.qty
                ELSE 0 END), 0) AS estimated_profit
        FROM transactions t
        INNER JOIN transaction_items ti ON ti.transaction_id = t.id
        WHERE t.created_at BETWEEN :startMs AND :endMs
        """
    )
    abstract fun observeDailySummary(startMs: Long, endMs: Long): Flow<DailySalesSummary>

    @Query(
        """
        SELECT
            ti.product_name_snapshot AS product_name,
            COALESCE(SUM(ti.qty), 0) AS total_qty,
            COALESCE(SUM(ti.subtotal), 0) AS total_sales
        FROM transaction_items ti
        INNER JOIN transactions t ON t.id = ti.transaction_id
        WHERE t.created_at BETWEEN :startMs AND :endMs
        GROUP BY ti.product_name_snapshot
        ORDER BY total_qty DESC
        LIMIT :limit
        """
    )
    abstract fun observeTopProducts(
        startMs: Long,
        endMs: Long,
        limit: Int = 5
    ): Flow<List<TopProductItem>>

    private data class PlannedDeduction(
        val product: ProductEntity,
        val batch: StockBatchEntity,
        val takeQty: Int
    )

    @Transaction
    open suspend fun checkoutFefo(
        cartItems: List<CartItem>,
        cashReceived: Long,
        nowMs: Long = System.currentTimeMillis()
    ): CheckoutResult {
        require(cartItems.isNotEmpty()) { "Keranjang masih kosong." }

        val mergedItems = cartItems
            .groupBy { it.productId }
            .mapValues { entry -> entry.value.sumOf { it.qty } }

        val startOfToday = StockStatusCalculator.startOfDayMs(nowMs)
        val deductions = mutableListOf<PlannedDeduction>()
        var totalAmount = 0L

        for ((productId, qtyNeeded) in mergedItems) {
            require(qtyNeeded > 0) { "Jumlah pembelian harus lebih dari 0." }
            val product = getProductById(productId)
                ?: throw IllegalStateException("Produk dengan ID $productId tidak ditemukan.")

            val batches = getSellableBatchesFefo(
                productId = product.id,
                ignoreExpiry = !product.hasExpiry,
                startOfTodayMs = startOfToday
            )

            val available = batches.sumOf { it.qtyRemaining }
            if (available < qtyNeeded) {
                throw IllegalStateException(
                    "Stok layak jual ${product.name} tidak cukup (sisa $available, diminta $qtyNeeded)."
                )
            }

            var remainingToTake = qtyNeeded
            for (batch in batches) {
                if (remainingToTake <= 0) break
                val take = minOf(batch.qtyRemaining, remainingToTake)
                deductions.add(PlannedDeduction(product, batch, take))
                remainingToTake -= take
            }

            totalAmount += product.sellPrice * qtyNeeded
        }

        require(cashReceived >= totalAmount) {
            "Uang bayar kurang dari total belanja (total Rp$totalAmount)."
        }

        val changeAmount = cashReceived - totalAmount
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(nowMs))
        val invoiceCode = "TRX-$stamp"

        val transactionId = insertTransaction(
            TransactionEntity(
                invoiceCode = invoiceCode,
                totalAmount = totalAmount,
                cashReceived = cashReceived,
                changeAmount = changeAmount,
                createdAt = nowMs
            )
        )

        val transactionItems = mutableListOf<TransactionItemEntity>()
        val movements = mutableListOf<StockMovementEntity>()

        for (plan in deductions) {
            val newQty = plan.batch.qtyRemaining - plan.takeQty
            updateBatchQtyRemaining(plan.batch.id, newQty)

            transactionItems.add(
                TransactionItemEntity(
                    transactionId = transactionId,
                    productId = plan.product.id,
                    batchId = plan.batch.id,
                    productNameSnapshot = plan.product.name,
                    unitPrice = plan.product.sellPrice,
                    buyPriceSnapshot = plan.product.buyPrice,
                    qty = plan.takeQty,
                    subtotal = plan.product.sellPrice * plan.takeQty
                )
            )

            movements.add(
                StockMovementEntity(
                    batchId = plan.batch.id,
                    type = MovementType.SALE,
                    qty = plan.takeQty,
                    note = "Penjualan $invoiceCode",
                    timestamp = nowMs
                )
            )
        }

        insertTransactionItems(transactionItems)
        insertMovements(movements)

        return CheckoutResult(
            transactionId = transactionId,
            invoiceCode = invoiceCode,
            totalAmount = totalAmount,
            cashReceived = cashReceived,
            changeAmount = changeAmount
        )
    }
}