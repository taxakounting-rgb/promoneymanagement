package com.promoney.core

import com.promoney.core.ui.AppVersion
import com.promoney.core.ui.DashboardLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DashboardLayoutTest {
    @Test fun `empty layout is the default order, all visible`() {
        val l = DashboardLayout.parse(null)
        assertEquals(DashboardLayout.DEFAULT_ORDER, l.map { it.id })
        assert(l.all { it.visible })
    }

    @Test fun `saved order and hidden cards round-trip, unknown ids dropped, new ids appended`() {
        val l = DashboardLayout.parse("recent,-health,bogus,month,recent", listOf("net_worth", "month", "health", "recent"))
        assertEquals(listOf("recent", "health", "month", "net_worth"), l.map { it.id })
        assertEquals(listOf(true, false, true, true), l.map { it.visible })
        assertEquals("recent,-health,month,net_worth", DashboardLayout.serialize(l))
    }

    @Test fun `move and toggle`() {
        val l = DashboardLayout.parse(null, listOf("a", "b", "c"))
        assertEquals(listOf("b", "a", "c"), DashboardLayout.move(l, 1, -1).map { it.id })
        assertEquals(l, DashboardLayout.move(l, 0, -1))
        assertEquals(false, DashboardLayout.toggle(l, "c").last().visible)
    }

    @Test fun `version comparison is numeric, not text`() {
        assert(AppVersion.compare("0.10.0", "0.9.9") > 0)
        assertEquals(0, AppVersion.compare("1.0", "1.0.0"))
        assert(AppVersion.compare("0.2.0-beta", "0.2.1") < 0)
        assertEquals(AppVersion.Update.REQUIRED, AppVersion.check("0.1.0", "0.2.0", "0.3.0"))
        assertEquals(AppVersion.Update.OPTIONAL, AppVersion.check("0.2.0", "0.2.0", "0.3.0"))
        assertEquals(AppVersion.Update.NONE, AppVersion.check("0.3.0", "0.2.0", "0.3.0"))
    }
}
