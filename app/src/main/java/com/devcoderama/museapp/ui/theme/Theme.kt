package com.devcoderama.museapp.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

/**
 * Tema kaca (glass) ala Telegram — GELAP SELALU.
 *
 * Kenapa gelap selalu, bukan ikut sistem? Desain aplikasi ini gelap
 * (Telegram/Nekogram) dan semua warna kaca dihitung untuk background gelap.
 * Sebelumnya tema mengikuti sistem: di HP mode terang, teks Compose gelap
 * tapi background jendela gelap (lihat themes.xml lama) — teks jadi tidak
 * terbaca. Sekarang pasangan background/teks selalu konsisten.
 */
private val GlassDark = darkColorScheme(
    primary = Color(0xFF64B5EF),
    onPrimary = Color(0xFF0E1621),
    primaryContainer = Color(0xFF2B5278),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFF64B5EF),
    background = Color(0xFF0E1621),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF17212B),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF232E3C),
    onSurfaceVariant = Color(0xFFFFFFFF),
    outline = Color(0xFF2B5278),
    error = Color(0xFFEF5350),
)

/** Warna kaca: permukaan semi-transparan + garis tepi putih tipis. */
object GlassColors {
    /** Latar dasar aplikasi (di bawah semua panel kaca). */
    val base = Color(0xFF0E1621)
    /** Panel kaca: putih 7% di atas dasar gelap. */
    val surface = Color(0x12FFFFFF)
    /** Panel kaca yang sedikit lebih tegas (bar atas, kolom input). */
    val surfaceStrong = Color(0x1FFFFFFF)
    /** Bubble pengguna: biru Telegram, sedikit transparan. */
    val bubbleUser = Color(0xE62B5278)
    /** Bubble jawaban Muse: kaca abu-abu. */
    val bubbleMuse = Color(0x1AFFFFFF)
    /** Garis tepi kaca. */
    val border = Color(0x1FFFFFFF)
    /** Garis highlight di tepi atas panel kaca. */
    val highlight = Color(0x30FFFFFF)
    /** Teks sekunder di atas kaca — putih penuh supaya tetap terbaca di latar gelap. */
    val textSecondary = Color(0xFFFFFFFF)
    /** Semburat dekoratif di latar (biru Telegram, ungu, teal). */
    val glowBlue = Color(0xFF2B5278)
    val glowPurple = Color(0xFF4A2B6B)
    val glowTeal = Color(0xFF1B4A5A)
}

@Composable
fun MuseAppTheme(content: @Composable () -> Unit) {
    // Warna konten default = PUTIH.
    //
    // Akar masalah teks/ikon hitam di v0.3.72: Material3 TIDAK memberi warna
    // konten default dari colorScheme — LocalContentColor bawaannya HITAM,
    // dan aplikasi ini tidak memakai Surface tingkat atas yang biasanya
    // menyetelnya. Jadi semua Text/Icon tanpa warna eksplisit (judul bar
    // atas, ikon gerigi/orang, judul Pengaturan, catatan) tampil hitam di
    // atas kaca gelap, padahal teks yang diberi warna eksplisit sudah putih.
    // Dengan provider ini, semua teks & ikon default jadi putih; komponen
    // yang punya warna sendiri (tombol, error merah, badge biru) tetap
    // memakai warnanya masing-masing.
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        androidx.compose.material3.MaterialTheme(
            colorScheme = GlassDark,
            content = content,
        )
    }
}
