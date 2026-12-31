package project.praktikum.extendscamera.data.locale

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
abstract class InventoryDao {

    @Query("SELECT COUNT(*) FROM products")
    abstract suspend fun countProducts(): Int

    @Query("SELECT * FROM products WHERE barcode = :barcode LIMIT 1")
    abstract suspend fun findByBarcode(barcode: String): ProductEntity?

    @Query("SELECT * FROM products WHERE id = :productId LIMIT 1")
    abstract suspend fun findProductById(productId: Long): ProductEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertProduct(product: ProductEntity): Long

    @Update
    abstract suspend fun updateProduct(product: ProductEntity)

    @Delete
    abstract suspend fun deleteProduct(product: ProductEntity)

    @Insert
    abstract suspend fun insertBatch(batch: StockBatchEntity): Long

    @Query("SELECT * FROM stock_batches WHERE id = :batchId LIMIT 1")
    abstract suspend fun getBatchById(batchId: Long): StockBatchEntity?

    @Query("UPDATE stock_batches SET qty_remaining = :qtyRemaining WHERE id = :batchId")
    abstract suspend fun updateBatchQtyRemaining(batchId: Long, qtyRemaining: Int)

    @Insert
    abstract suspend fun insertMovement(movement: StockMovementEntity): Long

    @Query(
        """
        SELECT
            p.id, p.barcode, p.name, p.category, p.sell_price, p.buy_price,
            p.min_stock, p.has_expiry,
            COALESCE(SUM(CASE
                WHEN b.qty_remaining > 0 AND (p.has_expiry = 0 OR b.expiry_date IS NULL OR b.expiry_date >= :startOfTodayMs)
                THEN b.qty_remaining ELSE 0
            END), 0) AS available_stock,
            COALESCE(SUM(CASE
                WHEN b.qty_remaining > 0 AND p.has_expiry = 1 AND b.expiry_date IS NOT NULL AND b.expiry_date < :startOfTodayMs
                THEN b.qty_remaining ELSE 0
            END), 0) AS expired_stock,
            MIN(CASE
                WHEN b.qty_remaining > 0 AND p.has_expiry = 1 AND b.expiry_date IS NOT NULL
                THEN b.expiry_date
            END) AS nearest_expiry
        FROM products p
        LEFT JOIN stock_batches b ON b.product_id = p.id
        GROUP BY p.id
        ORDER BY p.name ASC
        """
    )
    abstract fun observeProductsWithStock(startOfTodayMs: Long): Flow<List<ProductWithStock>>

    @Query(
        """
        SELECT
            p.id, p.barcode, p.name, p.category, p.sell_price, p.buy_price,
            p.min_stock, p.has_expiry,
            COALESCE(SUM(CASE
                WHEN b.qty_remaining > 0 AND (p.has_expiry = 0 OR b.expiry_date IS NULL OR b.expiry_date >= :startOfTodayMs)
                THEN b.qty_remaining ELSE 0
            END), 0) AS available_stock,
            COALESCE(SUM(CASE
                WHEN b.qty_remaining > 0 AND p.has_expiry = 1 AND b.expiry_date IS NOT NULL AND b.expiry_date < :startOfTodayMs
                THEN b.qty_remaining ELSE 0
            END), 0) AS expired_stock,
            MIN(CASE
                WHEN b.qty_remaining > 0 AND p.has_expiry = 1 AND b.expiry_date IS NOT NULL
                THEN b.expiry_date
            END) AS nearest_expiry
        FROM products p
        LEFT JOIN stock_batches b ON b.product_id = p.id
        GROUP BY p.id
        ORDER BY p.name ASC
        """
    )
    abstract suspend fun getProductsWithStockOnce(startOfTodayMs: Long): List<ProductWithStock>

    @Query(
        """
        SELECT * FROM stock_batches
        WHERE product_id = :productId AND qty_remaining > 0
        ORDER BY CASE WHEN expiry_date IS NULL THEN 1 ELSE 0 END ASC, expiry_date ASC, added_at ASC, id ASC
        """
    )
    abstract suspend fun getActiveBatchesForProduct(productId: Long): List<StockBatchEntity>

    @Transaction
    open suspend fun adjustStockBatch(
        batchId: Long,
        newPhysicalQty: Int,
        reason: String? = null
    ): Int {
        require(newPhysicalQty >= 0) { "Stok fisik tidak boleh negatif." }
        val batch = getBatchById(batchId)
            ?: throw IllegalArgumentException("Batch tidak ditemukan.")
        val oldQty = batch.qtyRemaining
        val delta = newPhysicalQty - oldQty
        if (delta == 0) return 0

        updateBatchQtyRemaining(batchId, newPhysicalQty)
        val cleanReason = reason?.trim()?.ifBlank { null }
        val autoNote = "Stok opname: $oldQty → $newPhysicalQty"
        insertMovement(
            StockMovementEntity(
                batchId = batchId,
                type = MovementType.ADJUSTMENT,
                qty = delta,
                note = if (cleanReason != null) "$autoNote ($cleanReason)" else autoNote
            )
        )
        return delta
    }

