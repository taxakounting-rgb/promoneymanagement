package com.promoney.core.export

import java.math.BigDecimal

/** A report table: header + rows. Money cells stay BigDecimal so exports equal stored values exactly (shown with 2 decimals). */
data class Table(val title: String, val header: List<String>, val rows: List<List<Any?>>) {
    init { rows.forEach { require(it.size == header.size) { "row width ${it.size} != header ${header.size}" } } }

    companion object {
        fun cellText(v: Any?): String = when (v) {
            null -> ""
            // Stored money has 4 decimal places ("1500.0000"); show 2 ("1500.00"). A value with real
            // digits beyond 2 places (an FX rate, 0.1234) keeps them, so nothing is ever rounded away.
            is BigDecimal -> v.stripTrailingZeros().let { s -> if (s.scale() <= 2) v.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString() else s.toPlainString() }
            else -> v.toString()
        }
    }
}
