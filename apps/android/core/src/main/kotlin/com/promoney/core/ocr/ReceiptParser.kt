package com.promoney.core.ocr

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Turns OCR text (ML Kit on Android, Vision on iOS) into SUGGESTED fields with
 * a confidence per field. The result is never saved automatically: the user
 * reviews and edits every field on the OCR review screen first.
 */
object ReceiptParser {
    data class Field<T>(val value: T?, val confidence: Double)
    data class Result(
        val merchant: Field<String>,
        val total: Field<BigDecimal>,
        val date: Field<LocalDate>,
        val tax: Field<BigDecimal>,
        val currency: Field<String>,
    )

    private val amountRe = Regex("""(?<![\d.])(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d{1,2}))?(?![\d])""")
    private val totalWords = Regex("""\b(grand\s*total|net\s*total|total\s*amount|amount\s*due|net\s*payable|total|payable|balance\s*due)\b""", RegexOption.IGNORE_CASE)
    private val subtotalWords = Regex("""\b(sub\s*-?\s*total|discount|change|cash\s*tendered|tendered|qty|quantity)\b""", RegexOption.IGNORE_CASE)
    private val taxWords = Regex("""\b(gst|sales\s*tax|vat|tax|fed|pst)\b""", RegexOption.IGNORE_CASE)
    private val currencyHints = listOf(
        "PKR" to Regex("""\b(pkr|rs\.?|rupees?)\b|₨""", RegexOption.IGNORE_CASE),
        "USD" to Regex("""\busd\b|\$"""),
        "AED" to Regex("""\b(aed|dhs?|dirhams?)\b""", RegexOption.IGNORE_CASE),
        "SAR" to Regex("""\b(sar|riyals?)\b""", RegexOption.IGNORE_CASE),
        "GBP" to Regex("""\bgbp\b|£""", RegexOption.IGNORE_CASE),
        "EUR" to Regex("""\beur\b|€""", RegexOption.IGNORE_CASE),
        "INR" to Regex("""\binr\b|₹""", RegexOption.IGNORE_CASE),
    )
    private val datePatterns = listOf(
        Regex("""\b(\d{4})-(\d{2})-(\d{2})\b""") to "yyyy-MM-dd",
        Regex("""\b(\d{1,2})[/.-](\d{1,2})[/.-](\d{4})\b""") to "d/M/yyyy",
        Regex("""\b(\d{1,2})[/.-](\d{1,2})[/.-](\d{2})\b""") to "d/M/yy",
        Regex("""\b(\d{1,2})[ -]([A-Za-z]{3})[a-z]*[ -,]*(\d{4})\b""") to "d MMM yyyy",
        Regex("""\b([A-Za-z]{3})[a-z]* (\d{1,2}),? (\d{4})\b""") to "MMM d yyyy",
    )

    fun parse(text: String, today: LocalDate = LocalDate.now()): Result {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return Result(merchant(lines), total(lines), date(lines, today), tax(lines), currency(text))
    }

    private fun amounts(line: String): List<BigDecimal> = amountRe.findAll(line).mapNotNull { m ->
        val int = m.groupValues[1].replace(",", "")
        val frac = m.groupValues[2]
        if (int.length > 9) null else BigDecimal(if (frac.isEmpty()) int else "$int.$frac")
    }.toList()

    private fun merchant(lines: List<String>): Field<String> {
        val candidate = lines.take(6).firstOrNull { l ->
            l.count { it.isLetter() } >= 3 && !totalWords.containsMatchIn(l) && !taxWords.containsMatchIn(l) &&
                l.count { it.isDigit() } <= l.length / 3 && !l.contains("receipt", true) && !l.contains("invoice", true)
        } ?: return Field(null, 0.0)
        val clean = candidate.replace(Regex("""\s+"""), " ").trim().take(60)
        val conf = if (lines.indexOf(candidate) == 0) 0.85 else 0.6
        return Field(clean, conf)
    }

    private fun total(lines: List<String>): Field<BigDecimal> {
        // Prefer the LAST "total"-like line (grand total comes after subtotal), excluding subtotal/change.
        val keyed = lines.withIndex().filter { (_, l) -> totalWords.containsMatchIn(l) && !subtotalWords.containsMatchIn(l) && !taxWords.containsMatchIn(l) }
        for ((idx, l) in keyed.reversed()) {
            val onLine = amounts(l)
            val v = onLine.maxOrNull() ?: lines.getOrNull(idx + 1)?.let { amounts(it).maxOrNull() }
            if (v != null && v.signum() > 0) return Field(v, if (Regex("grand|net|amount due|payable", RegexOption.IGNORE_CASE).containsMatchIn(l)) 0.92 else 0.85)
        }
        val all = lines.flatMap { amounts(it) }.filter { it.signum() > 0 }
        return all.maxOrNull()?.let { Field(it, 0.4) } ?: Field(null, 0.0)
    }

    private fun tax(lines: List<String>): Field<BigDecimal> {
        val l = lines.lastOrNull { taxWords.containsMatchIn(it) && !it.contains("ntn", true) && !it.contains("strn", true) }
            ?: return Field(null, 0.0)
        val nonPercent = amountRe.findAll(l).filter { m -> l.getOrNull(m.range.last + 1) != '%' }.map { m ->
            BigDecimal(m.groupValues[1].replace(",", "") + if (m.groupValues[2].isEmpty()) "" else "." + m.groupValues[2])
        }.toList()
        return nonPercent.maxOrNull()?.let { Field(it, 0.75) } ?: Field(null, 0.0)
    }

    private fun date(lines: List<String>, today: LocalDate): Field<LocalDate> {
        for (l in lines) for ((re, kind) in datePatterns) {
            val m = re.find(l) ?: continue
            val d = try {
                when (kind) {
                    "yyyy-MM-dd" -> LocalDate.parse(m.value)
                    "d/M/yyyy" -> LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                    "d/M/yy" -> LocalDate.of(2000 + m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                    "d MMM yyyy" -> LocalDate.parse("${m.groupValues[1].padStart(2, '0')} ${m.groupValues[2].lowercase().replaceFirstChar { it.uppercase() }} ${m.groupValues[3]}",
                        DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH))
                    else -> LocalDate.parse("${m.groupValues[1].lowercase().replaceFirstChar { it.uppercase() }} ${m.groupValues[2].padStart(2, '0')} ${m.groupValues[3]}",
                        DateTimeFormatter.ofPattern("MMM dd yyyy", Locale.ENGLISH))
                }
            } catch (_: DateTimeParseException) { null } catch (_: java.time.DateTimeException) { null } ?: continue
            if (d.isAfter(today.plusDays(1)) || d.isBefore(today.minusYears(5))) continue
            return Field(d, if (kind == "yyyy-MM-dd" || kind.contains("MMM")) 0.9 else 0.75)
        }
        return Field(null, 0.0)
    }

    private fun currency(text: String): Field<String> {
        val hits = currencyHints.filter { (_, re) -> re.containsMatchIn(text) }.map { it.first }
        return when {
            hits.size == 1 -> Field(hits.first(), 0.85)
            hits.isNotEmpty() -> Field(hits.first(), 0.5)
            else -> Field(null, 0.0)
        }
    }
}
