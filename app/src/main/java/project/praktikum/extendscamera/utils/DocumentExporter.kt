package project.praktikum.extendscamera.utils

import android.content.Context
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream

object DocumentExporter {

    fun saveAsTxt(context: Context, uri: Uri, content: String) {
        context.contentResolver.openOutputStream(uri)?.use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
        } ?: throw IOException("Gagal membuka file tujuan.")
    }

    /**
     * Menyimpan CSV dengan UTF-8 BOM dan pemisah titik-koma (;) agar terbaca rapi
     * oleh Microsoft Excel dengan pengaturan regional Indonesia.
     */
    fun saveAsCsv(context: Context, uri: Uri, content: String) {
        context.contentResolver.openOutputStream(uri)?.use { stream ->
            stream.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            stream.write(content.toByteArray(Charsets.UTF_8))
        } ?: throw IOException("Gagal membuka file CSV tujuan.")
    }

    fun saveAsPdf(context: Context, uri: Uri, title: String, content: String) {
        val document = buildTextPdf(title, content)
        try {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                document.writeTo(stream)
            } ?: throw IOException("Gagal menyimpan PDF.")
        } finally {
            document.close()
        }
    }

    /**
     * Membuat file PDF di cache internal lalu mengembalikan content:// Uri via FileProvider
     * sehingga bisa langsung dibagikan ke aplikasi lain (WhatsApp, email, dll).
     */
    fun createSharedPdfUri(
        context: Context,
        title: String,
        content: String,
        fileNamePrefix: String
    ): Uri {
        val sharedDir = File(context.cacheDir, "shared").apply { mkdirs() }
        val safePrefix = fileNamePrefix.replace(Regex("[^A-Za-z0-9_-]"), "_").take(60)
        val file = File(sharedDir, "${safePrefix}_${System.currentTimeMillis()}.pdf")
        val document = buildTextPdf(title, content)
        try {
            file.outputStream().use { stream: OutputStream -> document.writeTo(stream) }
        } finally {
            document.close()
        }
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    private fun buildTextPdf(title: String, content: String): PdfDocument {
        val pageWidth = 595   // Lebar kertas A4 (points, 72 dpi)
        val pageHeight = 842  // Tinggi kertas A4 (points, 72 dpi)
        val margin = 40f
        val usableWidth = (pageWidth - margin * 2).toInt()
        val maxBottom = pageHeight - margin

        val textPaint = TextPaint().apply {
            color = Color.BLACK
            textSize = 12f
            isAntiAlias = true
        }

        val fullText = if (title.isNotBlank()) "$title\n\n$content" else content
        val layout = StaticLayout.Builder
            .obtain(fullText, 0, fullText.length, textPaint, usableWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.2f)
            .build()

        val document = PdfDocument()
        try {
            var pageNumber = 1
            var page = document.startPage(
                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
            )
            var canvas = page.canvas
            var currentY = margin

            for (line in 0 until layout.lineCount) {
                val lineHeight = layout.getLineBottom(line) - layout.getLineTop(line)
                if (currentY + lineHeight > maxBottom && line > 0) {
                    document.finishPage(page)
                    pageNumber++
                    page = document.startPage(
                        PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                    )
                    canvas = page.canvas
                    currentY = margin
                }

                val lineStart = layout.getLineStart(line)
                val lineEnd = layout.getLineEnd(line)
                val lineText = fullText.substring(lineStart, lineEnd).trimEnd('\r', '\n')
                canvas.drawText(
                    lineText,
                    margin,
                    currentY - textPaint.fontMetrics.ascent,
                    textPaint
                )
                currentY += lineHeight
            }

            document.finishPage(page)
            return document
        } catch (e: Exception) {
            document.close()
            throw e
        }
    }
}
