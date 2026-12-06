package com.promoney.app.ui.reports

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.promoney.core.export.CsvWriter
import com.promoney.core.export.Table
import com.promoney.core.export.XlsxWriter
import java.io.File
import java.time.LocalDate

/** Writes a report to the app cache and opens the share sheet (no storage permission needed). */
object Exporter {
    enum class Format(val ext: String, val mime: String) {
        PDF("pdf", "application/pdf"),
        XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        CSV("csv", "text/csv"),
    }

    fun export(c: Context, tables: List<Table>, format: Format, baseName: String): File {
        val dir = File(c.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "${baseName.replace(Regex("[^A-Za-z0-9_-]+"), "_")}_${LocalDate.now()}.${format.ext}")
        when (format) {
            Format.CSV -> file.writeText(tables.joinToString("\r\n") { (if (tables.size > 1) "# ${it.title}\r\n" else "") + CsvWriter.write(it) })
            Format.XLSX -> file.writeBytes(XlsxWriter.write(tables))
            Format.PDF -> writePdf(tables, file)
        }
        return file
    }

    /**
     * Saves [file] to the phone's Downloads folder (Android 10+, no permission needed) and returns its Uri.
     * Returns null on older Android; the screen then asks where to save with the system "Save as" dialog.
     */
    fun saveToDownloads(c: Context, file: File, format: Format): android.net.Uri? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, format.mime)
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/ProMoney")
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = c.contentResolver
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IllegalStateException("save_failed")
        try {
            resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear(); values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
        return uri
    }

    /** Copies [file] to a location the user picked ("Save as"). */
    fun copyTo(c: Context, file: File, target: android.net.Uri) {
        c.contentResolver.openOutputStream(target)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
    }

    /** Opens a saved file in a viewer app, if one is installed. */
    fun open(c: Context, uri: android.net.Uri, format: Format) {
        runCatching {
            c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, format.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun share(c: Context, file: File, format: Format) {
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(format.mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(Intent.createChooser(send, "Share report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** A4 PDF with the same cell text as CSV/XLSX (exact decimals), paginated. */
    private fun writePdf(tables: List<Table>, file: File) {
        val doc = PdfDocument()
        val w = 595; val h = 842; val margin = 36f
        val title = Paint().apply { textSize = 16f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val head = Paint().apply { textSize = 9f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val cell = Paint().apply { textSize = 9f; typeface = Typeface.MONOSPACE; isAntiAlias = true }
        val small = Paint().apply { textSize = 8f; isAntiAlias = true; color = 0xFF555555.toInt() }
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create())
            page!!.canvas.drawText("ProMoney · generated ${LocalDate.now()} · page $pageNo", margin, h - 20f, small)
            y = margin + 10f
        }
        newPage()
        for (t in tables) {
            if (y > h - 120) newPage()
            page!!.canvas.drawText(t.title, margin, y, title); y += 22f
            val colW = (w - 2 * margin) / t.header.size
            fun row(values: List<String>, p: Paint) {
                if (y > h - 40) { newPage() }
                values.forEachIndexed { i, v ->
                    val text = if (p.measureText(v) > colW - 4) v.take(((colW - 4) / p.measureText("M")).toInt().coerceAtLeast(3)) + "…" else v
                    page!!.canvas.drawText(text, margin + i * colW, y, p)
                }
                y += 14f
            }
            row(t.header, head)
            t.rows.forEach { r -> row(r.map(Table::cellText), cell) }
            y += 16f
        }
        page?.let { doc.finishPage(it) }
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
    }
}
