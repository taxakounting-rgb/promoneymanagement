package com.promoney.core

import com.promoney.core.export.CsvWriter
import com.promoney.core.export.Table
import com.promoney.core.export.XlsxWriter
import com.promoney.core.insights.Insights
import com.promoney.core.ocr.ReceiptParser
import com.promoney.core.sync.Outbox
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.zip.ZipInputStream
import kotlin.random.Random

class OcrExportSyncTest {
    private val today = LocalDate.of(2026, 12, 2)

    @Test
    fun `receipt parser suggests fields with confidence`() {
        val text = """
            IMTIAZ SUPER MARKET
            Shop 4, Gulberg, Lahore
            Date: 28/11/2026  14:05
            Milk 1L            320.00
            Bread              180.00
            Sub Total        1,500.00
            GST 18%            270.00
            Grand Total Rs   1,770.00
            Cash             2,000.00
            Change             230.00
        """.trimIndent()
        val r = ReceiptParser.parse(text, today)
        assertEquals("IMTIAZ SUPER MARKET", r.merchant.value)
        assertEquals(BigDecimal("1770.00"), r.total.value)
        assertTrue(r.total.confidence >= 0.85)
        assertEquals(BigDecimal("270.00"), r.tax.value)
        assertEquals(LocalDate.of(2026, 11, 28), r.date.value)
        assertEquals("PKR", r.currency.value)
    }

    @Test
    fun `receipt parser is honest when unsure`() {
        val r = ReceiptParser.parse("blurry\n123 45", today)
        assertTrue(r.total.confidence < 0.5)
        assertNull(r.date.value)
    }

    private val table = Table("Transactions", listOf("Date", "Description", "Amount"),
        listOf(listOf(LocalDate.of(2026, 1, 2), "Groceries, \"weekly\"", BigDecimal("1250.50")), listOf(LocalDate.of(2026, 1, 3), "=HYPERLINK(x)", BigDecimal("-0.10"))))

    @Test
    fun `stored 4-decimal amounts are shown with 2 decimals without rounding real digits`() {
        assertEquals("1500.00", Table.cellText(BigDecimal("1500.0000")))
        assertEquals("-0.10", Table.cellText(BigDecimal("-0.1000")))
        assertEquals("12.00", Table.cellText(BigDecimal("12")))
        assertEquals("0.1234", Table.cellText(BigDecimal("0.1234")))
    }

    @Test
    fun `csv keeps exact amounts and escapes`() {
        val csv = CsvWriter.write(table)
        assertTrue(csv.contains("2026-01-02,\"Groceries, \"\"weekly\"\"\",1250.50\r\n"))
        assertTrue(csv.contains("'=HYPERLINK(x),-0.10"), "formula injection neutralised")
    }

    @Test
    fun `xlsx is a valid zip with exact numeric cells`() {
        val bytes = XlsxWriter.write(listOf(table))
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) { val e = z.nextEntry ?: break; entries[e.name] = z.readBytes().toString(Charsets.UTF_8) }
        }
        assertTrue("xl/workbook.xml" in entries && "[Content_Types].xml" in entries)
        val sheet = entries.getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("<c r=\"C2\"><v>1250.50</v></c>"))
        assertTrue(sheet.contains("Groceries, &quot;weekly&quot;"))
        assertEquals("AA", XlsxWriter.col(26))
    }

    @Test
    fun `outbox states and backoff`() {
        assertEquals(Outbox.State.CONFIRMED, Outbox.onResponse(Outbox.Response.Success))
        assertEquals(Outbox.State.PENDING, Outbox.onResponse(Outbox.Response.Transient()))
        assertEquals(Outbox.State.REJECTED, Outbox.onResponse(Outbox.Response.Rejected("invalid_amount")))
        assertEquals(Outbox.State.PENDING, Outbox.onRestart(Outbox.State.IN_FLIGHT))
        val noJitter = object : Random() { override fun nextBits(bitCount: Int) = 0; override fun nextDouble() = 0.5 }
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 32000L, 60000L, 60000L), (0..7).map { Outbox.backoffMillis(it, random = noJitter) })
        assertEquals(120_000L, Outbox.backoffMillis(0, retryAfterSeconds = 120, random = noJitter))
    }

    @Test
    fun `merge never auto-resolves a financial clash`() {
        val base = mapOf("amount" to "100", "notes" to "a", "description" to "x")
        val merged = Outbox.merge(base, base + ("notes" to "server"), base + ("description" to "client"))
        assertEquals(mapOf("amount" to "100", "notes" to "server", "description" to "client"), merged.merged)
        val clash = Outbox.merge(base, base + ("amount" to "120"), base + ("amount" to "150"))
        assertNull(clash.merged)
        assertEquals(setOf("amount"), clash.parkedFields)
    }

    @Test
    fun `insights`() {
        val unusual = Insights.unusualSpending(mapOf("Dining" to listOf("5000", "6000", "4000", "16000").map(::BigDecimal),
            "Fuel" to listOf("8000", "8000", "8000", "9000").map(::BigDecimal)), "PKR")
        assertEquals(listOf("Unusual spending: Dining"), unusual.map { it.title })
        val warn = Insights.cashFlowWarning(BigDecimal("20000"), today,
            listOf(Insights.Flow(today.plusDays(3), BigDecimal("-15000")), Insights.Flow(today.plusDays(10), BigDecimal("-8000"))), "PKR")
        assertNotNull(warn)
        assertEquals(Insights.Label.ESTIMATE, warn!!.label)
        assertTrue(warn.title.contains(today.plusDays(10).toString()))
    }
}
