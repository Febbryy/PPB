package project.praktikum.extendscamera.utils

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.sqlite.SQLiteConstraintException
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import project.praktikum.extendscamera.MainActivity
import project.praktikum.extendscamera.R
import project.praktikum.extendscamera.data.locale.AppDatabase
import project.praktikum.extendscamera.data.locale.ProductCategory
import project.praktikum.extendscamera.data.locale.ProductEntity
import project.praktikum.extendscamera.databinding.DialogAddProductBinding
import project.praktikum.extendscamera.databinding.DialogAddStockBinding
import java.util.Calendar

object InventoryDialogHelper {

    fun showNewProductDialog(
        context: Context,
        scope: CoroutineScope,
        db: AppDatabase,
        prefillBarcode: String? = null,
        prefillExpiryMs: Long? = null,
        onSaved: (productId: Long, usedExpiry: Boolean) -> Unit = { _, _ -> }
    ) {
        val binding = DialogAddProductBinding.inflate(LayoutInflater.from(context))
        var selectedExpiryMs: Long? = prefillExpiryMs

        if (!prefillBarcode.isNullOrBlank()) {
            binding.etBarcode.setText(prefillBarcode.trim())
        }

        fun updateExpiryUi() {
            val hasExp = binding.cbHasExpiry.isChecked
            binding.layoutExpiryPicker.visibility = if (hasExp) View.VISIBLE else View.GONE
            binding.tvExpiryValue.text = if (selectedExpiryMs != null) {
                "EXP: ${FormatUtils.formatDateShort(selectedExpiryMs!!)}"
            } else {
                "EXP: Belum dipilih"
            }
        }

        updateExpiryUi()
        binding.cbHasExpiry.setOnCheckedChangeListener { _, _ -> updateExpiryUi() }
        binding.btnPickExpiry.setOnClickListener {
            openDatePicker(context, selectedExpiryMs) { pickedMs ->
                selectedExpiryMs = pickedMs
                updateExpiryUi()
            }
        }
        binding.btnScanExpiry.setOnClickListener {
            launchExpiryOcrScanner(context) { pickedMs ->
                selectedExpiryMs = pickedMs
                updateExpiryUi()
            }
        }

        val dialog = AlertDialog.Builder(context)
            .setTitle("Produk Baru + Stok Awal")
            .setView(binding.root)
            .setPositiveButton("Simpan", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveButton.setOnClickListener {
                val name = binding.etProductName.text.toString().trim()
                val barcode = binding.etBarcode.text.toString().trim().ifBlank { null }
                val sellPrice = binding.etSellPrice.text.toString().trim().toLongOrNull()
                val buyPriceText = binding.etBuyPrice.text.toString().trim()
                val buyPrice = if (buyPriceText.isEmpty()) null else buyPriceText.toLongOrNull()
                val qtyIn = binding.etInitialQty.text.toString().trim().toIntOrNull()
                val minStock = binding.etMinStock.text.toString().trim().toIntOrNull() ?: 5
                val hasExpiry = binding.cbHasExpiry.isChecked

                val category = when (binding.rgCategory.checkedRadioButtonId) {
                    R.id.rbCatSnack -> ProductCategory.SNACK
                    R.id.rbCatMinuman -> ProductCategory.MINUMAN
                    else -> ProductCategory.ROTI
                }

                when {
                    name.isBlank() -> {
                        binding.etProductName.error = "Nama produk wajib diisi"
                        return@setOnClickListener
                    }
                    sellPrice == null || sellPrice < 0L -> {
                        binding.etSellPrice.error = "Isi harga jual dengan benar"
                        return@setOnClickListener
                    }
                    buyPriceText.isNotEmpty() && (buyPrice == null || buyPrice < 0L) -> {
                        binding.etBuyPrice.error = "Harga beli tidak valid"
                        return@setOnClickListener
                    }
                    qtyIn == null || qtyIn < 0 -> {
                        binding.etInitialQty.error = "Jumlah stok awal tidak valid"
                        return@setOnClickListener
                    }
                    hasExpiry && qtyIn > 0 && selectedExpiryMs == null -> {
                        Toast.makeText(
                            context,
                            "Pilih tanggal EXP atau hapus centang jika produk tanpa EXP.",
                            Toast.LENGTH_LONG
                        ).show()
                        return@setOnClickListener
                    }
                }

                saveButton.isEnabled = false
                scope.launch {
                    try {
                        val expiryToSave = if (hasExpiry && qtyIn > 0) selectedExpiryMs else null
                        val productId = withContext(Dispatchers.IO) {
                            db.inventoryDao().addNewProductWithStock(
                                barcode = barcode,
                                name = name,
                                category = category,
                                sellPrice = sellPrice,
                                buyPrice = buyPrice,
                                minStock = minStock,
                                hasExpiry = hasExpiry,
                                qtyIn = qtyIn,
                                expiryDateMs = expiryToSave
                            )
                        }
                        Toast.makeText(context, "$name tersimpan ke inventaris.", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                        onSaved(productId, expiryToSave != null)
                    } catch (_: SQLiteConstraintException) {
                        saveButton.isEnabled = true
                        Toast.makeText(
                            context,
                            "Barcode tersebut sudah terdaftar. Scan ulang untuk menambah stok.",
                            Toast.LENGTH_LONG
                        ).show()
                    } catch (e: Exception) {
                        saveButton.isEnabled = true
                        Toast.makeText(context, "Gagal menyimpan: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        dialog.show()
    }

    fun showAddStockDialog(
        context: Context,
        scope: CoroutineScope,
        db: AppDatabase,
        product: ProductEntity,
        prefillExpiryMs: Long? = null,
        onSaved: (batchId: Long, usedExpiry: Boolean) -> Unit = { _, _ -> }
    ) {
        val binding = DialogAddStockBinding.inflate(LayoutInflater.from(context))
        var selectedExpiryMs: Long? = if (product.hasExpiry) prefillExpiryMs else null

        binding.tvExistingName.text = product.name
        val barcodeLabel = product.barcode ?: "Tanpa barcode"
        binding.tvExistingMeta.text =
            "${product.category} • ${FormatUtils.formatRupiah(product.sellPrice)} • $barcodeLabel"

        fun updateExpiryUi() {
            if (product.hasExpiry) {
                binding.layoutExistingExpiry.visibility = View.VISIBLE
                binding.tvNoExpiryNote.visibility = View.GONE
                binding.tvExistingExpiryValue.text = if (selectedExpiryMs != null) {
                    "EXP: ${FormatUtils.formatDateShort(selectedExpiryMs!!)}"
                } else {
                    "EXP: Belum dipilih"
                }
            } else {
                binding.layoutExistingExpiry.visibility = View.GONE
                binding.tvNoExpiryNote.visibility = View.VISIBLE
            }
        }

        updateExpiryUi()
        binding.btnPickExistingExpiry.setOnClickListener {
            openDatePicker(context, selectedExpiryMs) { pickedMs ->
                selectedExpiryMs = pickedMs
                updateExpiryUi()
            }
        }
        binding.btnScanExistingExpiry.setOnClickListener {
            launchExpiryOcrScanner(context) { pickedMs ->
                selectedExpiryMs = pickedMs
                updateExpiryUi()
            }
        }

        val dialog = AlertDialog.Builder(context)
            .setTitle("Tambah Stok Masuk")
            .setView(binding.root)
            .setPositiveButton("Simpan", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveButton.setOnClickListener {
                val qtyIn = binding.etStockQtyIn.text.toString().trim().toIntOrNull()
                val note = binding.etStockNote.text.toString().trim().ifBlank { null }

                when {
                    qtyIn == null || qtyIn <= 0 -> {
                        binding.etStockQtyIn.error = "Masukkan jumlah lebih dari 0"
                        return@setOnClickListener
                    }
                    product.hasExpiry && selectedExpiryMs == null -> {
                        Toast.makeText(
                            context,
                            "Pilih tanggal EXP untuk barang masuk ini.",
                            Toast.LENGTH_LONG
                        ).show()
                        return@setOnClickListener
                    }
                }

                saveButton.isEnabled = false
                scope.launch {
                    try {
                        val expiryToSave = if (product.hasExpiry) selectedExpiryMs else null
                        val batchId = withContext(Dispatchers.IO) {
                            db.inventoryDao().addStockToExistingProduct(
                                productId = product.id,
                                qtyIn = qtyIn,
                                expiryDateMs = expiryToSave,
                                note = note
                            )
                        }
                        Toast.makeText(
                            context,
                            "Stok ${product.name} bertambah +$qtyIn.",
                            Toast.LENGTH_SHORT
                        ).show()
                        dialog.dismiss()
                        onSaved(batchId, expiryToSave != null)
                    } catch (e: Exception) {
                        saveButton.isEnabled = true
                        Toast.makeText(context, "Gagal menyimpan stok: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        dialog.show()
    }

    /**
     * Membuka MainActivity dalam mode PURPOSE_OCR_EXPIRY dan menerima tanggal EXP
     * hasil OCR kamera kembali ke dialog. Memakai ActivityResultRegistry dengan key unik
     * agar aman didaftarkan saat dialog sudah terbuka, lalu dilepas setelah selesai.
     */
    private fun launchExpiryOcrScanner(context: Context, onPicked: (Long) -> Unit) {
        val activity = context.findActivity() ?: run {
            Toast.makeText(context, "Kamera tidak tersedia dari konteks ini.", Toast.LENGTH_SHORT).show()
            return
        }

        val registry = activity.activityResultRegistry
        val key = "ocr_expiry_${System.nanoTime()}"
        var launcherRef: ActivityResultLauncher<Intent>? = null

        val launcher = registry.register(
            key,
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            launcherRef?.unregister()
            launcherRef = null
            if (result.resultCode == Activity.RESULT_OK) {
                val ms = result.data?.getLongExtra(MainActivity.EXTRA_EXPIRY_DATE_MS, -1L) ?: -1L
                if (ms > 0L) {
                    onPicked(ms)
                } else {
                    Toast.makeText(context, "Tanggal EXP tidak terbaca.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        launcherRef = launcher

        val intent = Intent(activity, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SCAN_PURPOSE, MainActivity.PURPOSE_OCR_EXPIRY)
        launcher.launch(intent)
    }

    private fun Context.findActivity(): ComponentActivity? {
        var ctx: Context = this
        while (ctx is ContextWrapper) {
            if (ctx is ComponentActivity) return ctx
            ctx = ctx.baseContext
        }
        return ctx as? ComponentActivity
    }

    private fun openDatePicker(
        context: Context,
        initialMs: Long?,
        onPicked: (Long) -> Unit
    ) {
        val cal = Calendar.getInstance().apply {
            timeInMillis = initialMs ?: System.currentTimeMillis()
        }
        DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                val picked = Calendar.getInstance().apply {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, dayOfMonth)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                onPicked(picked.timeInMillis)
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }
}