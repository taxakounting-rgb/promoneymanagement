package com.promoney.core.export

import java.math.BigDecimal

/** A report table: header + rows. Money cells stay BigDecimal so exports equal stored values exactly. */
data class Table(val title: String, val header: List<String>, val rows: List<List<Any?>>) {
    init { rows.forEach { require(it.size == header.size) { "row width ${it.size} != header ${header.size}" } } }

    companion object {
        fun cellText(v: Any?): String = when (v) {
            null -> ""
            is BigDecimal -> v.toPlainString()
            else -> v.toString()
        }
    }
}
