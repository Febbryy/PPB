package project.praktikum.extendscamera.utils

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import project.praktikum.extendscamera.data.locale.AppDatabase
import project.praktikum.extendscamera.data.locale.MovementType
import project.praktikum.extendscamera.data.locale.ProductEntity
import project.praktikum.extendscamera.data.locale.StockBatchEntity
import project.praktikum.extendscamera.databinding.DialogMovementHistoryBinding
import project.praktikum.extendscamera.databinding.DialogStockOpnameBinding
import project.praktikum.extendscamera.databinding.ItemStockMovementBinding

object StockMovementDialogHelper {

    fun showOpnameDialog(
        context: Context,
        scope: CoroutineScope,
        db: AppDatabase,
        product: ProductEntity
    ) {
        scope.launch {
            val batches = withContext(Dispatchers.IO) {
                db.inventoryDao().getActiveBatchesForProduct(product.id)
            }

            if (batches.isEmpty()) {
                Toast.makeText(
                    context,
                    "Tidak ada batch dengan sisa stok pada ${product.name}. Gunakan + Stok jika ada barang masuk.",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            val binding = DialogStockOpnameBinding.inflate(LayoutInflater.from(context))
            binding.tvOpnameProductName.text = product.name

            val labels = batches.map { batch ->
                val expLabel = when {
                    !product.hasExpiry -> "Tanpa EXP"
                    batch.expiryDate != null -> "EXP ${FormatUtils.formatDateShort(batch.expiryDate)}"
                    else -> "Tanpa tanggal EXP"
                }
                "Batch #${batch.id} • $expLabel • Sisa ${batch.qtyRemaining}"
            }

            val spinnerAdapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_item,
                labels
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            binding.spinnerBatch.adapter = spinnerAdapter

            fun currentBatch(): StockBatchEntity =
                batches[binding.spinnerBatch.selectedItemPosition.coerceIn(0, batches.lastIndex)]

            fun updateDeltaLabel() {
                val batch = currentBatch()
                val inputText = binding.etPhysicalQty.text.toString().trim()
                val physical = inputText.toIntOrNull()
                if (inputText.isEmpty()) {
                    binding.tvOpnameDelta.text = "Masukkan jumlah stok fisik hasil hitung."
                    binding.tvOpnameDelta.setTextColor(Color.parseColor("#52525B"))
                    return
                }
                if (physical == null || physical < 0) {
                    binding.tvOpnameDelta.text = "Jumlah fisik tidak valid."
                    binding.tvOpnameDelta.setTextColor(Color.parseColor("#B91C1C"))
                    return
                }
                val delta = physical - batch.qtyRemaining
                when {
                    delta > 0 -> {
                        binding.tvOpnameDelta.text =
                            "Selisih: +$delta unit (stok tercatat ${batch.qtyRemaining} → $physical)"
                        binding.tvOpnameDelta.setTextColor(Color.parseColor("#15803D"))
                    }
                    delta < 0 -> {
                        binding.tvOpnameDelta.text =
                            "Selisih: $delta unit (stok tercatat ${batch.qtyRemaining} → $physical)"
                        binding.tvOpnameDelta.setTextColor(Color.parseColor("#B91C1C"))
                    }
                    else -> {
                        binding.tvOpnameDelta.text =
                            "Tidak ada perubahan (stok sudah sesuai: $physical unit)."
                        binding.tvOpnameDelta.setTextColor(Color.parseColor("#2563EB"))
                    }
                }
            }

            fun applyBatchSelection(batch: StockBatchEntity) {
                binding.tvRecordedStock.text = buildString {
                    append("Stok tercatat di sistem: ${batch.qtyRemaining} unit")
                    if (product.hasExpiry && batch.expiryDate != null) {
                        append(" • EXP ${FormatUtils.formatDateShort(batch.expiryDate)}")
                    }
                }
                binding.etPhysicalQty.setText(batch.qtyRemaining.toString())
                binding.etPhysicalQty.setSelection(binding.etPhysicalQty.text.length)
                updateDeltaLabel()
            }

            binding.spinnerBatch.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                    applyBatchSelection(batches[position])
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }

            binding.etPhysicalQty.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateDeltaLabel()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })

            applyBatchSelection(batches.first())

            val dialog = AlertDialog.Builder(context)
                .setTitle("Stok Opname / Penyesuaian")
                .setView(binding.root)
                .setPositiveButton("Simpan Opname", null)
                .setNeutralButton("Riwayat") { _, _ ->
                    showMovementHistoryDialog(
                        context = context,
                        scope = scope,
                        db = db,
                        productId = product.id,
                        productTitle = product.name
                    )
                }
                .setNegativeButton("Batal", null)
                .create()

            dialog.setOnShowListener {
                val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                saveButton.setOnClickListener {
                    val selected = currentBatch()
                    val physical = binding.etPhysicalQty.text.toString().trim().toIntOrNull()
                    if (physical == null || physical < 0) {
                        binding.etPhysicalQty.error = "Isi jumlah stok fisik yang valid (>= 0)"
                        return@setOnClickListener
                    }
                    val reason = binding.etOpnameReason.text.toString().trim().ifBlank { null }

                    saveButton.isEnabled = false
                    scope.launch {
                        try {
                            val delta = withContext(Dispatchers.IO) {
                                db.inventoryDao().adjustStockBatch(selected.id, physical, reason)
                            }
                            val msg = if (delta == 0) {
                                "Stok ${product.name} sudah sesuai, tidak ada perubahan."
                            } else {
                                "Opname ${product.name} tersimpan (${if (delta > 0) "+$delta" else "$delta"} unit)."
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            dialog.dismiss()
                        } catch (e: Exception) {
                            saveButton.isEnabled = true
                            Toast.makeText(
                                context,
                                "Gagal menyimpan opname: ${e.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }

            dialog.show()
        }
    }

    fun showMovementHistoryDialog(
        context: Context,
        scope: CoroutineScope,
        db: AppDatabase,
        productId: Long? = null,
        productTitle: String = "Semua Produk"
    ) {
        val binding = DialogMovementHistoryBinding.inflate(LayoutInflater.from(context))
        val title = if (productId == null) "Riwayat Pergerakan Stok" else "Riwayat Stok — $productTitle"

        val dialog = AlertDialog.Builder(context)
            .setTitle(title)
            .setView(binding.root)
            .setPositiveButton("Tutup", null)
            .create()
        dialog.show()

        binding.tvMovementSummary.text = "Memuat riwayat..."
        scope.launch {
            val items = withContext(Dispatchers.IO) {
                db.inventoryDao().getStockMovementHistory(productId, limit = 150)
            }
            if (!dialog.isShowing) return@launch

            binding.containerMovements.removeAllViews()
            binding.tvMovementSummary.text =
                "Menampilkan ${items.size} aktivitas terbaru (termasuk penyesuaian opname)."

            if (items.isEmpty()) {
                val empty = TextView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    text = "Belum ada catatan pergerakan stok."
                    textSize = 13f
                    setTextColor(Color.parseColor("#52525B"))
                    setPadding(8, 24, 8, 24)
                }
                binding.containerMovements.addView(empty)
                return@launch
            }

            val inflater = LayoutInflater.from(context)
            for (item in items) {
                val row = ItemStockMovementBinding.inflate(inflater, binding.containerMovements, false)
                val typeLabel: String
                val typeColor: Int
                val signedQty: String
                val qtyColor: Int

                when (item.type) {
                    MovementType.IN -> {
                        typeLabel = "MASUK"
                        typeColor = Color.parseColor("#15803D")
                        signedQty = "+${item.qty}"
                        qtyColor = Color.parseColor("#15803D")
                    }
                    MovementType.SALE -> {
                        typeLabel = "TERJUAL"
                        typeColor = Color.parseColor("#2563EB")
                        signedQty = "-${item.qty}"
                        qtyColor = Color.parseColor("#1D4ED8")
                    }
                    MovementType.EXPIRED_DISPOSAL -> {
                        typeLabel = "DIBUANG EXP"
                        typeColor = Color.parseColor("#B91C1C")
                        signedQty = "-${item.qty}"
                        qtyColor = Color.parseColor("#B91C1C")
                    }
                    MovementType.ADJUSTMENT -> {
                        typeLabel = "OPNAME"
                        typeColor = Color.parseColor("#B45309")
                        signedQty = if (item.qty >= 0) "+${item.qty}" else "${item.qty}"
                        qtyColor = if (item.qty >= 0) Color.parseColor("#15803D") else Color.parseColor("#B45309")
                    }
                    else -> {
                        typeLabel = item.type
                        typeColor = Color.parseColor("#52525B")
                        signedQty = "${item.qty}"
                        qtyColor = Color.parseColor("#18181B")
                    }
                }

                row.tvMovementType.text = typeLabel
                row.tvMovementType.setBackgroundColor(typeColor)
                row.tvMovementQty.text = signedQty
                row.tvMovementQty.setTextColor(qtyColor)
                val batchInfo = item.expiryDate?.let { "Batch #${item.batchId} • EXP ${FormatUtils.formatDateShort(it)}" }
                    ?: "Batch #${item.batchId}"
                row.tvMovementProduct.text = "${item.productName}\n$batchInfo"
                row.tvMovementNote.text = item.note?.takeIf { it.isNotBlank() } ?: "-"
                row.tvMovementTime.text = FormatUtils.formatDateTimeShort(item.timestamp)

                binding.containerMovements.addView(row.root)
            }
        }
    }
}
