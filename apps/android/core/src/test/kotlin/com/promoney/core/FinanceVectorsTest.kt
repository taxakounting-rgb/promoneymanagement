package com.promoney.core

import com.promoney.core.finance.Amortization
import com.promoney.core.finance.HealthScore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/** Shared finance vectors: the Kotlin engine must match SQL/TypeScript row for row. */
class FinanceVectorsTest {
    private fun shared(path: String) = Json.parseToJsonElement(File(System.getProperty("promoney.sharedDir"), path).readText()).jsonObject

    @Test
    fun `every amortisation row matches the SQL-verified fixture`() {
        val cases = shared("financial-specs/vectors/amortization-rows.json")["cases"]!!.jsonArray
        var rows = 0
        for (c in cases.map { it.jsonObject }) {
            val s = { k: String -> c[k]!!.jsonPrimitive.content }
            val places = c["places"]!!.jsonPrimitive.int
            val method = if (s("method") == "flat") Amortization.Method.FLAT else Amortization.Method.REDUCING_BALANCE
            val got = Amortization.schedule(BigDecimal(s("principal")), BigDecimal(s("rate")), c["months"]!!.jsonPrimitive.int,
                LocalDate.parse(s("firstDue")), places, method)
                .map { listOf(it.seqNo.toString(), it.dueDate.toString(), it.interest.setScale(places).toPlainString(),
                    it.principal.setScale(places).toPlainString(), it.installment.setScale(places).toPlainString()) }
            val want = c["rows"]!!.jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }
            assertEquals(want, got, "case ${s("id")}")
            rows += want.size
        }
        assertEquals(723, rows)
    }

    @Test
    fun `health score vectors`() {
        for (c in shared("financial-specs/vectors/health-score.json")["cases"]!!.jsonArray.map { it.jsonObject }) {
            val i = c["inputs"]!!.jsonObject
            fun d(k: String) = BigDecimal(i[k]!!.jsonPrimitive.content)
            fun n(k: String) = i[k]!!.jsonPrimitive.int
            val r = HealthScore.compute(HealthScore.Inputs(d("avgMonthlyIncome"), d("avgMonthlyNetExpenses"), d("avgMonthlyDebtPayments"),
                n("budgetsEvaluated"), n("budgetsWithinLimit"), d("emergencyFundBalance"), d("emergencyFundTargetMonths"),
                d("cardOutstandingTotal"), d("cardLimitTotal"), n("billsDue6m"), n("billsPaidOnTime6m")))
            val e = c["expected"]!!.jsonObject
            val id = c["id"]!!.jsonPrimitive.content
            assertEquals(e["score"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.int }, r.score, id)
            assertEquals(e["grade"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.content }, r.grade, id)
            assertEquals(e["availablePoints"]!!.jsonPrimitive.int, r.availablePoints, id)
            (e["points"] as? JsonObject)?.forEach { (k, v) ->
                val got = r.components.first { it.key == k }.points?.toPlainString()
                assertEquals(if (v is JsonNull) null else v.jsonPrimitive.content, got, "$id/$k")
            }
            assertEquals(6, r.components.size, "breakdown always has all six components")
        }
    }
}
