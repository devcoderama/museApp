package com.devcoderama.museapp.data.muse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test isUsageDialogText() — penanda dialog Usage di panel Settings
 * web muse.ai. Dialognya berbahasa mengikuti locale web (Inggris, Indonesia,
 * Jepang, Mandarin); kalau kata kuncinya tidak dikenali, readQuotaText()
 * mengembalikan null dan tombol "Token" menampilkan "panel kuota tidak
 * terbaca" walau sesi akunnya valid.
 */
class QuotaDialogTest {

    @Test
    fun englishUsage_isDetected() {
        assertTrue(isUsageDialogText("General\nUsage\nWeekly limit 60%"))
    }

    @Test
    fun indonesianUsage_isDetected() {
        // UI web muse.ai dalam bahasa Indonesia: "Penggunaan", bukan "Usage".
        assertTrue(isUsageDialogText("Umum\nPenggunaan\nBatas mingguan 60%"))
    }

    @Test
    fun chineseUsage_isDetected() {
        assertTrue(isUsageDialogText("通用\n使用量\n每周限制 60%"))
        assertTrue(isUsageDialogText("用量 60%"))
    }

    @Test
    fun otherDialogText_isNotDetected() {
        assertFalse(isUsageDialogText("General\nAppearance\nTheme"))
        assertFalse(isUsageDialogText(""))
    }
}
