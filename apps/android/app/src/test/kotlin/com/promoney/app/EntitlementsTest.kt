package com.promoney.app

import com.promoney.app.data.Entitlements
import com.promoney.app.data.FeatureGate
import com.promoney.app.data.remote.AppJson
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementsTest {
    private fun parse(json: String) = Entitlements.parse(AppJson.parseToJsonElement(json) as JsonObject)

    @Test fun parsesThePlanFeaturesConfigAndAnnouncements() {
        val s = parse("""
            {"plan":{"code":"pro","name":"Pro","status":"active","expires_at":"2027-12-31T18:59:59+00:00","assigned":true},
             "features":{"budgets":true,"family":false},
             "config":{"maintenance_mode":true,"maintenance_message":"Back at 5","signups_open":false,"support_email":"help@example.com"},
             "blocked":false,
             "announcements":[{"id":"a1","title":"Hi","body":"New","level":"info","starts_at":"2026-12-01T00:00:00Z","read":false},
                              {"id":"a2","title":"Old","body":"","level":"warning","starts_at":"2026-11-01T00:00:00Z","read":true}]}
        """.trimIndent())
        assertEquals("Pro", s.plan?.name)
        assertEquals("2027-12-31T18:59:59+00:00", s.plan?.expiresAt)
        assertTrue(s.enabled("budgets"))
        assertFalse(s.enabled("family"))
        assertTrue("unknown features stay on", s.enabled("something_new"))
        assertTrue(s.maintenance)
        assertEquals("Back at 5", s.maintenanceMessage)
        assertFalse(s.signupsOpen)
        assertEquals(listOf("a1"), s.unread.map { it.id })
    }

    @Test fun nothingKnownMeansEverythingIsAllowed() {
        val s = Entitlements.State()
        assertTrue(s.canOpen("budgets"))
        assertTrue(s.canOpen("export"))
        assertFalse(s.maintenance)
        assertTrue(s.signupsOpen)
        val partial = parse("""{"plan":null}""")
        assertTrue(partial.canOpen("family"))
        assertFalse(partial.blocked)
    }

    @Test fun routesMapToTheirFeature() {
        assertEquals("budgets", FeatureGate.featureFor("budgets"))
        assertEquals("budgets", FeatureGate.featureFor("budget/{id}"))
        assertEquals("budgets", FeatureGate.featureFor("promoney://budgets/abc"))
        assertEquals("credit_cards", FeatureGate.featureFor("card/1/statement/2"))
        assertEquals("emi", FeatureGate.featureFor("emi/new/1"))
        assertEquals("goals", FeatureGate.featureFor("savings/new"))
        assertEquals("receipt_scan", FeatureGate.featureFor("scan"))
        assertNull(FeatureGate.featureFor("home"))
        assertNull(FeatureGate.featureFor("txn/new?kind=expense"))
        assertNull(FeatureGate.featureFor("settings"))
    }

    @Test fun lockedScreensAndExport() {
        val s = parse("""{"features":{"family":false,"export_pdf":false,"export_excel":false,"export_csv":true}}""")
        assertFalse(s.canOpen("family"))
        assertTrue(s.canOpen("export"))
        assertTrue(s.canOpen("home"))
        val none = parse("""{"features":{"export_pdf":false,"export_excel":false,"export_csv":false}}""")
        assertFalse(none.canOpen("export"))
        assertEquals("export_excel", FeatureGate.exportKey("xlsx"))
        assertEquals("Family sharing is not available on your plan.", FeatureGate.lockedMessage("family"))
    }
}
