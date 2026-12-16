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
            Format.PDF -> writePdf(c, tables, file)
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

    /**
     * Bank-statement style A4 portrait PDF (tables with 7+ columns use a slightly smaller font):
     *  - every page: a ProMoney header band (logo, document title, generation time) and a footer
     *    (disclaimer, "Developed by AuraXperts", "Page X of Y");
     *  - each table: title and record count, a shaded column header repeated on every page,
     *    zebra rows, amounts right-aligned with thousands separators (negatives in red), dates as
     *    "01 Dec 2026";
     *  - text never ends in "...": long descriptions and account names wrap onto more lines, and
     *    column widths follow their content. Cell values are the same exact figures as CSV/XLSX.
     */
    private fun writePdf(c: Context, tables: List<Table>, file: File) {
        val doc = PdfDocument()
        var page: PdfDocument.Page? = null
        drawStatement(c, tables, { n, w, h -> page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create()); page!!.canvas }, { page?.let(doc::finishPage) })
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
    }

    /** Draws the PDF pages onto canvases from [start] (also used to preview pages as images). */
    internal fun drawStatement(c: Context, tables: List<Table>, start: (page: Int, w: Int, h: Int) -> android.graphics.Canvas, end: () -> Unit) {
        // Always A4 portrait (595 x 842 pt), like a bank statement; wide tables get a smaller font and wrap.
        val w = 595
        val h = 842
        val m = 34f
        val dense = tables.any { it.header.size >= 7 }
        val cellSize = if (dense) 7f else 7.6f
        val sans = Typeface.create("sans-serif", Typeface.NORMAL)
        val bold = Typeface.create("sans-serif", Typeface.BOLD)
        fun paint(size: Float, tf: Typeface, color: Long) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = tf; this.color = color.toInt() }
        val cellP = paint(cellSize, sans, 0xFF1F2937).apply { fontFeatureSettings = "tnum" }
        val negP = paint(cellSize, sans, 0xFFB42318).apply { fontFeatureSettings = "tnum" }
        val headP = paint(cellSize, bold, 0xFF0B1B4D)
        val titleP = paint(12.5f, bold, 0xFF0B1B4D)
        val metaP = paint(7.6f, sans, 0xFF6B7280)
        val footP = paint(7f, sans, 0xFF6B7280)
        val footBoldP = paint(7f, bold, 0xFF374151)
        val white = paint(16f, bold, 0xFFFFFFFF)
        val whiteSmall = paint(8f, sans, 0xDDFFFFFF)
        val whiteTitle = paint(11f, bold, 0xFFFFFFFF)
        val rule = Paint().apply { color = 0xFFE5E7EB.toInt(); strokeWidth = 0.6f }
        val zebra = Paint().apply { color = 0xFFF6F8FC.toInt() }
        val headFill = Paint().apply { color = 0xFFE8EEFF.toInt() }
        val logo = runCatching { android.graphics.BitmapFactory.decodeResource(c.resources, com.promoney.app.R.drawable.logo_white) }.getOrNull()
        val generated = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", java.util.Locale.ENGLISH))
        val docTitle = if (tables.size == 1) tables[0].title else "ProMoney report"
        val bandH = 62f
        val bottom = h - 44f

        /** Shortens [text] with an ellipsis so it fits [maxW]; never draws past the page edge. */
        fun fit(text: String, p: Paint, maxW: Float): String {
            if (p.measureText(text) <= maxW) return text
            var n = text.length
            while (n > 1 && p.measureText(text, 0, n) + p.measureText("…") > maxW) n--
            return text.take(n).trimEnd() + "…"
        }

        fun drawHeader(cv: android.graphics.Canvas) {
            val band = Paint().apply {
                shader = android.graphics.LinearGradient(0f, 0f, w.toFloat(), bandH, 0xFF00188D.toInt(), 0xFF0144EF.toInt(), android.graphics.Shader.TileMode.CLAMP)
            }
            cv.drawRect(0f, 0f, w.toFloat(), bandH, band)
            var x = m
            if (logo != null) { cv.drawBitmap(logo, null, android.graphics.RectF(m, 15f, m + 32f, 47f), Paint(Paint.FILTER_BITMAP_FLAG)); x += 42f }
            cv.drawText("ProMoney", x, 31f, white)
            cv.drawText("Money management statement", x, 45f, whiteSmall)
            // Right block: kept inside the margin and clear of the brand on the left.
            val leftEnd = x + maxOf(white.measureText("ProMoney"), whiteSmall.measureText("Money management statement")) + 18f
            val room = (w - m) - leftEnd
            val title = fit(docTitle, whiteTitle, room)
            cv.drawText(title, w - m - whiteTitle.measureText(title), 30f, whiteTitle)
            val gen = fit("Generated $generated", whiteSmall, room)
            cv.drawText(gen, w - m - whiteSmall.measureText(gen), 45f, whiteSmall)
        }

        fun drawFooter(cv: android.graphics.Canvas, page: Int, total: Int) {
            cv.drawLine(m, h - 34f, w - m, h - 34f, rule)
            val pg = "Page $page of $total"
            val pgW = footBoldP.measureText(pg)
            cv.drawText(fit("Generated from the records you entered in ProMoney. This is not a bank-issued statement.", footP, w - 2 * m - pgW - 12f), m, h - 22f, footP)
            cv.drawText("Developed by AuraXperts", m, h - 12f, footBoldP)
            cv.drawText(pg, w - m - pgW, h - 22f, footBoldP)
        }

        val isoDate = Regex("""\d{4}-\d{2}-\d{2}""")
        val number = Regex("""-?\d+(\.\d+)?""")
        fun pretty(v: Any?): String {
            val t = Table.cellText(v)
            return when {
                t.matches(isoDate) -> runCatching { java.time.LocalDate.parse(t).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy", java.util.Locale.ENGLISH)) }.getOrDefault(t)
                (v is java.math.BigDecimal || v is Number) && t.matches(number) -> {
                    val neg = t.startsWith("-"); val body = t.removePrefix("-")
                    val int = body.substringBefore('.'); val frac = body.substringAfter('.', "")
                    (if (neg) "-" else "") + int.reversed().chunked(3).joinToString(",").reversed() + (if (frac.isNotEmpty()) ".$frac" else "")
                }
                else -> t
            }
        }

        fun wrap(text: String, p: Paint, width: Float): List<String> {
            if (text.isEmpty()) return listOf("")
            val maxW = width.coerceAtLeast(1f)
            val lines = mutableListOf<String>()
            var cur = ""
            fun pushWord(word: String) {
                var wd = word
                while (wd.length > 1 && p.measureText(wd) > maxW) {   // a single word longer than the column: break it
                    var n = wd.length
                    while (n > 1 && p.measureText(wd, 0, n) > maxW) n--
                    if (cur.isNotEmpty()) { lines += cur; cur = "" }
                    lines += wd.substring(0, n); wd = wd.substring(n)
                }
                cur = if (cur.isEmpty()) wd else if (p.measureText("$cur $wd") <= maxW) "$cur $wd" else { lines += cur; wd }
            }
            text.split(' ').forEach(::pushWord)
            if (cur.isNotEmpty()) lines += cur
            return lines
        }

        class Laid(val table: Table, val cells: List<List<String>>, val widths: FloatArray, val right: BooleanArray)
        val avail = w - 2 * m
        val laid = tables.map { t ->
            val cells = t.rows.map { r -> r.map(::pretty) }
            val n = t.header.size
            val right = BooleanArray(n) { i -> t.rows.isNotEmpty() && t.rows.all { r -> r[i] == null || r[i] is java.math.BigDecimal || r[i] is Number } && t.rows.any { it[i] != null } }
            val fixed = BooleanArray(n) { i -> right[i] || cells.all { it[i].length <= 12 } }
            val natural = FloatArray(n) { i -> maxOf(headP.measureText(t.header[i]), cells.maxOfOrNull { cellP.measureText(it[i]) } ?: 0f) + 10f }
            val widths = natural.copyOf()
            val sum = natural.sum()
            if (sum <= avail) {
                val grow = (0 until n).filter { !fixed[it] }.ifEmpty { (0 until n).toList() }
                val extra = avail - sum; val base = grow.sumOf { natural[it].toDouble() }.toFloat()
                grow.forEach { widths[it] += extra * natural[it] / base }
            } else {
                val fixedSum = (0 until n).filter { fixed[it] }.sumOf { natural[it].toDouble() }.toFloat()
                val flex = (0 until n).filter { !fixed[it] }
                if (flex.isEmpty() || fixedSum > avail * 0.85f) {
                    for (i in 0 until n) widths[i] = natural[i] * avail / sum
                } else {
                    val room = avail - fixedSum; val flexSum = flex.sumOf { natural[it].toDouble() }.toFloat()
                    flex.forEach { widths[it] = maxOf(48f, room * natural[it] / flexSum) }
                    val over = widths.sum() - avail
                    if (over > 0) flex.forEach { widths[it] -= over * widths[it] / flex.sumOf { j -> widths[j].toDouble() }.toFloat() }
                }
            }
            Laid(t, cells, widths, right)
        }

        val amountBold = paint(10f, bold, 0xFF0B1B4D).apply { fontFeatureSettings = "tnum" }
        val negBold = paint(10f, bold, 0xFFB42318).apply { fontFeatureSettings = "tnum" }
        fun summary(t: Table): Triple<String, java.math.BigDecimal, java.math.BigDecimal>? {
            val ai = t.header.indexOfLast { it.startsWith("Amount") }
            if (ai < 0 || t.rows.isEmpty() || !t.title.startsWith("Statement")) return null
            val ci = t.header.indexOf("Currency")
            val cur = Regex("""\(([A-Z]{3})\)""").find(t.header[ai])?.groupValues?.get(1)
                ?: if (ci >= 0) t.rows.map { it[ci]?.toString() }.distinct().singleOrNull() else null
            cur ?: return null
            val vals = t.rows.mapNotNull { it[ai] as? java.math.BigDecimal }
            return Triple(cur, vals.filter { it.signum() > 0 }.fold(java.math.BigDecimal.ZERO, java.math.BigDecimal::add),
                vals.filter { it.signum() < 0 }.fold(java.math.BigDecimal.ZERO, java.math.BigDecimal::add))
        }
        val lineH = 10f; val padV = 4.5f; val padH = 5f
        fun render(draw: Boolean, total: Int): Int {
            var pageNo = 0
            var cv: android.graphics.Canvas? = null
            var y = 0f
            fun newPage() {
                if (draw && pageNo > 0) end()
                pageNo++
                if (draw) {
                    cv = start(pageNo, w, h)
                    drawHeader(cv!!); drawFooter(cv!!, pageNo, total)
                }
                y = bandH + 26f
            }
            fun headerRow(l: Laid) {
                val rowH = 18f
                cv?.drawRect(m, y, m + avail, y + rowH, headFill)
                var x = m
                l.table.header.forEachIndexed { i, full ->
                    val label = fit(full, headP, l.widths[i] - 2 * padH)
                    val tx = if (l.right[i]) x + l.widths[i] - padH - headP.measureText(label) else x + padH
                    cv?.drawText(label, tx, y + 12f, headP)
                    x += l.widths[i]
                }
                y += rowH
            }
            newPage()
            for (l in laid) {
                if (y + 70f > bottom) newPage()
                val count = "${l.table.rows.size} record" + if (l.table.rows.size == 1) "" else "s"
                val countW = metaP.measureText(count)
                cv?.drawText(fit(l.table.title, titleP, avail - countW - 12f), m, y + 10f, titleP)
                cv?.drawText(count, m + avail - countW, y + 10f, metaP)
                y += 20f
                // Statement summary: money in / money out / net, when the table has one amount column in one currency.
                summary(l.table)?.let { (cur, inflow, outflow) ->
                    val boxW = (avail - 16f) / 3
                    listOf("Money in" to inflow, "Money out" to outflow, "Net" to inflow.add(outflow)).forEachIndexed { i, (label, v) ->
                        val x0 = m + i * (boxW + 8f)
                        cv?.drawRoundRect(android.graphics.RectF(x0, y, x0 + boxW, y + 34f), 6f, 6f, headFill)
                        cv?.drawText(label, x0 + 10f, y + 13f, metaP)
                        val p = if (v.signum() < 0) negBold else amountBold
                        cv?.drawText(fit("$cur " + pretty(v), p, boxW - 16f), x0 + 10f, y + 27f, p)
                    }
                    y += 46f
                }
                headerRow(l)
                if (l.cells.isEmpty()) { cv?.drawText("No records for this period.", m + padH, y + 14f, metaP); y += 22f }
                l.cells.forEachIndexed { ri, row ->
                    // A cell never grows taller than one page: very long text is cut with an ellipsis.
                    val maxLines = ((bottom - (bandH + 26f) - 18f - 2 * padV) / lineH).toInt().coerceAtLeast(1)
                    val wrapped = row.mapIndexed { i, t ->
                        if (l.right[i]) listOf(t) else wrap(t, cellP, l.widths[i] - 2 * padH).let { ls ->
                            if (ls.size <= maxLines) ls else ls.take(maxLines - 1) + (ls[maxLines - 1].dropLast(1) + "…")
                        }
                    }
                    val rowH = wrapped.maxOf { it.size } * lineH + 2 * padV
                    if (y + rowH > bottom) { newPage(); headerRow(l) }
                    if (ri % 2 == 1) cv?.drawRect(m, y, m + avail, y + rowH, zebra)
                    var x = m
                    wrapped.forEachIndexed { i, lines ->
                        lines.forEachIndexed { li, line ->
                            val p = if (l.right[i] && line.startsWith("-")) negP else cellP
                            val tx = if (l.right[i]) x + l.widths[i] - padH - p.measureText(line) else x + padH
                            cv?.drawText(line, tx, y + padV + 7.5f + li * lineH, p)
                        }
                        x += l.widths[i]
                    }
                    y += rowH
                    cv?.drawLine(m, y, m + avail, y, rule)
                }
                y += 22f
            }
            if (draw) end()
            return pageNo
        }

        render(true, render(false, 0))
    }
}
