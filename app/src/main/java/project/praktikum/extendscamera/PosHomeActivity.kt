package project.praktikum.extendscamera

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import project.praktikum.extendscamera.data.locale.AppDatabase
import project.praktikum.extendscamera.data.locale.CartItem
import project.praktikum.extendscamera.data.locale.DailySalesSummary
import project.praktikum.extendscamera.data.locale.ExpiryBatchDetail
import project.praktikum.extendscamera.data.locale.ExpiryStatus
import project.praktikum.extendscamera.data.locale.ProductCategory
import project.praktikum.extendscamera.data.locale.ProductWithStock
import project.praktikum.extendscamera.data.locale.StockAvailabilityStatus
import project.praktikum.extendscamera.data.locale.StockStatusCalculator
import project.praktikum.extendscamera.data.locale.TopProductItem
import project.praktikum.extendscamera.data.locale.TransactionEntity
import project.praktikum.extendscamera.databinding.ActivityPosHomeBinding
import project.praktikum.extendscamera.databinding.DialogCheckoutBinding
import project.praktikum.extendscamera.databinding.ItemExpiryBatchBinding
import project.praktikum.extendscamera.databinding.ItemPosProductBinding
import project.praktikum.extendscamera.databinding.ItemStockProductBinding
import project.praktikum.extendscamera.utils.FormatUtils
import project.praktikum.extendscamera.utils.InventoryDialogHelper

class PosHomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPosHomeBinding
    private lateinit var db: AppDatabase

    private enum class HomeTab { KASIR, STOK, EXP, LAPORAN }
    private var activeTab = HomeTab.KASIR

    private var kasirCategoryFilter: String = FILTER_ALL
    private var stokFilter: String = FILTER_ALL
    private var kasirSearch: String = ""
    private var stokSearch: String = ""

    private var latestProducts: List<ProductWithStock> = emptyList()
    private var latestExpiryBatches: List<ExpiryBatchDetail> = emptyList()
    private val cart = mutableMapOf<Long, Int>()

    private val posBarcodeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val scanned = result.data?.getStringExtra(MainActivity.EXTRA_SCANNED_VALUE)?.trim()
                ?: return@registerForActivityResult
            handlePosScannedBarcode(scanned)
        }

    private val inventoryBarcodeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val scanned = result.data?.getStringExtra(MainActivity.EXTRA_SCANNED_VALUE)?.trim()
                ?: return@registerForActivityResult
            handleInventoryScannedBarcode(scanned)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPosHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = AppDatabase.getInstance(this)

        if (savedInstanceState != null) {
            val savedTabName = savedInstanceState.getString(KEY_ACTIVE_TAB)
            activeTab = HomeTab.entries.firstOrNull { it.name == savedTabName } ?: HomeTab.KASIR
            val keys = savedInstanceState.getLongArray(KEY_CART_KEYS)
            val vals = savedInstanceState.getIntArray(KEY_CART_VALS)
            if (keys != null && vals != null && keys.size == vals.size) {
                for (i in keys.indices) {
                    if (vals[i] > 0) cart[keys[i]] = vals[i]
                }
            }
        }

        setupListeners()
        switchTab(activeTab)
        updateKasirFilterChips()
        updateStokFilterChips()
        observeDatabase()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_ACTIVE_TAB, activeTab.name)
        val entries = cart.entries.toList()
        outState.putLongArray(KEY_CART_KEYS, entries.map { it.key }.toLongArray())
        outState.putIntArray(KEY_CART_VALS, entries.map { it.value }.toIntArray())
    }

    private fun setupListeners() {
        // Navigasi 4 tab
        binding.navKasir.setOnClickListener { switchTab(HomeTab.KASIR) }
        binding.navStok.setOnClickListener { switchTab(HomeTab.STOK) }
        binding.navExp.setOnClickListener { switchTab(HomeTab.EXP) }
        binding.navLaporan.setOnClickListener { switchTab(HomeTab.LAPORAN) }

        binding.tvExpiryAlertBanner.setOnClickListener { switchTab(HomeTab.EXP) }

        // Kamera utama (OCR EXP, Scan, Cari Google, Tanya AI)
        binding.btnOpenCamera.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }
        binding.btnReportOpenCamera.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }
        binding.btnReportSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // Scan dari tab Kasir & Stok
        binding.btnScanKasir.setOnClickListener {
            val intent = Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCAN_PURPOSE, MainActivity.PURPOSE_POS_BARCODE)
            posBarcodeLauncher.launch(intent)
        }
        binding.btnScanAddStok.setOnClickListener {
            val intent = Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCAN_PURPOSE, MainActivity.PURPOSE_INVENTORY_BARCODE)
            inventoryBarcodeLauncher.launch(intent)
        }
        binding.btnManualAddStok.setOnClickListener {
            InventoryDialogHelper.showNewProductDialog(
                context = this,
                scope = lifecycleScope,
                db = db
            )
        }

        // Pencarian
        binding.etSearchKasir.addTextChangedListener(simpleWatcher { text ->
            kasirSearch = text.trim()
            renderKasirList()
        })
        binding.etSearchStok.addTextChangedListener(simpleWatcher { text ->
            stokSearch = text.trim()
            renderStokList()
        })

        // Filter kategori tab Kasir
        binding.chipKasirAll.setOnClickListener {
            kasirCategoryFilter = FILTER_ALL
            updateKasirFilterChips()
            renderKasirList()
        }
        binding.chipKasirRoti.setOnClickListener {
            kasirCategoryFilter = ProductCategory.ROTI
            updateKasirFilterChips()
            renderKasirList()
        }
        binding.chipKasirSnack.setOnClickListener {
            kasirCategoryFilter = ProductCategory.SNACK
            updateKasirFilterChips()
            renderKasirList()
        }
        binding.chipKasirMinuman.setOnClickListener {
            kasirCategoryFilter = ProductCategory.MINUMAN
            updateKasirFilterChips()
            renderKasirList()
        }

        // Filter tab Stok
        binding.chipStokAll.setOnClickListener { setStokFilter(FILTER_ALL) }
        binding.chipStokMenipis.setOnClickListener { setStokFilter(FILTER_MENIPIS) }
        binding.chipStokHabis.setOnClickListener { setStokFilter(FILTER_HABIS) }
        binding.chipStokRoti.setOnClickListener { setStokFilter(ProductCategory.ROTI) }
        binding.chipStokSnack.setOnClickListener { setStokFilter(ProductCategory.SNACK) }
        binding.chipStokMinuman.setOnClickListener { setStokFilter(ProductCategory.MINUMAN) }

        // Keranjang & Checkout
        binding.btnResetCart.setOnClickListener {
            cart.clear()
            updateCartBar()
            renderKasirList()
        }
        binding.btnCheckout.setOnClickListener { showCheckoutDialog() }

        // Data contoh demo
        binding.btnLoadDemo.setOnClickListener {
            lifecycleScope.launch {
                val countBefore = withContext(Dispatchers.IO) { db.inventoryDao().countProducts() }
                if (countBefore > 0) {
                    Toast.makeText(
                        this@PosHomeActivity,
                        "Sudah ada $countBefore produk; data demo tidak ditimpa.",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    db.seedDemoDataIfEmpty()
                    Toast.makeText(
                        this@PosHomeActivity,
                        "Data contoh kantin berhasil dimuat.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun setStokFilter(filter: String) {
        stokFilter = filter
        updateStokFilterChips()
        renderStokList()
    }

    private fun observeDatabase() {
        val startOfToday = StockStatusCalculator.startOfDayMs()
        val endOfToday = StockStatusCalculator.endOfDayMs()
        binding.tvReportDate.text = "Ringkasan Hari Ini (${FormatUtils.formatDateShort(startOfToday)})"

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    db.inventoryDao().observeProductsWithStock(startOfToday).collect { products ->
                        latestProducts = products
                        sanitizeCart()
                        updateCartBar()
                        renderKasirList()
                        renderStokList()
                    }
                }
                launch {
                    db.inventoryDao().observeExpiryBatches().collect { batches ->
                        latestExpiryBatches = batches
                        updateExpiryAlertsAndNav(batches)
                        renderExpiryList()
                    }
                }
                launch {
                    db.posDao().observeDailySummary(startOfToday, endOfToday).collect { summary ->
                        renderDailySummary(summary)
                    }
                }
                launch {
                    db.posDao().observeTopProducts(startOfToday, endOfToday, limit = 5).collect { top ->
                        renderTopProducts(top)
                    }
                }
                launch {
                    db.posDao().observeTransactions(startOfToday, endOfToday).collect { txs ->
                        renderRecentTransactions(txs)
                    }
                }
            }
        }
    }

    private fun switchTab(tab: HomeTab) {
        activeTab = tab
        binding.tabKasir.visibility = if (tab == HomeTab.KASIR) View.VISIBLE else View.GONE
        binding.tabStok.visibility = if (tab == HomeTab.STOK) View.VISIBLE else View.GONE
        binding.tabExp.visibility = if (tab == HomeTab.EXP) View.VISIBLE else View.GONE
        binding.tabLaporan.visibility = if (tab == HomeTab.LAPORAN) View.VISIBLE else View.GONE

        styleNavItem(binding.navKasir, tab == HomeTab.KASIR)
        styleNavItem(binding.navStok, tab == HomeTab.STOK)
        styleNavItem(binding.navExp, tab == HomeTab.EXP)
        styleNavItem(binding.navLaporan, tab == HomeTab.LAPORAN)

        binding.tvHeaderTitle.text = when (tab) {
            HomeTab.KASIR -> "Kasir Warung Kantin"
            HomeTab.STOK -> "Stok & Inventaris"
            HomeTab.EXP -> "Pengawasan Tanggal EXP"
            HomeTab.LAPORAN -> "Laporan & Pengaturan"
        }
    }

    private fun styleNavItem(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setBackgroundColor(Color.parseColor("#2563EB"))
            tv.setTextColor(Color.WHITE)
            tv.setTypeface(null, Typeface.BOLD)
        } else {
            tv.setBackgroundColor(Color.TRANSPARENT)
            tv.setTextColor(Color.parseColor("#D4D4D8"))
            tv.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun styleChip(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setBackgroundColor(Color.parseColor("#18181B"))
            tv.setTextColor(Color.WHITE)
            tv.setTypeface(null, Typeface.BOLD)
        } else {
            tv.setBackgroundColor(Color.parseColor("#E4E4E7"))
            tv.setTextColor(Color.parseColor("#18181B"))
            tv.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun updateKasirFilterChips() {
        styleChip(binding.chipKasirAll, kasirCategoryFilter == FILTER_ALL)
        styleChip(binding.chipKasirRoti, kasirCategoryFilter == ProductCategory.ROTI)
        styleChip(binding.chipKasirSnack, kasirCategoryFilter == ProductCategory.SNACK)
        styleChip(binding.chipKasirMinuman, kasirCategoryFilter == ProductCategory.MINUMAN)
    }

    private fun updateStokFilterChips() {
        styleChip(binding.chipStokAll, stokFilter == FILTER_ALL)
        styleChip(binding.chipStokMenipis, stokFilter == FILTER_MENIPIS)
        styleChip(binding.chipStokHabis, stokFilter == FILTER_HABIS)
        styleChip(binding.chipStokRoti, stokFilter == ProductCategory.ROTI)
        styleChip(binding.chipStokSnack, stokFilter == ProductCategory.SNACK)
        styleChip(binding.chipStokMinuman, stokFilter == ProductCategory.MINUMAN)
    }

    private fun sanitizeCart() {
        val byId = latestProducts.associateBy { it.id }
        val iterator = cart.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val product = byId[entry.key]
            if (product == null || product.availableStock <= 0) {
                iterator.remove()
            } else if (entry.value > product.availableStock) {
                entry.setValue(product.availableStock)
            }
        }
    }

    private fun renderKasirList() {
        val container = binding.containerKasirProducts
        container.removeAllViews()

        val filtered = latestProducts.filter { p ->
            val matchCat = kasirCategoryFilter == FILTER_ALL || p.category == kasirCategoryFilter
            val matchQuery = kasirSearch.isBlank() ||
                    p.name.contains(kasirSearch, ignoreCase = true) ||
                    (p.barcode?.contains(kasirSearch, ignoreCase = true) == true)
            matchCat && matchQuery
        }

        if (filtered.isEmpty()) {
            val msg = if (latestProducts.isEmpty()) {
                "Belum ada produk. Tambahkan dari tab Stok atau muat data contoh di tab Laporan."
            } else {
                "Produk tidak ditemukan untuk filter/pencarian ini."
            }
            container.addView(createEmptyText(msg))
            return
        }

        val inflater = LayoutInflater.from(this)
        for (product in filtered) {
            val itemBinding = ItemPosProductBinding.inflate(inflater, container, false)
            val qtyInCart = cart[product.id] ?: 0
            val status = StockStatusCalculator.getAvailabilityStatus(product.availableStock, product.minStock)

            itemBinding.tvPosName.text = product.name
            itemBinding.tvPosMeta.text = "${product.category} • ${FormatUtils.formatRupiah(product.sellPrice)}"
            itemBinding.tvPosStatus.text = status.label
            itemBinding.tvPosStatus.setBackgroundColor(statusColor(status))
            itemBinding.tvPosStockCount.text = "Stok layak: ${product.availableStock}"

            val warnings = mutableListOf<String>()
            if (product.expiredStock > 0) {
                warnings.add("${product.expiredStock} stok EXP dikunci (cek tab EXP)")
            }
            val expStatus = StockStatusCalculator.getExpiryStatus(product.hasExpiry, product.nearestExpiry)
            if (product.nearestExpiry != null &&
                (expStatus == ExpiryStatus.KRITIS || expStatus == ExpiryStatus.HAMPIR_EXP)
            ) {
                warnings.add("EXP terdekat: ${FormatUtils.formatDateShort(product.nearestExpiry)}")
            }

            if (warnings.isNotEmpty()) {
                itemBinding.tvPosExpiryWarn.visibility = View.VISIBLE
                itemBinding.tvPosExpiryWarn.text = warnings.joinToString(" • ")
            } else {
                itemBinding.tvPosExpiryWarn.visibility = View.GONE
            }

            itemBinding.tvPosQty.text = qtyInCart.toString()
            itemBinding.btnPosMinus.isEnabled = qtyInCart > 0
            itemBinding.btnPosPlus.isEnabled = qtyInCart < product.availableStock

            itemBinding.btnPosMinus.setOnClickListener {
                val cur = cart[product.id] ?: 0
                if (cur <= 1) cart.remove(product.id) else cart[product.id] = cur - 1
                updateCartBar()
                renderKasirList()
            }
            itemBinding.btnPosPlus.setOnClickListener {
                val cur = cart[product.id] ?: 0
                if (cur < product.availableStock) {
                    cart[product.id] = cur + 1
                    updateCartBar()
                    renderKasirList()
                }
            }

            container.addView(itemBinding.root)
        }
    }

    private fun updateCartBar() {
        val byId = latestProducts.associateBy { it.id }
        var totalItems = 0
        var totalAmount = 0L
        for ((productId, qty) in cart) {
            val product = byId[productId] ?: continue
            totalItems += qty
            totalAmount += product.sellPrice * qty
        }

        if (totalItems == 0) {
            binding.tvCartSummary.text = "Keranjang kosong"
            binding.btnResetCart.visibility = View.GONE
            binding.btnCheckout.isEnabled = false
        } else {
            binding.tvCartSummary.text = "$totalItems item • ${FormatUtils.formatRupiah(totalAmount)}"
            binding.btnResetCart.visibility = View.VISIBLE
            binding.btnCheckout.isEnabled = true
        }
    }

    private fun showCheckoutDialog() {
        if (cart.isEmpty()) {
            Toast.makeText(this, "Keranjang masih kosong.", Toast.LENGTH_SHORT).show()
            return
        }

        val byId = latestProducts.associateBy { it.id }
        val lines = mutableListOf<String>()
        var totalAmount = 0L
        val cartItems = mutableListOf<CartItem>()

        for ((productId, qty) in cart) {
            val product = byId[productId] ?: continue
            val subtotal = product.sellPrice * qty
            lines.add("${qty}x ${product.name} — ${FormatUtils.formatRupiah(subtotal)}")
            totalAmount += subtotal
            cartItems.add(CartItem(productId = productId, qty = qty))
        }

        val checkoutBinding = DialogCheckoutBinding.inflate(LayoutInflater.from(this))
        checkoutBinding.tvCheckoutItems.text = lines.joinToString("\n")
        checkoutBinding.tvCheckoutTotal.text = "Total Belanja: ${FormatUtils.formatRupiah(totalAmount)}"

        fun refreshChangeText() {
            val cash = checkoutBinding.etCashReceived.text.toString().trim().toLongOrNull() ?: 0L
            val diff = cash - totalAmount
            if (cash == 0L) {
                checkoutBinding.tvCheckoutChange.text = "Masukkan uang yang diterima."
                checkoutBinding.tvCheckoutChange.setTextColor(Color.parseColor("#52525B"))
            } else if (diff >= 0L) {
                checkoutBinding.tvCheckoutChange.text = "Kembalian: ${FormatUtils.formatRupiah(diff)}"
                checkoutBinding.tvCheckoutChange.setTextColor(Color.parseColor("#15803D"))
            } else {
                checkoutBinding.tvCheckoutChange.text = "Uang kurang: ${FormatUtils.formatRupiah(-diff)}"
                checkoutBinding.tvCheckoutChange.setTextColor(Color.parseColor("#B91C1C"))
            }
        }

        checkoutBinding.etCashReceived.addTextChangedListener(simpleWatcher { refreshChangeText() })
        checkoutBinding.btnCashExact.setOnClickListener { checkoutBinding.etCashReceived.setText(totalAmount.toString()) }
        checkoutBinding.btnCash5k.setOnClickListener { checkoutBinding.etCashReceived.setText("5000") }
        checkoutBinding.btnCash10k.setOnClickListener { checkoutBinding.etCashReceived.setText("10000") }
        checkoutBinding.btnCash20k.setOnClickListener { checkoutBinding.etCashReceived.setText("20000") }
        checkoutBinding.btnCash50k.setOnClickListener { checkoutBinding.etCashReceived.setText("50000") }
        refreshChangeText()

        val dialog = AlertDialog.Builder(this)
            .setTitle("Pembayaran Kasir (POS)")
            .setView(checkoutBinding.root)
            .setPositiveButton("Konfirmasi Bayar", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            val payButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            payButton.setOnClickListener {
                val cashReceived = checkoutBinding.etCashReceived.text.toString().trim().toLongOrNull()
                if (cashReceived == null || cashReceived < totalAmount) {
                    checkoutBinding.etCashReceived.error = "Uang bayar kurang dari total"
                    return@setOnClickListener
                }
                payButton.isEnabled = false
                lifecycleScope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            db.posDao().checkoutFefo(cartItems, cashReceived)
                        }
                        cart.clear()
                        updateCartBar()
                        dialog.dismiss()
                        AlertDialog.Builder(this@PosHomeActivity)
                            .setTitle("Transaksi Berhasil")
                            .setMessage(
                                "No. Struk: ${result.invoiceCode}\n" +
                                        "Total: ${FormatUtils.formatRupiah(result.totalAmount)}\n" +
                                        "Bayar: ${FormatUtils.formatRupiah(result.cashReceived)}\n" +
                                        "Kembalian: ${FormatUtils.formatRupiah(result.changeAmount)}\n\n" +
                                        "Stok dipotong otomatis dengan urutan FEFO."
                            )
                            .setPositiveButton("OK", null)
                            .show()
                    } catch (e: Exception) {
                        payButton.isEnabled = true
                        Toast.makeText(
                            this@PosHomeActivity,
                            "Gagal checkout: ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun renderStokList() {
        val container = binding.containerStokProducts
        container.removeAllViews()

        val filtered = latestProducts.filter { p ->
            val status = StockStatusCalculator.getAvailabilityStatus(p.availableStock, p.minStock)
            val matchFilter = when (stokFilter) {
                FILTER_ALL -> true
                FILTER_MENIPIS -> status == StockAvailabilityStatus.MENIPIS
                FILTER_HABIS -> status == StockAvailabilityStatus.HABIS
                else -> p.category == stokFilter
            }
            val matchQuery = stokSearch.isBlank() ||
                    p.name.contains(stokSearch, ignoreCase = true) ||
                    (p.barcode?.contains(stokSearch, ignoreCase = true) == true)
            matchFilter && matchQuery
        }

        if (filtered.isEmpty()) {
            container.addView(createEmptyText("Tidak ada produk pada filter stok ini."))
            return
        }

        val inflater = LayoutInflater.from(this)
        for (product in filtered) {
            val itemBinding = ItemStockProductBinding.inflate(inflater, container, false)
            val status = StockStatusCalculator.getAvailabilityStatus(product.availableStock, product.minStock)
            val barcodeText = product.barcode ?: "Tanpa barcode"
            val buyPriceText = product.buyPrice?.let { " • Modal ${FormatUtils.formatRupiah(it)}" } ?: ""

            itemBinding.tvStockName.text = product.name
            itemBinding.tvStockStatus.text = status.label
            itemBinding.tvStockStatus.setBackgroundColor(statusColor(status))
            itemBinding.tvStockMeta.text =
                "${product.category} • Jual ${FormatUtils.formatRupiah(product.sellPrice)}$buyPriceText\nKode: $barcodeText"

            val expiredNote = if (product.expiredStock > 0) " (${product.expiredStock} EXP)" else ""
            itemBinding.tvStockCount.text =
                "Stok layak jual: ${product.availableStock}$expiredNote • Batas menipis: ${product.minStock}"

            itemBinding.tvStockExpiry.text = when {
                !product.hasExpiry -> "Tanpa tanggal EXP"
                product.nearestExpiry == null -> "Belum ada batch aktif bertanggal EXP"
                else -> "EXP terdekat: ${FormatUtils.formatDateShort(product.nearestExpiry)}"
            }

            itemBinding.btnStockAdd.setOnClickListener {
                lifecycleScope.launch {
                    val entity = withContext(Dispatchers.IO) {
                        db.inventoryDao().findProductById(product.id)
                    }
                    if (entity != null) {
                        InventoryDialogHelper.showAddStockDialog(
                            context = this@PosHomeActivity,
                            scope = lifecycleScope,
                            db = db,
                            product = entity
                        )
                    }
                }
            }

            itemBinding.btnStockDelete.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Hapus Produk?")
                    .setMessage(
                        "Hapus \"${product.name}\" beserta seluruh stok batch-nya? " +
                                "Riwayat transaksi lama tetap aman."
                    )
                    .setPositiveButton("Hapus") { _, _ ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                val entity = db.inventoryDao().findProductById(product.id)
                                if (entity != null) db.inventoryDao().deleteProduct(entity)
                            }
                            Toast.makeText(
                                this@PosHomeActivity,
                                "${product.name} dihapus.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }

            container.addView(itemBinding.root)
        }
    }

    private fun updateExpiryAlertsAndNav(batches: List<ExpiryBatchDetail>) {
        var expiredCount = 0
        var criticalCount = 0
        for (batch in batches) {
            when (StockStatusCalculator.getExpiryStatus(true, batch.expiryDate)) {
                ExpiryStatus.KEDALUWARSA -> expiredCount++
                ExpiryStatus.KRITIS -> criticalCount++
                else -> {}
            }
        }
        val urgentCount = expiredCount + criticalCount
        binding.navExp.text = if (urgentCount > 0) "EXP ($urgentCount)" else "EXP"

        if (urgentCount > 0) {
            binding.tvExpiryAlertBanner.visibility = View.VISIBLE
            binding.tvExpiryAlertBanner.text =
                "Peringatan EXP: $expiredCount kedaluwarsa, $criticalCount kritis (<=3 hari) — ketuk untuk cek."
        } else {
            binding.tvExpiryAlertBanner.visibility = View.GONE
        }
    }

    private fun renderExpiryList() {
        val container = binding.containerExpiryBatches
        container.removeAllViews()

        binding.tvExpSummary.text =
            "Batch aktif bertanggal EXP: ${latestExpiryBatches.size} (urut paling dekat dulu / FEFO)"

        if (latestExpiryBatches.isEmpty()) {
            container.addView(createEmptyText("Tidak ada stok bertanggal EXP yang aktif."))
            return
        }

        val inflater = LayoutInflater.from(this)
        for (batch in latestExpiryBatches) {
            val itemBinding = ItemExpiryBatchBinding.inflate(inflater, container, false)
            val daysLeft = StockStatusCalculator.daysUntilExpiry(batch.expiryDate)
            val status = StockStatusCalculator.getExpiryStatus(true, batch.expiryDate)

            val daysText = when {
                daysLeft < 0L -> "Terlewat ${-daysLeft} hari"
                daysLeft == 0L -> "Kedaluwarsa hari ini"
                else -> "Sisa $daysLeft hari"
            }

            itemBinding.tvExpName.text = batch.productName
            itemBinding.tvExpMeta.text = "${batch.category} • Sisa batch: ${batch.qtyRemaining}"
            itemBinding.tvExpDate.text = "EXP: ${FormatUtils.formatDateShort(batch.expiryDate)} ($daysText)"
            itemBinding.tvExpStatus.text = status.label
            itemBinding.tvExpStatus.setBackgroundColor(expiryColor(status))

            itemBinding.btnExpDispose.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Tarik / Buang Batch?")
                    .setMessage(
                        "Tandai ${batch.qtyRemaining} unit \"${batch.productName}\" " +
                                "(EXP ${FormatUtils.formatDateShort(batch.expiryDate)}) sebagai ditarik/dibuang?"
                    )
                    .setPositiveButton("Ya, Tarik") { _, _ ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                db.inventoryDao().disposeExpiredBatch(batch.batchId)
                            }
                            Toast.makeText(
                                this@PosHomeActivity,
                                "Batch ${batch.productName} telah ditarik dari stok.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }

            container.addView(itemBinding.root)
        }
    }

    private fun renderDailySummary(summary: DailySalesSummary) {
        binding.tvReportRevenue.text = "Omzet: ${FormatUtils.formatRupiah(summary.totalRevenue)}"
        binding.tvReportTxCount.text = "Jumlah transaksi: ${summary.totalTransactions}"
        binding.tvReportProfit.text =
            "Estimasi laba: ${FormatUtils.formatRupiah(summary.estimatedProfit)} (dari produk bermodal tercatat)"
    }

    private fun renderTopProducts(items: List<TopProductItem>) {
        val container = binding.containerTopProducts
        container.removeAllViews()
        if (items.isEmpty()) {
            container.addView(createEmptyText("Belum ada penjualan hari ini."))
            return
        }
        items.forEachIndexed { index, item ->
            val tv = TextView(this).apply {
                text = "${index + 1}. ${item.productName} — ${item.totalQty} terjual (${FormatUtils.formatRupiah(item.totalSales)})"
                textSize = 13f
                setTextColor(Color.parseColor("#27272A"))
                setPadding(0, 6, 0, 6)
            }
            container.addView(tv)
        }
    }

    private fun renderRecentTransactions(txs: List<TransactionEntity>) {
        val container = binding.containerRecentTx
        container.removeAllViews()
        if (txs.isEmpty()) {
            container.addView(createEmptyText("Belum ada transaksi tercatat hari ini."))
            return
        }
        txs.take(20).forEach { tx ->
            val tv = TextView(this).apply {
                text = "${tx.invoiceCode} • ${FormatUtils.formatDateTimeShort(tx.createdAt)}\n" +
                        "Total ${FormatUtils.formatRupiah(tx.totalAmount)} | Bayar ${FormatUtils.formatRupiah(tx.cashReceived)} | Kembali ${FormatUtils.formatRupiah(tx.changeAmount)}"
                textSize = 12f
                setTextColor(Color.parseColor("#27272A"))
                setPadding(0, 8, 0, 8)
            }
            container.addView(tv)
        }
    }

    private fun handlePosScannedBarcode(raw: String) {
        lifecycleScope.launch {
            val product = withContext(Dispatchers.IO) { db.inventoryDao().findByBarcode(raw) }
            if (product == null) {
                AlertDialog.Builder(this@PosHomeActivity)
                    .setTitle("Barcode Belum Terdaftar")
                    .setMessage("Kode $raw belum ada di inventaris. Daftarkan produk baru sekarang?")
                    .setPositiveButton("Daftar Produk") { _, _ ->
                        InventoryDialogHelper.showNewProductDialog(
                            context = this@PosHomeActivity,
                            scope = lifecycleScope,
                            db = db,
                            prefillBarcode = raw
                        )
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
                return@launch
            }

            val stockInfo = latestProducts.firstOrNull { it.id == product.id }
            val available = stockInfo?.availableStock ?: 0
            val inCart = cart[product.id] ?: 0
            if (available <= 0) {
                Toast.makeText(
                    this@PosHomeActivity,
                    "Stok layak jual ${product.name} habis.",
                    Toast.LENGTH_LONG
                ).show()
            } else if (inCart >= available) {
                Toast.makeText(
                    this@PosHomeActivity,
                    "Jumlah di keranjang sudah mencapai sisa stok ($available).",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                cart[product.id] = inCart + 1
                updateCartBar()
                renderKasirList()
                Toast.makeText(
                    this@PosHomeActivity,
                    "+1 ${product.name} masuk keranjang.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun handleInventoryScannedBarcode(raw: String) {
        lifecycleScope.launch {
            val product = withContext(Dispatchers.IO) { db.inventoryDao().findByBarcode(raw) }
            if (product != null) {
                InventoryDialogHelper.showAddStockDialog(
                    context = this@PosHomeActivity,
                    scope = lifecycleScope,
                    db = db,
                    product = product
                )
            } else {
                InventoryDialogHelper.showNewProductDialog(
                    context = this@PosHomeActivity,
                    scope = lifecycleScope,
                    db = db,
                    prefillBarcode = raw
                )
            }
        }
    }

    private fun statusColor(status: StockAvailabilityStatus): Int = when (status) {
        StockAvailabilityStatus.TERSEDIA -> Color.parseColor("#15803D")
        StockAvailabilityStatus.MENIPIS -> Color.parseColor("#B45309")
        StockAvailabilityStatus.HABIS -> Color.parseColor("#B91C1C")
    }

    private fun expiryColor(status: ExpiryStatus): Int = when (status) {
        ExpiryStatus.AMAN -> Color.parseColor("#15803D")
        ExpiryStatus.HAMPIR_EXP -> Color.parseColor("#B45309")
        ExpiryStatus.KRITIS -> Color.parseColor("#DC2626")
        ExpiryStatus.KEDALUWARSA -> Color.parseColor("#7F1D1D")
        ExpiryStatus.TIDAK_ADA -> Color.parseColor("#52525B")
    }

    private fun createEmptyText(message: String): TextView = TextView(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        text = message
        textSize = 13f
        setTextColor(Color.parseColor("#52525B"))
        setPadding(16, 28, 16, 28)
    }

    private fun simpleWatcher(onChanged: (String) -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            onChanged(s?.toString().orEmpty())
        }
        override fun afterTextChanged(s: Editable?) {}
    }

    companion object {
        private const val FILTER_ALL = "ALL"
        private const val FILTER_MENIPIS = "MENIPIS"
        private const val FILTER_HABIS = "HABIS"
        private const val KEY_ACTIVE_TAB = "key_active_tab"
        private const val KEY_CART_KEYS = "key_cart_keys"
        private const val KEY_CART_VALS = "key_cart_vals"
    }
}