package project.praktikum.extendscamera.data.locale

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Database(
    entities = [
        ProductEntity::class,
        StockBatchEntity::class,
        TransactionEntity::class,
        TransactionItemEntity::class,
        StockMovementEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun inventoryDao(): InventoryDao
    abstract fun posDao(): PosDao

    suspend fun seedDemoDataIfEmpty() = withContext(Dispatchers.IO) {
        val dao = inventoryDao()
        if (dao.countProducts() > 0) return@withContext

        // 1. Roti kemasan dengan 2 batch (uji FEFO: batch H+2 dipotong lebih dulu)
        val rotiId = dao.addNewProductWithStock(
            barcode = "8990001000011",
            name = "Roti Cokelat Kemasan",
            category = ProductCategory.ROTI,
            sellPrice = 5000,
            buyPrice = 3500,
            minStock = 5,
            hasExpiry = true,
            qtyIn = 3,
            expiryDateMs = StockStatusCalculator.addDaysFromTodayStart(2),
            note = "Kulakan batch pertama"
        )
        dao.addStockToExistingProduct(
            productId = rotiId,
            qtyIn = 8,
            expiryDateMs = StockStatusCalculator.addDaysFromTodayStart(14),
            note = "Kulakan batch kedua"
        )

        // 2. Snack kemasan (Hampir EXP + Stok Menipis)
        dao.addNewProductWithStock(
            barcode = "8990001000028",
            name = "Keripik Singkong Balado",
            category = ProductCategory.SNACK,
            sellPrice = 3000,
            buyPrice = 2000,
            minStock = 5,
            hasExpiry = true,
            qtyIn = 4,
            expiryDateMs = StockStatusCalculator.addDaysFromTodayStart(5)
        )

        // 3. Jajanan tanpa barcode & tanpa tanggal EXP
        dao.addNewProductWithStock(
            barcode = null,
            name = "Lemper Ayam Kantin",
            category = ProductCategory.SNACK,
            sellPrice = 2000,
            buyPrice = 1200,
            minStock = 5,
            hasExpiry = false,
            qtyIn = 15,
            expiryDateMs = null
        )

        // 4. Minuman kemasan (Aman)
        dao.addNewProductWithStock(
            barcode = "8990001000035",
            name = "Teh Botol 350ml",
            category = ProductCategory.MINUMAN,
            sellPrice = 6000,
            buyPrice = 4200,
            minStock = 6,
            hasExpiry = true,
            qtyIn = 12,
            expiryDateMs = StockStatusCalculator.addDaysFromTodayStart(60)
        )

        // 5. Produk demo dengan stok kedaluwarsa (terkunci di kasir)
        dao.addNewProductWithStock(
            barcode = "8990001000042",
            name = "Roti Sisir Demo EXP",
            category = ProductCategory.ROTI,
            sellPrice = 4000,
            buyPrice = 2800,
            minStock = 4,
            hasExpiry = true,
            qtyIn = 2,
            expiryDateMs = StockStatusCalculator.addDaysFromTodayStart(-2),
            note = "Contoh batch sudah kedaluwarsa"
        )
    }

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "extends_camera_pos.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}