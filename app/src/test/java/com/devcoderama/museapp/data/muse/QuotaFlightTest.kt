package com.devcoderama.museapp.data.muse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Tes parser respons Flight Server Action kuota (MuseQuotaApi).
 * Sampel = respons asli dari DevTools 2026-12-07 (tanpa cookie):
 * FREE / Muse Free, 81% used, reset Dec 8, topup 0% used (1B tokens left).
 */
class QuotaFlightTest {

    private val sampleFlight = """
        0:{"a":"$@1","q":"","i":false}
        1:{"success":true,"subscription":{"subscriptionType":"FREE","tier":{"tierId":"hatch_free","name":"Muse Free","tierCode":"HATCH_FREE","isPaid":false,"rank":0},"usage":{"state":"METERED","percentUsed":81,"resetsAt":1796711401,"quotaStatus":"SUFFICIENT"},"statusSubtitle":"Weekly limit resets on Dec 8","usageRowLabel":"Free plan","usageRowValueLabel":"81% used","usageRowFooter":null,"billingSubtitle":null,"topupBalance":40000000,"topupTotal":40000000,"topupRowLabel":"Additional tokens","topupRowValueLabel":"0% used (1B tokens left)","topupEligible":true,"isEligibleToPurchase":null,"entryPointCtaLabel":"Upgrade","managementActions":{"primaryCta":null,"managementRows":[]},"complimentaryRedeemPage":null,"complimentaryOffer":null,"agreement":null}}
    """.trimIndent()

    @Test
    fun sampleFlight_parsesAllFields() {
        val quota = parseQuotaFlight(sampleFlight)
        assertEquals(81.0, quota?.weeklyUsedPct)
        assertEquals("Dec 8", quota?.weeklyReset)
        assertEquals("Free plan", quota?.plan)
        assertEquals("1B tokens left", quota?.extraTokensLeft)
    }

    @Test
    fun noSubscriptionLine_returnsNull() {
        val quota = parseQuotaFlight("""0:{"a":"$@1","q":"","i":false}""")
        assertNull(quota)
    }

    @Test
    fun emptyBody_returnsNull() {
        assertNull(parseQuotaFlight(""))
        assertNull(parseQuotaFlight("   \n  "))
    }

    @Test
    fun malformedJsonLine_skipped() {
        // Baris 1 rusak, baris 2 valid — parser harus tetap menemukan kuota.
        val body = "1:{{{bukan json\n" +
            "2:{\"success\":true,\"subscription\":{\"usage\":{\"percentUsed\":12,\"resetsAt\":1796711401},\"statusSubtitle\":\"Weekly limit resets on Dec 8\",\"usageRowLabel\":\"Free plan\",\"topupRowValueLabel\":\"0% used (2B tokens left)\"}}"
        val quota = parseQuotaFlight(body)
        assertEquals(12.0, quota?.weeklyUsedPct)
        assertEquals("2B tokens left", quota?.extraTokensLeft)
    }

    @Test
    fun missingStatusSubtitle_usesResetsAt() {
        // resetsAt 1796711401 = 2026-12-08 06:30 UTC -> "Dec 8".
        val body = "1:{\"success\":true,\"subscription\":{\"usage\":{\"percentUsed\":50,\"resetsAt\":1796711401},\"usageRowLabel\":\"Free plan\",\"topupRowValueLabel\":\"0% used (1B tokens left)\"}}"
        val quota = parseQuotaFlight(body)
        assertEquals(50.0, quota?.weeklyUsedPct)
        assertEquals("Dec 8", quota?.weeklyReset)
    }

    @Test
    fun missingPercentUsed_stillParsesTopup() {
        val body = "1:{\"success\":true,\"subscription\":{\"usage\":{\"state\":\"METERED\"},\"usageRowLabel\":\"Free plan\",\"topupRowValueLabel\":\"0% used (1B tokens left)\"}}"
        val quota = parseQuotaFlight(body)
        assertNull(quota?.weeklyUsedPct)
        assertEquals("1B tokens left", quota?.extraTokensLeft)
    }
}
