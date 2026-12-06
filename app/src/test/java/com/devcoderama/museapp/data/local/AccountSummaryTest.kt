package com.devcoderama.museapp.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test AccountQuota.summary() dan LocalMuseAccount.listSubtitle()
 * dalam bahasa Indonesia ("id", default) dan Inggris ("en").
 *
 * listSubtitle memformat tanggal kedaluwarsa dengan Locale default HP,
 * jadi test ini hanya menegaskan potongan yang stabil (label, sisa token,
 * penanda "Exp" / kedaluwarsa) — bukan string tanggal persisnya, yang
 * bergantung pada timezone dan locale perangkat.
 */
class AccountSummaryTest {

    @Test
    fun quotaSummary_id_fullFields() {
        val quota = AccountQuota(
            weeklyUsedPct = 1.0,
            extraTokensLeft = "2B tokens left",
            weeklyReset = "Sep 30",
        )
        assertEquals("Sisa token: 99% + 2B tokens left • Reset Sep 30", quota.summary("id"))
        assertEquals("Sisa token: 99% + 2B tokens left • Reset Sep 30", quota.summary)
    }

    @Test
    fun quotaSummary_en_fullFields() {
        val quota = AccountQuota(
            weeklyUsedPct = 1.0,
            extraTokensLeft = "2B tokens left",
            weeklyReset = "Sep 30",
        )
        assertEquals("Tokens left: 99% + 2B tokens left • Reset Sep 30", quota.summary("en"))
    }

    @Test
    fun quotaSummary_withoutQuota_showsDash() {
        assertEquals("Sisa token: —", AccountQuota().summary("id"))
        assertEquals("Tokens left: —", AccountQuota().summary("en"))
    }

    @Test
    fun quotaSummary_fractionalPercentage_keepsDecimal() {
        assertEquals("Sisa token: 87.5%", AccountQuota(weeklyUsedPct = 12.5).summary("id"))
    }

    @Test
    fun quotaSummary_fullyUsed_showsZeroLeft() {
        assertEquals("Sisa token: 0%", AccountQuota(weeklyUsedPct = 100.0).summary("id"))
    }

    @Test
    fun quotaSummary_unused_showsFull() {
        assertEquals("Sisa token: 100%", AccountQuota(weeklyUsedPct = 0.0).summary("id"))
    }

    @Test
    fun quotaSummary_withoutResetAndExtra_omitsThem() {
        assertEquals("Sisa token: 75%", AccountQuota(weeklyUsedPct = 25.0).summary("id"))
    }

    @Test
    fun quotaSummary_unknownLanguage_fallsBackToIndonesian() {
        assertEquals("Sisa token: 75%", AccountQuota(weeklyUsedPct = 25.0).summary("fr"))
    }

    private fun accountWith(
        quota: AccountQuota?,
        expiresSeconds: Long,
    ) = LocalMuseAccount(
        label = "Akun Test",
        expires = mapOf("hatch_vml" to expiresSeconds),
        quota = quota,
    )

    @Test
    fun listSubtitle_id_withQuotaAndFutureExpiry() {
        val future = System.currentTimeMillis() / 1000 + 86_400
        val subtitle = accountWith(AccountQuota(weeklyUsedPct = 1.0), future).listSubtitle("id")
        assertTrue(subtitle.startsWith("Sisa token: 99% • Exp "))
        assertFalse(subtitle.contains("KEDALUWARSA"))
    }

    @Test
    fun listSubtitle_en_withQuotaAndFutureExpiry() {
        val future = System.currentTimeMillis() / 1000 + 86_400
        val subtitle = accountWith(AccountQuota(weeklyUsedPct = 1.0), future).listSubtitle("en")
        assertTrue(subtitle.startsWith("Tokens left: 99% • Exp "))
        assertFalse(subtitle.contains("EXPIRED"))
    }

    @Test
    fun listSubtitle_withoutQuota_showsDash() {
        val future = System.currentTimeMillis() / 1000 + 86_400
        assertTrue(accountWith(null, future).listSubtitle("id").startsWith("Sisa token: — • Exp "))
        assertTrue(accountWith(null, future).listSubtitle("en").startsWith("Tokens left: — • Exp "))
    }

    @Test
    fun listSubtitle_expiredAccount_marksExpired_id() {
        val subtitle = accountWith(AccountQuota(weeklyUsedPct = 1.0), 1L).listSubtitle("id")
        assertTrue(subtitle.contains(" — KEDALUWARSA"))
    }

    @Test
    fun listSubtitle_expiredAccount_marksExpired_en() {
        val subtitle = accountWith(AccountQuota(weeklyUsedPct = 1.0), 1L).listSubtitle("en")
        assertTrue(subtitle.contains(" — EXPIRED"))
    }

    @Test
    fun listSubtitle_defaultProperty_isIndonesian() {
        val future = System.currentTimeMillis() / 1000 + 86_400
        val account = accountWith(AccountQuota(weeklyUsedPct = 1.0), future)
        assertEquals(account.listSubtitle("id"), account.listSubtitle)
    }

    // P2-2: kedaluwarsa harus lengkap "dd MMM yyyy HH:mm" (tanggal + tahun
    // + jam) — dulu subtitle memakai "dd MMM HH:mm" (tanpa tahun) dan sudut
    // baris akun hanya "HH:mm". Format bulan mengikuti Locale perangkat,
    // jadi test menegaskan pola angka + tahun 4 digit, bukan nama bulan.
    @Test
    fun expiryText_containsFullDateAndTimeWithYear() {
        val future = System.currentTimeMillis() / 1000 + 86_400
        val text = accountWith(AccountQuota(weeklyUsedPct = 1.0), future).expiryText
        assertTrue(text.matches(Regex("""\d{2} \S+ \d{4} \d{2}:\d{2}""")))
    }

    @Test
    fun listSubtitle_expiryMatchesExpiryText() {
        val future = System.currentTimeMillis() / 1000 + 86_400
        val account = accountWith(AccountQuota(weeklyUsedPct = 1.0), future)
        assertTrue(account.listSubtitle("id").contains("Exp ${account.expiryText}"))
    }
}
