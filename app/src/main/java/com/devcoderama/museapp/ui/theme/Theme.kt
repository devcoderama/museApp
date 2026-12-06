package com.devcoderama.museapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Tema ala Telegram (Nekogram di screenshot user): gelap sebagai default,
 * biru Telegram sebagai aksen. Bubble pesan pengguna = biru, jawaban Muse =
 * abu-abu permukaan — sama seperti bubble di ChatScreen.
 */
private val TelegramDark = darkColorScheme(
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
    onSurfaceVariant = Color(0xFF7F91A4),
    outline = Color(0xFF2B5278),
    error = Color(0xFFEF5350),
)

private val TelegramLight = lightColorScheme(
    primary = Color(0xFF5288C1),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E8F7),
    onPrimaryContainer = Color(0xFF0E1621),
    secondary = Color(0xFF5288C1),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0E1621),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0E1621),
    surfaceVariant = Color(0xFFE7E0EC),
    onSurfaceVariant = Color(0xFF6B7A8A),
    outline = Color(0xFFB0BEC5),
    error = Color(0xFFB3261E),
)

@Composable
fun MuseAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    androidx.compose.material3.MaterialTheme(
        colorScheme = if (darkTheme) TelegramDark else TelegramLight,
        content = content,
    )
}
