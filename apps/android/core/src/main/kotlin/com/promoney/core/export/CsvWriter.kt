package com.promoney.core.export

/** RFC 4180 CSV. Numbers are written as plain decimals ("1250.50"), never in exponent form. */
object CsvWriter {
    fun write(t: Table): String = buildString {
        append(t.header.joinToString(",") { esc(it) }).append("\r\n")
        t.rows.forEach { r -> append(r.joinToString(",") { esc(Table.cellText(it)) }).append("\r\n") }
    }

    private fun esc(s: String): String {
        // Neutralise spreadsheet formula injection (cells starting with = + - @ that are not numbers).
        val safe = if (s.isNotEmpty() && s[0] in "=+-@" && s.toBigDecimalOrNull() == null) "'$s" else s
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}
