package project.praktikum.extendscamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import project.praktikum.extendscamera.data.locale.DailySalesSummary
import project.praktikum.extendscamera.data.locale.ExpiryStatus
import project.praktikum.extendscamera.data.locale.StockAvailabilityStatus
import project.praktikum.extendscamera.data.locale.StockStatusCalculator
import project.praktikum.extendscamera.data.locale.TopProductItem
import project.praktikum.extendscamera.data.locale.TransactionEntity
import project.praktikum.extendscamera.data.locale.TransactionItemEntity
import project.praktikum.extendscamera.utils.ExpiryDateParser
import project.praktikum.extendscamera.utils.ReceiptReportFormatter
import java.util.Calendar

class PosLogicUnitTest {

    private val baseTime = 1_800_000_000_000L

    private fun sampleTx() = TransactionEntity(
        id = 1L,
        invoiceCode = "TRX-20270101-100000-000",
        totalAmount = 23000L,
        cashReceived = 25000L,
        changeAmount = 2000L,
        createdAt = baseTime
    )

    private fun sampleItems() = listOf(
        TransactionItemEntity(
            transactionId = 1L,
            productId = 1L,
            batchId = 1L,
            productNameSnapshot = "Roti Cokelat",
            unitPrice = 5000L,
            buyPriceSnapshot = 3500L,
            qty = 2,
            subtotal = 10000L
        ),
        TransactionItemEntity(
            transactionId = 1L,
            productId = 2L,
            batchId = 2L,
            productNameSnapshot = "Teh Botol \"Sosro\"; 330ml",
            unitPrice = 6500L,
            buyPriceSnapshot = 5000L,
            qty = 2,
            subtotal = 13000L
        )
    )

    @Test
    fun receiptText_containsInvoiceItemsAndTotals() {
        val text = ReceiptReportFormatter.buildReceiptText(sampleTx(), sampleItems())
        assertTrue(text.contains("TRX-20270101-100000-000"))
        assertTrue(text.contains("Roti Cokelat"))
        assertTrue(text.contains("2 x"))
        assertTrue(text.contains("23.000"))
        assertTrue(text.contains("25.000"))
        assertTrue(text.contains("2.000"))
        assertTrue(text.contains("Terima kasih"))
    }

    @Test
    fun reportCsv_usesSemicolonAndEscapesSpecialCharacters() {
        val summary = DailySalesSummary(totalRevenue = 23000L, totalTransactions = 1, estimatedProfit = 6000L)
        val top = listOf(TopProductItem("Teh; \"Manis\"", 2, 13000L))
        val csv = ReceiptReportFormatter.buildReportCsv(baseTime, baseTime, summary, top, listOf(sampleTx()))

        assertTrue(csv.contains("Omzet (Rp);23000"))
        assertTrue(csv.contains("Jumlah Transaksi;1"))
        assertTrue(csv.contains("Estimasi Laba (Rp);6000"))
        assertTrue(csv.contains("\"Teh; \"\"Manis\"\"\";2;13000"))
        assertTrue(csv.contains("TRX-20270101-100000-000;"))
        assertTrue(csv.contains(";23000;25000;2000"))
    }

    @Test
    fun reportText_containsSummaryTopProductsAndTransactions() {
        val summary = DailySalesSummary(23000L, 1, 6000L)
        val top = listOf(TopProductItem("Roti Cokelat", 2, 10000L))
        val text = ReceiptReportFormatter.buildReportText(baseTime, baseTime, summary, top, listOf(sampleTx()))

        assertTrue(text.contains("RINGKASAN PENJUALAN"))
        assertTrue(text.contains("PRODUK TERLARIS"))
        assertTrue(text.contains("Roti Cokelat"))
        assertTrue(text.contains("DAFTAR TRANSAKSI (1)"))
        assertTrue(text.contains("TRX-20270101-100000-000"))
    }

    @Test
    fun stockStatusCalculator_expiryBoundariesAreCorrect() {
        val todayStart = StockStatusCalculator.startOfDayMs(baseTime)
        val oneDay = 86_400_000L

        assertEquals(
            ExpiryStatus.KEDALUWARSA,
            StockStatusCalculator.getExpiryStatus(true, todayStart - oneDay, nowMs = todayStart)
        )
        assertEquals(
            ExpiryStatus.KRITIS,
            StockStatusCalculator.getExpiryStatus(true, todayStart + 3 * oneDay, nowMs = todayStart)
        )
        assertEquals(
            ExpiryStatus.HAMPIR_EXP,
            StockStatusCalculator.getExpiryStatus(true, todayStart + 7 * oneDay, warningDays = 7, nowMs = todayStart)
        )
        assertEquals(
            ExpiryStatus.AMAN,
            StockStatusCalculator.getExpiryStatus(true, todayStart + 8 * oneDay, warningDays = 7, nowMs = todayStart)
        )
        assertEquals(
            ExpiryStatus.TIDAK_ADA,
            StockStatusCalculator.getExpiryStatus(false, todayStart, nowMs = todayStart)
        )
    }

    @Test
    fun stockStatusCalculator_availabilityBoundariesAreCorrect() {
        assertEquals(StockAvailabilityStatus.HABIS, StockStatusCalculator.getAvailabilityStatus(0, 5))
        assertEquals(StockAvailabilityStatus.MENIPIS, StockStatusCalculator.getAvailabilityStatus(5, 5))
        assertEquals(StockAvailabilityStatus.TERSEDIA, StockStatusCalculator.getAvailabilityStatus(6, 5))
    }

    @Test
    fun expiryDateParser_extractsCommonIndonesianFormatsAndPrefersExpiryOverProduction() {
        val full = ExpiryDateParser.extract("BB: 15/08/2027")
        assertNotNull(full)
        assertEquals("15/08/2027", full!!.matchedText)

        val namedMonth = ExpiryDateParser.extract("EXP 05 JAN 2028")
        assertNotNull(namedMonth)

        val monthYear = ExpiryDateParser.extract("EXP 09/2027")
        assertNotNull(monthYear)
        assertTrue(monthYear!!.isMonthYearOnly)
        val cal = Calendar.getInstance().apply { timeInMillis = monthYear.timestampMs }
        assertEquals(30, cal.get(Calendar.DAY_OF_MONTH)) // September punya 30 hari

        val mixed = ExpiryDateParser.extract("PROD 01/01/2026\nEXP 01/01/2027")
        assertNotNull(mixed)
        val calMixed = Calendar.getInstance().apply { timeInMillis = mixed!!.timestampMs }
        assertEquals(2027, calMixed.get(Calendar.YEAR))

        val prodOnly = ExpiryDateParser.extract("TGL PRODUKSI 01/02/2026")
        assertNull(prodOnly)
    }
}
