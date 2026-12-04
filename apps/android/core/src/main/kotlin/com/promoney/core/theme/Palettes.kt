package com.promoney.core.theme

/**
 * Selectable colour themes. Each palette has a dark and a light scheme; every
 * text/background pair is checked against WCAG 2.1 AA in PalettesTest, so a
 * new palette that is hard to read fails the build. Money semantics stay
 * fixed across palettes: income is green, expenses are rose, transfers cyan.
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
     * "ProMoney Blue" (default): light #F0F4FF canvas, white cards, #1A56DB primary. Text and money
     * colours that were below 4.5:1 on the light canvas in the design brief are one step darker
     * (muted #8B92A5 → #5E6680, green #0A8C5A → #087A4E, red #E03131 → #C92A2A, amber #D97706 → #A14A07);
     * the brief's exact hues stay on icons and fills (see app ui/theme Tints).
     */
    private val proMoney = Palette("promoney", "ProMoney Blue",
        dark = Scheme(
            canvas = "#0A1128", surface1 = "#111B3A", surface2 = "#1A2750", gradientEnd = "#0A0E1A",
            border = "#24335F", borderInteractive = "#8090C0",
            textPrimary = "#F5F7FF", textSecondary = "#D5DDF5", textMuted = "#A9B4D6",
            brand = "#6B95FF", brandSecondary = "#A78BFA", accent = "#F472B6",
            action = "#1A56DB", onAction = "#FFFFFF", focus = "#7AA2FF",
            income = "#34D399", expense = "#FCA5A5", warning = "#FBBF24", info = "#93C5FD", transfer = "#22D3EE",
        ),
        light = Scheme(
            canvas = "#F0F4FF", surface1 = "#FFFFFF", surface2 = "#E8EFFF", gradientEnd = "#E8EFFF",
            border = "#E2E8F4", borderInteractive = "#7A839B",
            textPrimary = "#0A0E1A", textSecondary = "#4B5675", textMuted = "#5E6680",
            brand = "#1A56DB", brandSecondary = "#6626D9", accent = "#C2185B",
            action = "#1A56DB", onAction = "#FFFFFF", focus = "#1A56DB",
            income = "#087A4E", expense = "#C92A2A", warning = "#A14A07", info = "#1A56DB", transfer = "#0E7490",
        ),
    )

    val all: List<Palette> = listOf(
        proMoney,
        Palette("indigo", "Indigo",
            dark("#0F0A2E", "#1A1050", "#251A66", "#0F172A", "#2E2575", "#8F89C9", "#DCDAF5", "#B4B0DE", "#6366F1", "#8B5CF6", "#06B6D4", "#4F46E5", "#22D3EE"),
            light("#F0F4FF", "#E6ECFF", "#D5DCF5", "#6366F1", "#8B5CF6", "#0891B2", "#4F46E5")),
        Palette("emerald", "Emerald",
            dark("#04140F", "#0A241B", "#103327", "#0B1220", "#1B4A3A", "#7FB8A3", "#D3EDE4", "#A7CFC1", "#10B981", "#34D399", "#22D3EE", "#047857", "#6EE7B7"),
            light("#EEFBF5", "#DFF4EA", "#C7E8D8", "#059669", "#10B981", "#0891B2", "#047857")),
        Palette("ocean", "Ocean",
            dark("#06111F", "#0B1E35", "#122B4A", "#0F172A", "#1E3A5F", "#7FA6CC", "#D4E3F3", "#A9C2DD", "#0EA5E9", "#3B82F6", "#22D3EE", "#0369A1", "#38BDF8"),
            light("#EEF6FF", "#DEEDFB", "#C6DCF2", "#0284C7", "#3B82F6", "#0891B2", "#0369A1")),
        Palette("rose", "Rose",
            dark("#1A0610", "#2A0C1B", "#3A1226", "#140A12", "#5A1D38", "#C58FA8", "#F3D7E3", "#DDB0C3", "#F43F5E", "#EC4899", "#FB923C", "#BE123C", "#FDA4AF"),
            light("#FFF1F4", "#FCE3EA", "#F4C9D5", "#E11D48", "#DB2777", "#EA580C", "#BE123C")),
        Palette("violet", "Violet",
            dark("#140A2A", "#21114A", "#2D1A60", "#120F24", "#3D2A78", "#9F8FD0", "#E2DAF7", "#BDB0E3", "#8B5CF6", "#A855F7", "#EC4899", "#7C3AED", "#C4B5FD"),
            light("#F6F1FF", "#ECE3FF", "#DACCF7", "#7C3AED", "#A855F7", "#DB2777", "#6D28D9")),
        Palette("amber", "Amber",
            dark("#171006", "#261A0B", "#342511", "#14100A", "#4F3A18", "#C7A877", "#F1E4CC", "#D9C49E", "#F59E0B", "#FBBF24", "#F97316", "#B45309", "#FCD34D"),
            light("#FFF8EB", "#FCEFD5", "#F2DDB3", "#D97706", "#F59E0B", "#EA580C", "#B45309")),
        Palette("teal", "Teal",
            dark("#041615", "#0A2523", "#103532", "#0A1418", "#1B4C48", "#7FBDB6", "#D2EEEB", "#A6D2CD", "#14B8A6", "#2DD4BF", "#818CF8", "#0F766E", "#5EEAD4"),
            light("#EEFBF9", "#DFF5F2", "#C4E7E2", "#0D9488", "#14B8A6", "#6366F1", "#0F766E")),
        Palette("midnight", "Midnight",
            dark("#000000", "#0D0D0F", "#18181B", "#000000", "#27272A", "#A1A1AA", "#E4E4E7", "#A1A1AA", "#A5B4FC", "#C4B5FD", "#67E8F9", "#4F46E5", "#22D3EE"),
            light("#F4F4F5", "#E4E4E7", "#D4D4D8", "#4F46E5", "#7C3AED", "#0891B2", "#4338CA")),
    )

    const val DEFAULT = "promoney"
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
