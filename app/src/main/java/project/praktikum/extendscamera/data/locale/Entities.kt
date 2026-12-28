package project.praktikum.extendscamera.data.locale

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object ProductCategory {
    const val ROTI = "Roti"
    const val SNACK = "Snack"
    const val MINUMAN = "Minuman"
    val DEFAULTS = listOf(ROTI, SNACK, MINUMAN)
}

object MovementType {
    const val IN = "IN"
    const val SALE = "SALE"
    const val EXPIRED_DISPOSAL = "EXPIRED_DISPOSAL"
    const val ADJUSTMENT = "ADJUSTMENT"
}

@Entity(
    tableName = "products",
    indices = [Index(value = ["barcode"], unique = true)]
)
data class ProductEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val barcode: String? = null,
    val name: String,
    val category: String,
    @ColumnInfo(name = "sell_price") val sellPrice: Long,
    @ColumnInfo(name = "buy_price") val buyPrice: Long? = null,
    @ColumnInfo(name = "min_stock") val minStock: Int = 5,
    @ColumnInfo(name = "has_expiry") val hasExpiry: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "stock_batches",
    foreignKeys = [
        ForeignKey(
            entity = ProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["product_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["product_id"]), Index(value = ["expiry_date"])]
)
data class StockBatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "product_id") val productId: Long,
    @ColumnInfo(name = "qty_in") val qtyIn: Int,
    @ColumnInfo(name = "qty_remaining") val qtyRemaining: Int,
    @ColumnInfo(name = "expiry_date") val expiryDate: Long? = null,
    @ColumnInfo(name = "added_at") val addedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "transactions",
    indices = [Index(value = ["invoice_code"], unique = true)]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "invoice_code") val invoiceCode: String,
    @ColumnInfo(name = "total_amount") val totalAmount: Long,
    @ColumnInfo(name = "cash_received") val cashReceived: Long,
    @ColumnInfo(name = "change_amount") val changeAmount: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "transaction_items",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["product_id"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = StockBatchEntity::class,
            parentColumns = ["id"],
            childColumns = ["batch_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["transaction_id"]),
        Index(value = ["product_id"]),
        Index(value = ["batch_id"])
    ]
)
data class TransactionItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "transaction_id") val transactionId: Long,
    @ColumnInfo(name = "product_id") val productId: Long?,
    @ColumnInfo(name = "batch_id") val batchId: Long?,
    @ColumnInfo(name = "product_name_snapshot") val productNameSnapshot: String,
    @ColumnInfo(name = "unit_price") val unitPrice: Long,
    @ColumnInfo(name = "buy_price_snapshot") val buyPriceSnapshot: Long? = null,
    val qty: Int,
    val subtotal: Long
)

@Entity(
    tableName = "stock_movements",
    foreignKeys = [
        ForeignKey(
            entity = StockBatchEntity::class,
            parentColumns = ["id"],
            childColumns = ["batch_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["batch_id"])]
)
data class StockMovementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "batch_id") val batchId: Long,
    val type: String,
    val qty: Int,
    val note: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)