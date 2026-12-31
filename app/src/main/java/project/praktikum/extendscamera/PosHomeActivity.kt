package project.praktikum.extendscamera

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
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
import project.praktikum.extendscamera.databinding.DialogReceiptBinding
import project.praktikum.extendscamera.databinding.ItemExpiryBatchBinding
import project.praktikum.extendscamera.databinding.ItemPosProductBinding
import project.praktikum.extendscamera.databinding.ItemStockProductBinding
import project.praktikum.extendscamera.databinding.ItemTransactionBinding
import project.praktikum.extendscamera.notification.ExpiryNotificationHelper
import project.praktikum.extendscamera.notification.ExpiryReminderScheduler
import project.praktikum.extendscamera.notification.ExpiryStockChecker
import project.praktikum.extendscamera.notification.NotificationSettingsManager
import project.praktikum.extendscamera.utils.DocumentExporter
import project.praktikum.extendscamera.utils.FormatUtils
import project.praktikum.extendscamera.utils.InventoryDialogHelper
import project.praktikum.extendscamera.utils.ReceiptReportFormatter
import project.praktikum.extendscamera.utils.StockMovementDialogHelper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class PosHomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPosHomeBinding
    private lateinit var db: AppDatabase
    private lateinit var notificationSettings: NotificationSettingsManager

    private enum class HomeTab { KASIR, STOK, EXP, LAPORAN }
    private var activeTab = HomeTab.KASIR

    private enum class ReportPeriod { TODAY, DAYS_7, DAYS_30, CUSTOM }
    private var reportPeriod = ReportPeriod.TODAY
    private var customStartMs: Long = StockStatusCalculator.startOfDayMs()
    private var customEndMs: Long = StockStatusCalculator.endOfDayMs()
    private val reportRangeFlow = MutableStateFlow<Pair<Long, Long>>(0L to 0L)
    private val todayStartFlow = MutableStateFlow(StockStatusCalculator.startOfDayMs())

    private var latestSummary: DailySalesSummary = DailySalesSummary(0L, 0, 0L)
    private var latestTopProducts: List<TopProductItem> = emptyList()
    private var latestTransactions: List<TransactionEntity> = emptyList()

    private var pendingPdfTitle: String = ""
    private var pendingPdfContent: String = ""
    private var pendingCsvContent: String = ""

    private var kasirCategoryFilter: String = FILTER_ALL
    private var stokFilter: String = FILTER_ALL
    private var kasirSearch: String = ""
    private var stokSearch: String = ""

    private var latestProducts: List<ProductWithStock> = emptyList()
    private var latestExpiryBatches: List<ExpiryBatchDetail> = emptyList()
    private val cart = mutableMapOf<Long, Int>()

    private var suppressNotifCheckboxCallback = false
    private var runTestNotificationAfterPermission = false

    private val notifDayOptions = listOf(3, 7, 14)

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

    private val savePdfLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            uri?.let {
                try {
                    DocumentExporter.saveAsPdf(this, it, pendingPdfTitle, pendingPdfContent)
                    Toast.makeText(this, "PDF berhasil disimpan.", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Gagal simpan PDF: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

    private val saveCsvLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            uri?.let {
                try {
                    DocumentExporter.saveAsCsv(this, it, pendingCsvContent)
                    Toast.makeText(this, "File CSV berhasil disimpan.", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Gagal simpan CSV: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refreshNotificationSettingsUi()
            if (granted) {
                if (notificationSettings.isEnabled()) {
                    ExpiryReminderScheduler.scheduleDaily(this, updateExisting = true)
                }
                if (runTestNotificationAfterPermission) {
                    runTestNotificationAfterPermission = false
                    testNotificationNow()
                }
            } else {
                runTestNotificationAfterPermission = false
                Toast.makeText(
                    this,
                    "Izin notifikasi tidak diberikan. Notifikasi tidak akan muncul.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPosHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = AppDatabase.getInstance(this)
        notificationSettings = NotificationSettingsManager(this)
        ExpiryNotificationHelper.createNotificationChannel(this)
        ExpiryReminderScheduler.syncSchedule(this)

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
            val savedPeriod = savedInstanceState.getString(KEY_REPORT_PERIOD)
            reportPeriod = ReportPeriod.entries.firstOrNull { it.name == savedPeriod } ?: ReportPeriod.TODAY
            customStartMs = savedInstanceState.getLong(KEY_CUSTOM_START, StockStatusCalculator.startOfDayMs())
            customEndMs = savedInstanceState.getLong(KEY_CUSTOM_END, StockStatusCalculator.endOfDayMs())
            pendingPdfTitle = savedInstanceState.getString(KEY_PENDING_PDF_TITLE, "").orEmpty()
            pendingPdfContent = savedInstanceState.getString(KEY_PENDING_PDF_CONTENT, "").orEmpty()
            pendingCsvContent = savedInstanceState.getString(KEY_PENDING_CSV_CONTENT, "").orEmpty()
        }

        reportRangeFlow.value = computeReportRange()

        setupListeners()
        setupNotificationSettingsUi()
        switchTab(activeTab)
        updateKasirFilterChips()
        updateStokFilterChips()
        updateReportPeriodChips()
        observeDatabase()

        if (savedInstanceState == null) {
            handleOpenTabIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenTabIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        todayStartFlow.value = StockStatusCalculator.startOfDayMs()
        if (::notificationSettings.isInitialized) {
            refreshNotificationSettingsUi()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_ACTIVE_TAB, activeTab.name)
        val entries = cart.entries.toList()
        outState.putLongArray(KEY_CART_KEYS, entries.map { it.key }.toLongArray())
        outState.putIntArray(KEY_CART_VALS, entries.map { it.value }.toIntArray())
        outState.putString(KEY_REPORT_PERIOD, reportPeriod.name)
        outState.putLong(KEY_CUSTOM_START, customStartMs)
        outState.putLong(KEY_CUSTOM_END, customEndMs)
        outState.putString(KEY_PENDING_PDF_TITLE, pendingPdfTitle)
        outState.putString(KEY_PENDING_PDF_CONTENT, pendingPdfContent)
        outState.putString(KEY_PENDING_CSV_CONTENT, pendingCsvContent)
    }

    private fun handleOpenTabIntent(intent: Intent?) {
        val target = intent?.getStringExtra(ExpiryNotificationHelper.EXTRA_OPEN_TAB) ?: return
        intent.removeExtra(ExpiryNotificationHelper.EXTRA_OPEN_TAB)
        when (target) {
            ExpiryNotificationHelper.TAB_TARGET_EXP -> switchTab(HomeTab.EXP)
            ExpiryNotificationHelper.TAB_TARGET_STOK -> switchTab(HomeTab.STOK)
        }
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
        binding.btnStockHistory.setOnClickListener {
            StockMovementDialogHelper.showMovementHistoryDialog(
                context = this,
                scope = lifecycleScope,
                db = db,
                productId = null,
                productTitle = "Semua Produk"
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

        // Filter periode laporan & ekspor
        binding.chipPeriodToday.setOnClickListener { setReportPeriod(ReportPeriod.TODAY) }
        binding.chipPeriod7Days.setOnClickListener { setReportPeriod(ReportPeriod.DAYS_7) }
        binding.chipPeriod30Days.setOnClickListener { setReportPeriod(ReportPeriod.DAYS_30) }
        binding.chipPeriodCustom.setOnClickListener { showCustomDateRangePicker() }

        binding.btnExportReportPdf.setOnClickListener { exportReportPdf() }
        binding.btnExportReportCsv.setOnClickListener { exportReportCsv() }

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

    private fun setReportPeriod(period: ReportPeriod) {
        reportPeriod = period
        updateReportPeriodChips()
        reportRangeFlow.value = computeReportRange()
    }

    private fun computeReportRange(): Pair<Long, Long> {
        val todayStart = StockStatusCalculator.startOfDayMs()
        val todayEnd = StockStatusCalculator.endOfDayMs()
        return when (reportPeriod) {
            ReportPeriod.TODAY -> Pair(todayStart, todayEnd)
            ReportPeriod.DAYS_7 -> Pair(StockStatusCalculator.addDaysFromTodayStart(-6), todayEnd)
            ReportPeriod.DAYS_30 -> Pair(StockStatusCalculator.addDaysFromTodayStart(-29), todayEnd)
            ReportPeriod.CUSTOM -> Pair(
                StockStatusCalculator.startOfDayMs(customStartMs),
                StockStatusCalculator.endOfDayMs(customEndMs)
            )
        }
    }

    private fun updateReportPeriodChips() {
        styleChip(binding.chipPeriodToday, reportPeriod == ReportPeriod.TODAY)
        styleChip(binding.chipPeriod7Days, reportPeriod == ReportPeriod.DAYS_7)
        styleChip(binding.chipPeriod30Days, reportPeriod == ReportPeriod.DAYS_30)
        styleChip(binding.chipPeriodCustom, reportPeriod == ReportPeriod.CUSTOM)
        updateReportLabels()
    }

    private fun reportPeriodShortLabel(): String = when (reportPeriod) {
        ReportPeriod.TODAY -> "Hari Ini"
        ReportPeriod.DAYS_7 -> "7 Hari"
        ReportPeriod.DAYS_30 -> "30 Hari"
        ReportPeriod.CUSTOM -> "Periode Pilihan"
    }

    private fun updateReportLabels() {
        val (start, end) = computeReportRange()
        binding.tvReportDate.text = when (reportPeriod) {
            ReportPeriod.TODAY -> "Ringkasan Hari Ini (${FormatUtils.formatDateShort(start)})"
            ReportPeriod.DAYS_7 -> "Ringkasan 7 Hari Terakhir (${FormatUtils.formatDateShort(start)} – ${FormatUtils.formatDateShort(end)})"
            ReportPeriod.DAYS_30 -> "Ringkasan 30 Hari Terakhir (${FormatUtils.formatDateShort(start)} – ${FormatUtils.formatDateShort(end)})"
            ReportPeriod.CUSTOM -> "Periode Kustom: ${FormatUtils.formatDateShort(start)} s/d ${FormatUtils.formatDateShort(end)}"
        }
        val shortLabel = reportPeriodShortLabel()
        binding.tvTopProductsTitle.text = "Produk Terlaris — $shortLabel"
        binding.tvRecentTxTitle.text = "Riwayat Transaksi — $shortLabel (${latestTransactions.size})"
    }

    private fun showCustomDateRangePicker() {
        val (currentStart, currentEnd) = computeReportRange()
        openDatePicker(currentStart) { pickedStartRaw ->
            val pickedStart = StockStatusCalculator.startOfDayMs(pickedStartRaw)
            openDatePicker(currentEnd.coerceAtLeast(pickedStart)) { pickedEndRaw ->
                val pickedEnd = StockStatusCalculator.endOfDayMs(pickedEndRaw)
                if (pickedEndRaw < pickedStart) {
                    Toast.makeText(
                        this,
                        "Tanggal akhir tidak boleh sebelum tanggal mulai.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@openDatePicker
                }
                customStartMs = pickedStart
                customEndMs = pickedEnd
                setReportPeriod(ReportPeriod.CUSTOM)
            }
        }
    }

    private fun openDatePicker(initialMs: Long, onPicked: (Long) -> Unit) {
        val cal = Calendar.getInstance().apply { timeInMillis = initialMs }
        DatePickerDialog(
            this,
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

    private fun exportReportPdf() {
        val (start, end) = computeReportRange()
        pendingPdfTitle = "Laporan Penjualan — Warung Kantin"
        pendingPdfContent = ReceiptReportFormatter.buildReportText(
            startMs = start,
            endMs = end,
            summary = latestSummary,
            topProducts = latestTopProducts,
            transactions = latestTransactions
        )
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        savePdfLauncher.launch("Laporan_Penjualan_$stamp.pdf")
    }

    private fun exportReportCsv() {
        val (start, end) = computeReportRange()
        pendingCsvContent = ReceiptReportFormatter.buildReportCsv(
            startMs = start,
            endMs = end,
            summary = latestSummary,
            topProducts = latestTopProducts,
            transactions = latestTransactions
        )
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        saveCsvLauncher.launch("Laporan_Penjualan_$stamp.csv")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeDatabase() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    todayStartFlow.flatMapLatest { startOfToday ->
                        db.inventoryDao().observeProductsWithStock(startOfToday)
                    }.collect { products ->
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
                    reportRangeFlow.flatMapLatest { (startMs, endMs) ->
                        db.posDao().observeDailySummary(startMs, endMs)
                    }.collect { summary ->
                        latestSummary = summary
                        renderDailySummary(summary)
                    }
                }
                launch {
                    reportRangeFlow.flatMapLatest { (startMs, endMs) ->
                        db.posDao().observeTopProducts(startMs, endMs, limit = 5)
                    }.collect { top ->
                        latestTopProducts = top
                        renderTopProducts(top)
                    }
                }
                launch {
                    reportRangeFlow.flatMapLatest { (startMs, endMs) ->
                        db.posDao().observeTransactions(startMs, endMs)
                    }.collect { txs ->
                        latestTransactions = txs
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
        val cash5k = quickCashAmount(totalAmount, 5_000L)
        val cash10k = quickCashAmount(totalAmount, 10_000L)
        val cash20k = quickCashAmount(totalAmount, 20_000L)
        val cash50k = quickCashAmount(totalAmount, 50_000L)
        checkoutBinding.btnCash5k.text = "${cash5k / 1000}rb"
        checkoutBinding.btnCash10k.text = "${cash10k / 1000}rb"
        checkoutBinding.btnCash20k.text = "${cash20k / 1000}rb"
        checkoutBinding.btnCash50k.text = "${cash50k / 1000}rb"
        checkoutBinding.btnCash5k.setOnClickListener { checkoutBinding.etCashReceived.setText(cash5k.toString()) }
        checkoutBinding.btnCash10k.setOnClickListener { checkoutBinding.etCashReceived.setText(cash10k.toString()) }
        checkoutBinding.btnCash20k.setOnClickListener { checkoutBinding.etCashReceived.setText(cash20k.toString()) }
        checkoutBinding.btnCash50k.setOnClickListener { checkoutBinding.etCashReceived.setText(cash50k.toString()) }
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
                            .setPositiveButton("Lihat / Bagikan Struk") { _, _ ->
                                openTransactionReceiptById(result.transactionId)
                            }
                            .setNegativeButton("Selesai", null)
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

    /**
     * Menghitung uang pecahan cepat: kelipatan pecahan terdekat yang tidak kurang dari total.
     * Contoh total Rp23.000: tombol 5rb -> 25.000, 20rb -> 40.000, 50rb -> 50.000.
     */
    private fun quickCashAmount(totalAmount: Long, denomination: Long): Long {
        if (totalAmount <= 0L) return denomination
        return ((totalAmount + denomination - 1) / denomination) * denomination
    }

    private fun openTransactionReceiptById(transactionId: Long) {
        lifecycleScope.launch {
            val tx = withContext(Dispatchers.IO) {
                db.posDao().getTransactionById(transactionId)
            }
            if (tx == null) {
                Toast.makeText(this@PosHomeActivity, "Data transaksi tidak ditemukan.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            showTransactionReceiptDialog(tx)
        }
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

            itemBinding.btnStockOpname.setOnClickListener {
                lifecycleScope.launch {
                    val entity = withContext(Dispatchers.IO) {
                        db.inventoryDao().findProductById(product.id)
                    }
                    if (entity != null) {
                        StockMovementDialogHelper.showOpnameDialog(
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
        updateReportLabels()
    }

    private fun renderTopProducts(items: List<TopProductItem>) {
        val container = binding.containerTopProducts
        container.removeAllViews()
        if (items.isEmpty()) {
            container.addView(createEmptyText("Belum ada penjualan pada periode ini."))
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
        binding.tvRecentTxTitle.text =
            "Riwayat Transaksi — ${reportPeriodShortLabel()} (${txs.size}) (ketuk untuk struk)"

        if (txs.isEmpty()) {
            container.addView(createEmptyText("Belum ada transaksi tercatat pada periode ini."))
            return
        }

        val inflater = LayoutInflater.from(this)
        val maxShown = 30
        txs.take(maxShown).forEach { tx ->
            val row = ItemTransactionBinding.inflate(inflater, container, false)
            row.tvTxInvoice.text = tx.invoiceCode
            row.tvTxTime.text = FormatUtils.formatDateTimeShort(tx.createdAt)
            row.tvTxAmounts.text =
                "Total ${FormatUtils.formatRupiah(tx.totalAmount)} | Bayar ${FormatUtils.formatRupiah(tx.cashReceived)} | Kembali ${FormatUtils.formatRupiah(tx.changeAmount)}"
            row.root.setOnClickListener { showTransactionReceiptDialog(tx) }
            container.addView(row.root)
        }

        if (txs.size > maxShown) {
            container.addView(
                createEmptyText("Menampilkan $maxShown dari ${txs.size} transaksi. Gunakan Ekspor PDF/CSV untuk daftar lengkap.")
            )
        }
    }

    private fun showTransactionReceiptDialog(tx: TransactionEntity) {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                db.posDao().getTransactionItems(tx.id)
            }
            val receiptText = ReceiptReportFormatter.buildReceiptText(tx, items)

            val receiptBinding = DialogReceiptBinding.inflate(LayoutInflater.from(this@PosHomeActivity))
            receiptBinding.tvReceiptContent.text = receiptText

            val dialog = AlertDialog.Builder(this@PosHomeActivity)
                .setTitle("Struk ${tx.invoiceCode}")
                .setView(receiptBinding.root)
                .setNegativeButton("Tutup", null)
                .create()

            receiptBinding.btnReceiptShare.setOnClickListener {
                showShareReceiptOptions(tx.invoiceCode, receiptText)
            }
            receiptBinding.btnReceiptSavePdf.setOnClickListener {
                pendingPdfTitle = ""
                pendingPdfContent = receiptText
                val safeCode = tx.invoiceCode.replace(Regex("[^A-Za-z0-9_-]"), "_")
                savePdfLauncher.launch("Struk_$safeCode.pdf")
            }

            dialog.show()
        }
    }

    private fun showShareReceiptOptions(invoiceCode: String, receiptText: String) {
        val options = arrayOf("Bagikan sebagai Teks (WhatsApp, dll)", "Bagikan sebagai File PDF")
        AlertDialog.Builder(this)
            .setTitle("Bagikan Struk")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> shareReceiptAsText(invoiceCode, receiptText)
                    1 -> shareReceiptAsPdf(invoiceCode, receiptText)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun shareReceiptAsText(invoiceCode: String, receiptText: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Struk $invoiceCode")
            putExtra(Intent.EXTRA_TEXT, receiptText)
        }
        try {
            startActivity(Intent.createChooser(sendIntent, "Bagikan Struk"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membagikan struk.", Toast.LENGTH_LONG).show()
        }
    }

    private fun shareReceiptAsPdf(invoiceCode: String, receiptText: String) {
        lifecycleScope.launch {
            try {
                val uri: Uri = withContext(Dispatchers.IO) {
                    DocumentExporter.createSharedPdfUri(
                        context = this@PosHomeActivity,
                        title = "",
                        content = receiptText,
                        fileNamePrefix = "Struk_$invoiceCode"
                    )
                }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("Struk PDF", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, "Bagikan Struk PDF"))
            } catch (e: Exception) {
                Toast.makeText(
                    this@PosHomeActivity,
                    "Gagal menyiapkan PDF: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun setupNotificationSettingsUi() {
        val dayLabels = notifDayOptions.map { "$it hari ke depan" }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, dayLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spinnerNotifDays.adapter = adapter
        val selectedIndex = notifDayOptions.indexOf(notificationSettings.getWarningDays()).coerceAtLeast(0)
        binding.spinnerNotifDays.setSelection(selectedIndex)
        binding.spinnerNotifDays.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                notificationSettings.setWarningDays(notifDayOptions[position])
                refreshNotificationSettingsUi()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.cbNotifEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (suppressNotifCheckboxCallback) return@setOnCheckedChangeListener
            notificationSettings.setEnabled(isChecked)
            if (isChecked) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                ExpiryReminderScheduler.scheduleDaily(this, updateExisting = true)
            } else {
                ExpiryReminderScheduler.cancel(this)
            }
            refreshNotificationSettingsUi()
        }

        binding.btnNotifTime.setOnClickListener {
            TimePickerDialog(
                this,
                { _, hour, minute ->
                    notificationSettings.setTime(hour, minute)
                    if (notificationSettings.isEnabled()) {
                        ExpiryReminderScheduler.scheduleDaily(this, updateExisting = true)
                    }
                    refreshNotificationSettingsUi()
                },
                notificationSettings.getHour(),
                notificationSettings.getMinute(),
                true
            ).show()
        }

        binding.btnTestNotif.setOnClickListener {
            if (!ExpiryNotificationHelper.canPostNotifications(this)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    runTestNotificationAfterPermission = true
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    return@setOnClickListener
                }
                AlertDialog.Builder(this)
                    .setTitle("Notifikasi Dinonaktifkan")
                    .setMessage("Izin notifikasi aplikasi sedang dimatikan di pengaturan sistem. Buka pengaturan notifikasi untuk mengaktifkannya?")
                    .setPositiveButton("Buka Pengaturan") { _, _ -> openSystemNotificationSettings() }
                    .setNegativeButton("Batal", null)
                    .show()
                return@setOnClickListener
            }
            testNotificationNow()
        }

        refreshNotificationSettingsUi()
    }

    private fun refreshNotificationSettingsUi() {
        if (!::binding.isInitialized || !::notificationSettings.isInitialized) return
        suppressNotifCheckboxCallback = true
        binding.cbNotifEnabled.isChecked = notificationSettings.isEnabled()
        suppressNotifCheckboxCallback = false

        binding.btnNotifTime.text = "Jam: ${notificationSettings.formatTimeLabel()}"
        val allowed = ExpiryNotificationHelper.canPostNotifications(this)
        binding.tvNotifStatus.text = when {
            !notificationSettings.isEnabled() -> "Pengingat otomatis nonaktif. Tombol Tes Notifikasi tetap dapat digunakan."
            !allowed -> "Izin notifikasi belum diizinkan — aktifkan agar notifikasi muncul."
            else -> "Aktif • Akan diingatkan tiap hari pukul ${notificationSettings.formatTimeLabel()} (ambang hampir EXP: ${notificationSettings.getWarningDays()} hari)."
        }
        binding.tvNotifStatus.setTextColor(
            Color.parseColor(if (allowed || !notificationSettings.isEnabled()) "#15803D" else "#B45309")
        )
    }

    private fun openSystemNotificationSettings() {
        try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:$packageName"))
            }
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Tidak dapat membuka pengaturan sistem.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun testNotificationNow() {
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                ExpiryStockChecker.check(db, notificationSettings.getWarningDays())
            }
            val shown = ExpiryNotificationHelper.showAlertNotification(
                context = this@PosHomeActivity,
                summary = summary,
                forceShowEvenIfSafe = true
            )
            if (shown) {
                Toast.makeText(
                    this@PosHomeActivity,
                    "Notifikasi tes ditampilkan (ketuk notifikasinya untuk membuka tab terkait).",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(
                    this@PosHomeActivity,
                    "Gagal menampilkan notifikasi — periksa izin notifikasi.",
                    Toast.LENGTH_LONG
                ).show()
            }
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
        private const val KEY_REPORT_PERIOD = "key_report_period"
        private const val KEY_CUSTOM_START = "key_custom_start"
        private const val KEY_CUSTOM_END = "key_custom_end"
        private const val KEY_PENDING_PDF_TITLE = "key_pending_pdf_title"
        private const val KEY_PENDING_PDF_CONTENT = "key_pending_pdf_content"
        private const val KEY_PENDING_CSV_CONTENT = "key_pending_csv_content"
    }
}
