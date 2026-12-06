package com.devcoderama.museapp.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test parseQuotaText() — port muse2api/engine.py _parse_quota().
 * Perilaku yang diuji adalah yang ada di HEAD saat ini (P1-8): teks panel
 * Settings (General -> Usage) dipotong di antara baris "Usage" dan
 * "Language", persentase mingguan dicari sebelum "Additional tokens",
 * sisa token tambahan diambil dari "(...)".
 */
class ParseQuotaTextTest {

    @Test
    fun emptyText_returnsEmptyQuota() {
        val quota = parseQuotaText("")
        assertEquals(AccountQuota(), quota)
        assertNull(quota.weeklyUsedPct)
        assertNull(quota.extraTokensLeft)
        assertNull(quota.weeklyReset)
        assertNull(quota.plan)
    }

    @Test
    fun blankText_returnsEmptyQuota() {
        assertEquals(AccountQuota(), parseQuotaText("   \n  \n"))
    }

    @Test
    fun fullPanel_parsesAllFields() {
        val text = """
            Free plan
            Weekly limit resets on Sep 30
            1% used
            Additional tokens
            Never expires
            0% used (2B tokens left)
        """.trimIndent()
        val quota = parseQuotaText(text)
        assertEquals(1.0, quota.weeklyUsedPct)
        assertEquals("2B tokens left", quota.extraTokensLeft)
        assertEquals("Sep 30", quota.weeklyReset)
        assertEquals("Free plan", quota.plan)
    }

    @Test
    fun usageAndLanguageMarkers_sliceThePanel() {
        val text = """
            Settings
            Usage
            Free plan
            5% used
            Language
            English
        """.trimIndent()
        val quota = parseQuotaText(text)
        assertEquals(5.0, quota.weeklyUsedPct)
        assertEquals("Free plan", quota.plan)
        // Teks di luar panel (Settings / Language / English) tidak ikut.
        assertTrue(!quota.raw.contains("Settings"))
        assertTrue(!quota.raw.contains("English"))
    }

    @Test
    fun chineseUsageMarker_sliceThePanel() {
        val quota = parseQuotaText("用量\n10% used")
        assertEquals(10.0, quota.weeklyUsedPct)
    }

    @Test
    fun textWithoutPercentage_returnsQuotaWithRawOnly() {
        val quota = parseQuotaText("Free plan\nWeekly limit resets on Sep 30")
        assertNull(quota.weeklyUsedPct)
        assertNull(quota.extraTokensLeft)
        assertEquals("Sep 30", quota.weeklyReset)
        assertTrue(quota.raw.contains("Free plan"))
    }

    @Test
    fun percentageWithoutUsedWord_isNotCounted() {
        // "42%" tanpa kata "used" bukan persentase pemakaian yang valid.
        val quota = parseQuotaText("Some text\n42%\nMore text")
        assertNull(quota.weeklyUsedPct)
        assertNull(quota.extraTokensLeft)
    }

    @Test
    fun decimalPercentage_isParsed() {
        val quota = parseQuotaText("12.5% used")
        assertEquals(12.5, quota.weeklyUsedPct)
    }

    @Test
    fun percentageOver100_isRejected() {
        val quota = parseQuotaText("150% used")
        assertNull(quota.weeklyUsedPct)
    }

    @Test
    fun extraTokensOnly_withoutWeeklyPercentage() {
        val text = """
            Additional tokens
            Never expires
            0% used (500 tokens left)
        """.trimIndent()
        val quota = parseQuotaText(text)
        assertNull(quota.weeklyUsedPct)
        assertEquals("500 tokens left", quota.extraTokensLeft)
    }

    @Test
    fun weeklyPercentageBeforeAdditionalTokens_only() {
        // Persentase sesudah "Additional tokens" adalah kuota tambahan,
        // bukan pemakaian mingguan.
        val text = "1% used\nAdditional tokens\n0% used (2B tokens left)"
        val quota = parseQuotaText(text)
        assertEquals(1.0, quota.weeklyUsedPct)
        assertEquals("2B tokens left", quota.extraTokensLeft)
    }
}
