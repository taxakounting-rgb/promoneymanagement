package com.promoney.core

import com.promoney.core.theme.Contrast
import com.promoney.core.theme.Palettes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Every palette, dark and light, must stay readable (WCAG 2.1 AA). */
class PalettesTest {
    @Test
    fun `every theme passes WCAG AA`() {
        val failures = mutableListOf<String>()
        for (p in Palettes.all) for ((mode, s) in listOf("dark" to p.dark, "light" to p.light)) {
            val backgrounds = mapOf("canvas" to s.canvas, "surface1" to s.surface1, "surface2" to s.surface2)
            val text = mapOf("textPrimary" to s.textPrimary, "textSecondary" to s.textSecondary, "textMuted" to s.textMuted,
                "income" to s.income, "expense" to s.expense, "warning" to s.warning, "info" to s.info)
            for ((tn, t) in text) for ((bn, b) in backgrounds) {
                val r = Contrast.ratio(t, b); if (r < 4.5) failures += "${p.id}/$mode $tn on $bn = ${"%.2f".format(r)}"
            }
            fun ui(name: String, fg: String, min: Double = 3.0) = listOf("canvas" to s.canvas, "surface1" to s.surface1).forEach { (bn, b) ->
                val r = Contrast.ratio(fg, b); if (r < min) failures += "${p.id}/$mode $name on $bn = ${"%.2f".format(r)}"
            }
            ui("brand", s.brand); ui("borderInteractive", s.borderInteractive); ui("focus", s.focus); ui("transfer", s.transfer)
            // Filled buttons are identified by their label (checked below, 4.5:1), not by fill-vs-background contrast.
            val btn = Contrast.ratio(s.onAction, s.action)
            if (btn < 4.5) failures += "${p.id}/$mode button text = ${"%.2f".format(btn)}"
        }
        assertEquals(emptyList<String>(), failures)
    }

    @Test
    fun `midnight is the only theme and the fallback`() {
        assertEquals(listOf("midnight"), Palettes.all.map { it.id })
        assertEquals("midnight", Palettes.DEFAULT)
        // Ids saved by older versions (indigo, promoney…) fall back to Midnight.
        assertEquals("midnight", Palettes.byId("promoney").id)
        assertTrue(Palettes.byId(null).id == "midnight")
    }
}
