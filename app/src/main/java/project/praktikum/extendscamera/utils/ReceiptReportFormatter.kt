package project.praktikum.extendscamera.utils

import project.praktikum.extendscamera.data.locale.DailySalesSummary
import project.praktikum.extendscamera.data.locale.StockStatusCalculator
import project.praktikum.extendscamera.data.locale.TopProductItem
import project.praktikum.extendscamera.data.locale.TransactionEntity
import project.praktikum.extendscamera.data.locale.TransactionItemEntity
import java.util.Locale

object ReceiptReportFormatter {

    fun buildReceiptText(tx: TransactionEntity, items: List<TransactionItemEntity>): String {
        val sb = StringBuilder()
        sb.appendLine("================================")
        sb.appendLine("        WARUNG KANTIN")
        sb.appendLine("     Struk Pembayaran POS")
        sb.appendLine("================================")
        sb.appendLine("No  : ${tx.invoiceCode}")
        sb.appendLine("Tgl : ${FormatUtils.formatDateTimeShort(tx.createdAt)}")
        sb.appendLine("--------------------------------")
        for (item in items) {
            sb.appendLine(item.productNameSnapshot)
            val qtyLine = "  ${item.qty} x ${FormatUtils.formatRupiah(item.unitPrice)}"
            val subtotalText = FormatUtils.formatRupiah(item.subtotal)
            val spaces = (32 - qtyLine.length - subtotalText.length).coerceAtLeast(1)
            sb.appendLine(qtyLine + " ".repeat(spaces) + subtotalText)
        }
        sb.appendLine("--------------------------------")
        appendPairLine(sb, "Total", FormatUtils.formatRupiah(tx.totalAmount))
        appendPairLine(sb, "Bayar (Tunai)", FormatUtils.formatRupiah(tx.cashReceived))
        appendPairLine(sb, "Kembalian", FormatUtils.formatRupiah(tx.changeAmount))
        sb.appendLine("================================")
        sb.append("  Terima kasih atas kunjungannya!")
        return sb.toString()
    }

    private fun appendPairLine(sb: StringBuilder, label: String, value: String) {
        val spaces = (32 - label.length - value.length).coerceAtLeast(1)
        sb.appendLine(label + " ".repeat(spaces) + value)
    }

    fun buildReportTitle(startMs: Long, endMs: Long): String {
        return "Laporan Penjualan ${FormatUtils.formatDateShort(startMs)} - ${FormatUtils.formatDateShort(endMs)}"
    }

    fun buildReportText(
        startMs: Long,
        endMs: Long,
        summary: DailySalesSummary,
        topProducts: List<TopProductItem>,
        transactions: List<TransactionEntity>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("Periode: ${FormatUtils.formatDateShort(StockStatusCalculator.startOfDayMs(startMs))} s/d ${FormatUtils.formatDateShort(StockStatusCalculator.startOfDayMs(endMs))}")
        sb.appendLine("Dicetak: ${FormatUtils.formatDateTimeShort(System.currentTimeMillis())}")
        sb.appendLine()
        sb.appendLine("RINGKASAN PENJUALAN")
        sb.appendLine("Omzet            : ${FormatUtils.formatRupiah(summary.totalRevenue)}")
        sb.appendLine("Jumlah transaksi : ${summary.totalTransactions}")
        sb.appendLine("Estimasi laba    : ${FormatUtils.formatRupiah(summary.estimatedProfit)}")
        sb.appendLine("(Laba dihitung dari item dengan harga modal tercatat)")
        sb.appendLine()
        sb.appendLine("PRODUK TERLARIS")
        if (topProducts.isEmpty()) {
            sb.appendLine("- Belum ada penjualan pada periode ini.")
        } else {
            topProducts.forEachIndexed { index, item ->
                sb.appendLine("${index + 1}. ${item.productName}")
                sb.appendLine("   Terjual ${item.totalQty} pcs • ${FormatUtils.formatRupiah(item.totalSales)}")
            }
        }
        sb.appendLine()
        sb.appendLine("DAFTAR TRANSAKSI (${transactions.size})")
        if (transactions.isEmpty()) {
            sb.appendLine("- Tidak ada transaksi pada periode ini.")
        } else {
            transactions.forEach { tx ->
                sb.appendLine("${tx.invoiceCode} • ${FormatUtils.formatDateTimeShort(tx.createdAt)}")
                sb.appendLine("   Total ${FormatUtils.formatRupiah(tx.totalAmount)} | Bayar ${FormatUtils.formatRupiah(tx.cashReceived)} | Kembali ${FormatUtils.formatRupiah(tx.changeAmount)}")
            }
        }
        return sb.toString()
    }

    fun buildReportCsv(
        startMs: Long,
        endMs: Long,
        summary: DailySalesSummary,
        topProducts: List<TopProductItem>,
        transactions: List<TransactionEntity>
    ): String {
        val sb = StringBuilder()
        // Bagian ringkasan (angka murni tanpa pemisah ribuan agar terbaca sebagai angka di Excel)
        sb.appendLine("RINGKASAN PENJUALAN")
        sb.appendLine("Periode Mulai;${FormatUtils.formatDateShort(StockStatusCalculator.startOfDayMs(startMs))}")
        sb.appendLine("Periode Akhir;${FormatUtils.formatDateShort(StockStatusCalculator.startOfDayMs(endMs))}")
        sb.appendLine("Omzet (Rp);${summary.totalRevenue}")
        sb.appendLine("Jumlah Transaksi;${summary.totalTransactions}")
        sb.appendLine("Estimasi Laba (Rp);${summary.estimatedProfit}")
        sb.appendLine()

        sb.appendLine("PRODUK TERLARIS")
        sb.appendLine("No;Nama Produk;Jumlah Terjual;Total Penjualan (Rp)")
        topProducts.forEachIndexed { index, item ->
            sb.appendLine("${index + 1};${escapeCsv(item.productName)};${item.totalQty};${item.totalSales}")
        }
        sb.appendLine()

        sb.appendLine("DETAIL TRANSAKSI")
        sb.appendLine("No Struk;Tanggal;Jam;Total (Rp);Bayar (Rp);Kembalian (Rp)")
        for (tx in transactions) {
            val localeId = Locale.forLanguageTag("id-ID")
            val tanggal = java.text.SimpleDateFormat("dd/MM/yyyy", localeId).format(java.util.Date(tx.createdAt))
            val jam = java.text.SimpleDateFormat("HH:mm:ss", localeId).format(java.util.Date(tx.createdAt))
            sb.appendLine("${escapeCsv(tx.invoiceCode)};$tanggal;$jam;${tx.totalAmount};${tx.cashReceived};${tx.changeAmount}")
        }
        return sb.toString()
    }

    private fun escapeCsv(value: String): String {
        return if (value.contains(';') || value.contains('"') || value.contains('\n')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }
}
