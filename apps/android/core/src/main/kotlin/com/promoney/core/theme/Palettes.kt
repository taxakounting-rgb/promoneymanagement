package com.promoney.core.theme

/**
 * The app's colour theme (Midnight). It has a dark and a light scheme; every
 * text/background pair is checked against WCAG 2.1 AA in PalettesTest, so a
 * colour that is hard to read fails the build. Money semantics stay fixed: income is green, expenses are rose, transfers cyan.
 */
object Palettes {
    data class Scheme(
        val canvas: String, val surface1: String, val surface2: String, val gradientEnd: String,
        val border: String, val borderInteractive: String,
        val textPrimary: String, val textSecondary: String, val textMuted: String,
        val brand: String, val brandSecondary: String, val accent: String,
        val action: String, val onAction: String, val focus: String,
        val income: String, val expense: String, val warning: String, val info: String, val transfer: String,
    )

    data class Palette(val id: String, val name: String, val dark: Scheme, val light: Scheme)

    private fun dark(canvas: String, s1: String, s2: String, end: String, border: String, bi: String, sec: String, muted: String,
                     brand: String, brand2: String, accent: String, action: String, focus: String) = Scheme(
        canvas, s1, s2, end, border, bi, "#F8FAFC", sec, muted, brand, brand2, accent, action, "#FFFFFF", focus,
        income = "#34D399", expense = "#FDA4AF", warning = "#FBBF24", info = "#93C5FD", transfer = "#22D3EE",
    )

    private fun light(canvas: String, s2: String, border: String, brand: String, brand2: String, accent: String, action: String) = Scheme(
        canvas, "#FFFFFF", s2, "#FFFFFF", border, "#64748B", "#0F172A", "#334155", "#475569", brand, brand2, accent, action, "#FFFFFF", action,
        income = "#065F46", expense = "#BE123C", warning = "#92400E", info = "#1D4ED8", transfer = "#0E7490",
    )

    /**
     * "Midnight": the one ProMoney theme, coloured from the wallet logo (navy #00188D, royal blue #0144EF,
     * bright blue #0897FF, cyan #00ABFC). Dark (default) is true black with blue-tinted cards; light is a
     * cool blue-grey with white cards. Every text/money colour passes WCAG AA (PalettesTest).
     */
    private val midnight = Palette("midnight", "Midnight",
        dark("#000000", "#0D1117", "#161C27", "#000000", "#232B38", "#94A3B8", "#E2E8F0", "#A3ACBA", "#5AB0FF", "#38BDF8", "#22D3EE", "#0A5BFF", "#38BDF8"),
        light("#F3F6FB", "#E6ECF5", "#D3DCEA", "#0047E0", "#0B6BD8", "#0369A1", "#0047E0"))

    val all: List<Palette> = listOf(midnight)

    const val DEFAULT = "midnight"
    fun byId(id: String?): Palette = all.firstOrNull { it.id == id } ?: all.first()
}

/** WCAG 2.1 relative-luminance contrast ratio between two "#RRGGBB" colours. */
object Contrast {
    private fun lum(hex: String): Double {
        val ch = listOf(1, 3, 5).map { hex.substring(it, it + 2).toInt(16) / 255.0 }
            .map { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch[0] + 0.7152 * ch[1] + 0.0722 * ch[2]
    }
    fun ratio(a: String, b: String): Double { val (x, y) = listOf(lum(a), lum(b)).sortedDescending(); return (x + 0.05) / (y + 0.05) }
}
