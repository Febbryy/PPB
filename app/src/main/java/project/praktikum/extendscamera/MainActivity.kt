package project.praktikum.extendscamera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.barcode.common.Barcode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import project.praktikum.extendscamera.data.locale.AppDatabase
import project.praktikum.extendscamera.databinding.ActivityMainBinding
import project.praktikum.extendscamera.features.AiExplainer
import project.praktikum.extendscamera.features.OcrHelper
import project.praktikum.extendscamera.features.QrHelper
import project.praktikum.extendscamera.features.VisualSearchHelper
import project.praktikum.extendscamera.utils.AiSettingsManager
import project.praktikum.extendscamera.utils.DocumentExporter
import project.praktikum.extendscamera.utils.ExpiryDateParser
import project.praktikum.extendscamera.utils.FormatUtils
import project.praktikum.extendscamera.utils.InventoryDialogHelper
import project.praktikum.extendscamera.utils.ParsedExpiryDate
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var aiSettingsManager: AiSettingsManager
    private lateinit var db: AppDatabase

    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var isFlashOn = false

    private val ocrHelper = OcrHelper()
    private val qrHelper = QrHelper()
    private val aiExplainer = AiExplainer()

    private var pendingExportText = ""
    private var pendingDetectedExpiryMs: Long? = null
    private var scanPurpose: String? = null

    private enum class CameraMode { OCR, QR, VISUAL_SEARCH, AI_EXPLAIN }
    private var currentMode = CameraMode.OCR

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera()
            else Toast.makeText(this, "Izin kamera diperlukan.", Toast.LENGTH_LONG).show()
        }

    private val galleryLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let { handleGalleryImage(it) }
        }

    private val saveTxtLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            uri?.let {
                try {
                    DocumentExporter.saveAsTxt(this, it, pendingExportText)
                    Toast.makeText(this, "Catatan TXT tersimpan.", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Gagal simpan TXT: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

    private val savePdfLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            uri?.let {
                try {
                    DocumentExporter.saveAsPdf(this, it, "Catatan Extend Camera", pendingExportText)
                    Toast.makeText(this, "Dokumen PDF tersimpan.", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Gagal simpan PDF: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (savedInstanceState != null) {
            pendingExportText = savedInstanceState.getString(KEY_PENDING_EXPORT_TEXT, "")
            val savedExpiry = savedInstanceState.getLong(KEY_PENDING_EXPIRY_MS, -1L)
            pendingDetectedExpiryMs = if (savedExpiry > 0L) savedExpiry else null
        }

        aiSettingsManager = AiSettingsManager(this)
        db = AppDatabase.getInstance(this)
        scanPurpose = intent.getStringExtra(EXTRA_SCAN_PURPOSE)

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnAddManual.setOnClickListener {
            InventoryDialogHelper.showNewProductDialog(
                context = this,
                scope = lifecycleScope,
                db = db,
                prefillBarcode = null,
                prefillExpiryMs = pendingDetectedExpiryMs,
                onSaved = { _, usedExpiry ->
                    if (usedExpiry) {
                        pendingDetectedExpiryMs = null
                        updatePendingExpiryBanner()
                    }
                    binding.tvStatus.text = "Produk baru berhasil disimpan."
                }
            )
        }

        binding.btnGallery.setOnClickListener {
            galleryLauncher.launch("image/*")
        }

        binding.btnFlash.setOnClickListener {
            toggleFlash()
        }

        binding.btnSwitchCamera.setOnClickListener {
            switchCamera()
        }

        binding.tvPendingExpiry.setOnClickListener {
            pendingDetectedExpiryMs = null
            updatePendingExpiryBanner()
            Toast.makeText(this, "Tanggal EXP sementara dihapus.", Toast.LENGTH_SHORT).show()
        }

        binding.rgMode.setOnCheckedChangeListener { _, checkedId ->
            currentMode = when (checkedId) {
                R.id.rbQr -> CameraMode.QR
                R.id.rbLens -> CameraMode.VISUAL_SEARCH
                R.id.rbAi -> CameraMode.AI_EXPLAIN
                else -> CameraMode.OCR
            }
            updateStatusLabel()
        }

        when (scanPurpose) {
            PURPOSE_POS_BARCODE, PURPOSE_INVENTORY_BARCODE -> {
                binding.btnAddManual.visibility = View.GONE
                binding.rgMode.check(R.id.rbQr)
            }
            PURPOSE_OCR_EXPIRY -> {
                binding.btnAddManual.visibility = View.GONE
                binding.rgMode.check(R.id.rbOcr)
            }
        }

        binding.btnCapture.setOnClickListener { captureAndProcess() }
        updateStatusLabel()
        updatePendingExpiryBanner()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        if (currentMode == CameraMode.AI_EXPLAIN) {
            updateStatusLabel()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_EXPORT_TEXT, pendingExportText)
        outState.putLong(KEY_PENDING_EXPIRY_MS, pendingDetectedExpiryMs ?: -1L)
    }

    private fun toggleFlash() {
        val cam = camera ?: run {
            Toast.makeText(this, "Kamera belum siap.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!cam.cameraInfo.hasFlashUnit()) {
            Toast.makeText(this, "Flash tidak tersedia pada kamera ini.", Toast.LENGTH_SHORT).show()
            return
        }
        isFlashOn = !isFlashOn
        cam.cameraControl.enableTorch(isFlashOn)
        val iconRes = if (isFlashOn) R.drawable.ic_flash_on else R.drawable.ic_flash_off
        binding.btnFlash.setImageResource(iconRes)
    }

    private fun switchCamera() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        isFlashOn = false
        binding.btnFlash.setImageResource(R.drawable.ic_flash_off)
        startCamera()
    }

    private fun handleGalleryImage(uri: Uri) {
        binding.tvStatus.text = "Memuat gambar dari galeri..."
        lifecycleScope.launch {
            val tempFile = withContext(Dispatchers.IO) {
                try {
                    val file = File(cacheDir, "gallery_latest.jpg")
                    contentResolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { output -> input.copyTo(output) }
                    }
                    file
                } catch (e: Exception) {
                    null
                }
            }
            if (tempFile != null && tempFile.exists()) {
                handlePhotoByMode(tempFile, Uri.fromFile(tempFile))
            } else {
                binding.tvStatus.text = "Gagal membaca gambar dari galeri."
                Toast.makeText(this@MainActivity, "Gagal memuat gambar.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updatePendingExpiryBanner() {
        val ms = pendingDetectedExpiryMs
        if (ms == null) {
            binding.tvPendingExpiry.visibility = View.GONE
        } else {
            binding.tvPendingExpiry.visibility = View.VISIBLE
            binding.tvPendingExpiry.text =
                "EXP siap dipakai: ${FormatUtils.formatDateShort(ms)} — scan Barcode atau ketuk + Manual (ketuk teks ini untuk hapus)"
        }
    }

    private fun updateStatusLabel() {
        binding.tvStatus.text = when (currentMode) {
            CameraMode.OCR -> when (scanPurpose) {
                PURPOSE_OCR_EXPIRY -> "Arahkan ke tanggal EXP / BB kemasan."
                else -> "Mode aktif: OCR (otomatis deteksi tanggal EXP)"
            }
            CameraMode.QR -> when (scanPurpose) {
                PURPOSE_POS_BARCODE -> "Scan barcode barang untuk masuk keranjang kasir."
                PURPOSE_INVENTORY_BARCODE -> "Scan barcode barang untuk stok."
                else -> "Mode aktif: Scan Barcode / QR"
            }
            CameraMode.VISUAL_SEARCH -> "Mode aktif: Cari Google"
            CameraMode.AI_EXPLAIN ->
                "Mode aktif: AI (${aiSettingsManager.getSelectedProvider().displayName})"
        }

        val isQr = currentMode == CameraMode.QR
        binding.viewFinderFrame.visibility = if (isQr) View.VISIBLE else View.GONE
        binding.cameraGridOverlay.visibility = if (isQr) View.GONE else View.VISIBLE
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(binding.previewView.surfaceProvider)
            }
            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()

            val cameraSelector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()

            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageCapture
                )
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal membuka kamera: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun captureAndProcess() {
        val capture = imageCapture ?: run {
            Toast.makeText(this, "Kamera belum siap.", Toast.LENGTH_SHORT).show()
            return
        }
        val photoFile = File(cacheDir, "capture_latest.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()

        binding.btnCapture.isEnabled = false
        binding.tvStatus.text = "Mengambil foto..."

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val photoUri = Uri.fromFile(photoFile)
                    handlePhotoByMode(photoFile, photoUri)
                }

                override fun onError(exception: ImageCaptureException) {
                    binding.btnCapture.isEnabled = true
                    binding.tvStatus.text = "Gagal memfoto: ${exception.message}"
                }
            }
        )
    }

    private fun handlePhotoByMode(file: File, uri: Uri) {
        when (currentMode) {
            CameraMode.OCR -> {
                binding.tvStatus.text = "Membaca teks..."
                ocrHelper.extractText(
                    context = this,
                    imageUri = uri,
                    onSuccess = { text ->
                        binding.btnCapture.isEnabled = true
                        if (text.isBlank()) {
                            binding.tvStatus.text = "Tidak ada teks terdeteksi."
                        } else {
                            val parsedExpiry = ExpiryDateParser.extract(text)
                            if (scanPurpose == PURPOSE_OCR_EXPIRY) {
                                handleExpiryPickerResult(text, parsedExpiry)
                            } else {
                                binding.tvStatus.text = if (parsedExpiry != null) {
                                    "EXP terdeteksi: ${FormatUtils.formatDateShort(parsedExpiry.timestampMs)}"
                                } else {
                                    "Teks berhasil dibaca."
                                }
                                showOcrDialog(text, parsedExpiry)
                            }
                        }
                    },
                    onError = { err ->
                        binding.btnCapture.isEnabled = true
                        binding.tvStatus.text = "Error OCR: ${err.message}"
                    }
                )
            }

            CameraMode.QR -> {
                binding.tvStatus.text = "Memindai barcode / QR..."
                qrHelper.scanFromUri(
                    context = this,
                    imageUri = uri,
                    onResult = { barcodes ->
                        binding.btnCapture.isEnabled = true
                        val firstCode = barcodes.firstOrNull()
                        val raw = firstCode?.rawValue?.trim().orEmpty()
                        if (firstCode == null || raw.isBlank()) {
                            binding.tvStatus.text = "Barcode / QR tidak ditemukan."
                        } else if (scanPurpose == PURPOSE_POS_BARCODE || scanPurpose == PURPOSE_INVENTORY_BARCODE) {
                            setResult(RESULT_OK, Intent().putExtra(EXTRA_SCANNED_VALUE, raw))
                            finish()
                        } else {
                            binding.tvStatus.text = "Kode ditemukan: $raw"
                            handleScannedCodeForInventory(firstCode, raw)
                        }
                    },
                    onError = { err ->
                        binding.btnCapture.isEnabled = true
                        binding.tvStatus.text = "Error Scan: ${err.message}"
                    }
                )
            }

            CameraMode.VISUAL_SEARCH -> {
                binding.btnCapture.isEnabled = true
                binding.tvStatus.text = "Membuka Google Lens..."
                if (!VisualSearchHelper.searchWithGoogleLens(this, file)) {
                    Toast.makeText(
                        this,
                        "Google Lens / aplikasi berbagi tidak tersedia.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            CameraMode.AI_EXPLAIN -> {
                val config = aiSettingsManager.getActiveConfig()
                if (config.apiKey.isBlank() || config.modelName.isBlank()) {
                    binding.btnCapture.isEnabled = true
                    binding.tvStatus.text = "Pengaturan AI belum lengkap."
                    AlertDialog.Builder(this)
                        .setTitle("Atur AI Dulu")
                        .setMessage(
                            "API Key atau ID Model untuk ${config.provider.displayName} belum diisi."
                        )
                        .setPositiveButton("Buka Setting") { _, _ ->
                            startActivity(Intent(this, SettingsActivity::class.java))
                        }
                        .setNegativeButton("Batal", null)
                        .show()
                    return
                }

                binding.tvStatus.text = "${config.provider.displayName} sedang menganalisis foto..."
                lifecycleScope.launch {
                    try {
                        val explanation = aiExplainer.explainImage(file, config)
                        binding.tvStatus.text = "Analisis selesai (${config.provider.displayName})."
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Penjelasan — ${config.provider.displayName}")
                            .setMessage(explanation)
                            .setPositiveButton("Tutup", null)
                            .show()
                    } catch (e: Exception) {
                        binding.tvStatus.text = "Gagal memproses AI."
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Terjadi Kesalahan (${config.provider.displayName})")
                            .setMessage(e.message)
                            .setPositiveButton("OK", null)
                            .show()
                    } finally {
                        binding.btnCapture.isEnabled = true
                    }
                }
            }
        }
    }

    private fun handleExpiryPickerResult(rawText: String, parsed: ParsedExpiryDate?) {
        if (parsed != null) {
            val formatted = FormatUtils.formatDateShort(parsed.timestampMs)
            val note = if (parsed.isMonthYearOnly) {
                "\n(Hanya bulan/tahun terbaca, diset ke akhir bulan.)"
            } else ""
            AlertDialog.Builder(this)
                .setTitle("Tanggal EXP Terdeteksi")
                .setMessage("Tanggal: $formatted\nDari teks: \"${parsed.matchedText}\"$note")
                .setPositiveButton("Gunakan Tanggal") { _, _ ->
                    setResult(
                        RESULT_OK,
                        Intent().putExtra(EXTRA_EXPIRY_DATE_MS, parsed.timestampMs)
                    )
                    finish()
                }
                .setNegativeButton("Foto Ulang", null)
                .show()
        } else {
            binding.tvStatus.text = "Tanggal EXP belum terdeteksi."
            AlertDialog.Builder(this)
                .setTitle("Tanggal EXP Tidak Ditemukan")
                .setMessage("Pastikan tulisan EXP / BB terlihat jelas.\n\nTeks terbaca:\n$rawText")
                .setPositiveButton("Coba Lagi", null)
                .show()
        }
    }

    private fun handleScannedCodeForInventory(barcodeObj: Barcode, raw: String) {
        val looksLikeUrl = raw.startsWith("http://", ignoreCase = true) ||
                raw.startsWith("https://", ignoreCase = true)

        if (looksLikeUrl) {
            AlertDialog.Builder(this)
                .setTitle("Hasil Scan QR")
                .setMessage(raw)
                .setPositiveButton("Buka / Cari di Google") { _, _ ->
                    if (!qrHelper.openQrAction(this, barcodeObj)) {
                        Toast.makeText(
                            this,
                            "Tidak ada aplikasi untuk membuka hasil.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .setNeutralButton("Catat ke Stok") { _, _ ->
                    openInventoryDialogForBarcode(raw)
                }
                .setNegativeButton("Tutup", null)
                .show()
            return
        }

        lifecycleScope.launch {
            val existing = withContext(Dispatchers.IO) {
                db.inventoryDao().findByBarcode(raw)
            }
            if (existing != null) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Produk Terdaftar")
                    .setMessage(
                        "${existing.name}\n" +
                                "Kategori: ${existing.category}\n" +
                                "Harga Jual: ${FormatUtils.formatRupiah(existing.sellPrice)}\n" +
                                "Kode: $raw"
                    )
                    .setPositiveButton("Tambah Stok") { _, _ ->
                        InventoryDialogHelper.showAddStockDialog(
                            context = this@MainActivity,
                            scope = lifecycleScope,
                            db = db,
                            product = existing,
                            prefillExpiryMs = pendingDetectedExpiryMs,
                            onSaved = { _, usedExpiry ->
                                if (usedExpiry) {
                                    pendingDetectedExpiryMs = null
                                    updatePendingExpiryBanner()
                                }
                                binding.tvStatus.text = "Stok ${existing.name} diperbarui."
                            }
                        )
                    }
                    .setNeutralButton("Cari Google") { _, _ ->
                        qrHelper.openQrAction(this@MainActivity, barcodeObj)
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
            } else {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Kode Baru Ditemukan")
                    .setMessage("Kode: $raw\n\nProduk ini belum terdaftar di inventaris warung.")
                    .setPositiveButton("Simpan Produk") { _, _ ->
                        openInventoryDialogForBarcode(raw)
                    }
                    .setNeutralButton("Cari Google") { _, _ ->
                        qrHelper.openQrAction(this@MainActivity, barcodeObj)
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun openInventoryDialogForBarcode(rawBarcode: String) {
        lifecycleScope.launch {
            val existing = withContext(Dispatchers.IO) {
                db.inventoryDao().findByBarcode(rawBarcode)
            }
            if (existing != null) {
                InventoryDialogHelper.showAddStockDialog(
                    context = this@MainActivity,
                    scope = lifecycleScope,
                    db = db,
                    product = existing,
                    prefillExpiryMs = pendingDetectedExpiryMs,
                    onSaved = { _, usedExpiry ->
                        if (usedExpiry) {
                            pendingDetectedExpiryMs = null
                            updatePendingExpiryBanner()
                        }
                    }
                )
            } else {
                InventoryDialogHelper.showNewProductDialog(
                    context = this@MainActivity,
                    scope = lifecycleScope,
                    db = db,
                    prefillBarcode = rawBarcode,
                    prefillExpiryMs = pendingDetectedExpiryMs,
                    onSaved = { _, usedExpiry ->
                        if (usedExpiry) {
                            pendingDetectedExpiryMs = null
                            updatePendingExpiryBanner()
                        }
                    }
                )
            }
        }
    }

    private fun showOcrDialog(text: String, parsedExpiry: ParsedExpiryDate?) {
        pendingExportText = text
        if (parsedExpiry != null) {
            val formatted = FormatUtils.formatDateShort(parsedExpiry.timestampMs)
            val note = if (parsedExpiry.isMonthYearOnly) {
                " (akhir bulan)"
            } else ""
            AlertDialog.Builder(this)
                .setTitle("Hasil OCR & Deteksi EXP")
                .setMessage(
                    "Tanggal EXP terdeteksi: $formatted$note\n" +
                            "Dari teks: \"${parsedExpiry.matchedText}\"\n\n" +
                            text
                )
                .setPositiveButton("Pakai EXP") { _, _ ->
                    pendingDetectedExpiryMs = parsedExpiry.timestampMs
                    updatePendingExpiryBanner()
                    binding.rgMode.check(R.id.rbQr)
                    Toast.makeText(
                        this,
                        "EXP $formatted disimpan. Scan barcode barang atau ketuk + Manual.",
                        Toast.LENGTH_LONG
                    ).show()
                }
                .setNeutralButton("Simpan PDF/TXT") { _, _ ->
                    showExportPickerDialog()
                }
                .setNegativeButton("Tutup", null)
                .show()
        } else {
            AlertDialog.Builder(this)
                .setTitle("Hasil OCR")
                .setMessage(text)
                .setPositiveButton("Simpan PDF") { _, _ ->
                    savePdfLauncher.launch("OCR_${System.currentTimeMillis()}.pdf")
                }
                .setNeutralButton("Simpan TXT") { _, _ ->
                    saveTxtLauncher.launch("OCR_${System.currentTimeMillis()}.txt")
                }
                .setNegativeButton("Tutup", null)
                .show()
        }
    }

    private fun showExportPickerDialog() {
        val options = arrayOf("Simpan PDF", "Simpan TXT")
        AlertDialog.Builder(this)
            .setTitle("Ekspor Hasil OCR")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> savePdfLauncher.launch("OCR_${System.currentTimeMillis()}.pdf")
                    1 -> saveTxtLauncher.launch("OCR_${System.currentTimeMillis()}.txt")
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        ocrHelper.close()
        qrHelper.close()
    }

    companion object {
        private const val KEY_PENDING_EXPORT_TEXT = "pending_export_text"
        private const val KEY_PENDING_EXPIRY_MS = "pending_expiry_ms"

        const val EXTRA_SCAN_PURPOSE = "extra_scan_purpose"
        const val EXTRA_SCANNED_VALUE = "extra_scanned_value"
        const val EXTRA_EXPIRY_DATE_MS = "extra_expiry_date_ms"

        const val PURPOSE_POS_BARCODE = "pos_barcode"
        const val PURPOSE_INVENTORY_BARCODE = "inventory_barcode"
        const val PURPOSE_OCR_EXPIRY = "ocr_expiry"
    }
}