    @Query(
        """
        SELECT
            m.id AS movement_id,
            m.batch_id AS batch_id,
            b.product_id AS product_id,
            p.name AS product_name,
            m.type AS type,
            m.qty AS qty,
            m.note AS note,
            m.timestamp AS timestamp,
            b.expiry_date AS expiry_date
        FROM stock_movements m
        INNER JOIN stock_batches b ON b.id = m.batch_id
        INNER JOIN products p ON p.id = b.product_id
        WHERE (:productId IS NULL OR b.product_id = :productId)
        ORDER BY m.timestamp DESC, m.id DESC
        LIMIT :limit
        """
    )
    abstract suspend fun getStockMovementHistory(
        productId: Long? = null,
        limit: Int = 150
    ): List<StockMovementHistoryItem>

    @Query(
        """
        SELECT
            b.id AS batch_id,
            p.id AS product_id,
            p.name AS product_name,
            p.category AS category,
            b.qty_remaining AS qty_remaining,
            b.expiry_date AS expiry_date,
            b.added_at AS added_at
        FROM stock_batches b
        INNER JOIN products p ON p.id = b.product_id
        WHERE p.has_expiry = 1
          AND b.expiry_date IS NOT NULL
          AND b.qty_remaining > 0
        ORDER BY b.expiry_date ASC, b.added_at ASC
        """
    )
    abstract fun observeExpiryBatches(): Flow<List<ExpiryBatchDetail>>

    @Query(
        """
        SELECT
            b.id AS batch_id,
            p.id AS product_id,
            p.name AS product_name,
            p.category AS category,
            b.qty_remaining AS qty_remaining,
            b.expiry_date AS expiry_date,
            b.added_at AS added_at
        FROM stock_batches b
        INNER JOIN products p ON p.id = b.product_id
        WHERE p.has_expiry = 1
          AND b.expiry_date IS NOT NULL
          AND b.qty_remaining > 0
          AND b.expiry_date <= :maxExpiryMs
        ORDER BY b.expiry_date ASC
        """
    )
    abstract suspend fun getExpiryBatchesUntil(maxExpiryMs: Long): List<ExpiryBatchDetail>

    @Transaction
    open suspend fun addNewProductWithStock(
        barcode: String?,
        name: String,
        category: String,
        sellPrice: Long,
        buyPrice: Long?,
        minStock: Int,
        hasExpiry: Boolean,
        qtyIn: Int,
        expiryDateMs: Long?,
        note: String? = null
    ): Long {
        require(name.isNotBlank()) { "Nama produk wajib diisi." }
        require(sellPrice >= 0) { "Harga jual tidak boleh negatif." }
        require(qtyIn >= 0) { "Jumlah stok awal tidak boleh negatif." }

        val cleanBarcode = barcode?.trim()?.ifBlank { null }
        val productId = insertProduct(
            ProductEntity(
                barcode = cleanBarcode,
                name = name.trim(),
                category = category.trim().ifBlank { ProductCategory.SNACK },
                sellPrice = sellPrice,
                buyPrice = buyPrice,
                minStock = minStock.coerceAtLeast(0),
                hasExpiry = hasExpiry
            )
        )

        if (qtyIn > 0) {
            val normalizedExpiry = if (hasExpiry && expiryDateMs != null) {
                StockStatusCalculator.startOfDayMs(expiryDateMs)
            } else {
                null
            }
            val batchId = insertBatch(
                StockBatchEntity(
                    productId = productId,
                    qtyIn = qtyIn,
                    qtyRemaining = qtyIn,
                    expiryDate = normalizedExpiry
                )
            )
            insertMovement(
                StockMovementEntity(
                    batchId = batchId,
                    type = MovementType.IN,
                    qty = qtyIn,
                    note = note ?: "Stok awal produk baru"
                )
            )
        }
        return productId
    }

    @Transaction
    open suspend fun addStockToExistingProduct(
        productId: Long,
        qtyIn: Int,
        expiryDateMs: Long?,
        note: String? = null
    ): Long {
        require(qtyIn > 0) { "Jumlah stok masuk harus lebih dari 0." }
        val product = findProductById(productId)
            ?: throw IllegalArgumentException("Produk tidak ditemukan.")

        val normalizedExpiry = if (product.hasExpiry && expiryDateMs != null) {
            StockStatusCalculator.startOfDayMs(expiryDateMs)
        } else {
            null
        }

        val batchId = insertBatch(
            StockBatchEntity(
                productId = product.id,
                qtyIn = qtyIn,
                qtyRemaining = qtyIn,
                expiryDate = normalizedExpiry
            )
        )
        insertMovement(
            StockMovementEntity(
                batchId = batchId,
                type = MovementType.IN,
                qty = qtyIn,
                note = note ?: "Stok masuk (kulakan)"
            )
        )
        return batchId
    }

    @Transaction
    open suspend fun disposeExpiredBatch(
        batchId: Long,
        note: String? = null
    ): Boolean {
        val batch = getBatchById(batchId) ?: return false
        if (batch.qtyRemaining <= 0) return false

        val disposedQty = batch.qtyRemaining
        updateBatchQtyRemaining(batchId, 0)
        insertMovement(
            StockMovementEntity(
                batchId = batchId,
                type = MovementType.EXPIRED_DISPOSAL,
                qty = disposedQty,
                note = note ?: "Ditarik/dibuang karena kedaluwarsa"
            )
        )
        return true
    }
}