package com.devcoderama.museapp.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.awaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.devcoderama.museapp.ui.theme.GlassColors

/**
 * Komponen tema kaca (glassmorphism) ala UI OS modern:
 * latar gelap dengan semburat warna lembut + panel semi-transparan
 * berbingkai tipis. Compose tidak punya backdrop-blur bawaan, jadi efek
 * kaca dibuat dari lapisan warna transparan + garis highlight — tetap
 * terlihat seperti kaca di atas latar bersemburat.
 */

/** Latar aplikasi: dasar gelap + tiga semburat radial lembut. */
@Composable
fun GlassBackground(content: @Composable BoxScope.() -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(GlassColors.base)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // Semburat biru di kiri atas, ungu di kanan tengah, teal di bawah.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(GlassColors.glowBlue.copy(alpha = 0.55f), Color.Transparent),
                    center = Offset(w * 0.12f, h * 0.06f),
                    radius = w * 0.75f,
                ),
                radius = w * 0.75f,
                center = Offset(w * 0.12f, h * 0.06f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(GlassColors.glowPurple.copy(alpha = 0.45f), Color.Transparent),
                    center = Offset(w * 0.95f, h * 0.42f),
                    radius = w * 0.6f,
                ),
                radius = w * 0.6f,
                center = Offset(w * 0.95f, h * 0.42f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(GlassColors.glowTeal.copy(alpha = 0.4f), Color.Transparent),
                    center = Offset(w * 0.25f, h * 0.95f),
                    radius = w * 0.7f,
                ),
                radius = w * 0.7f,
                center = Offset(w * 0.25f, h * 0.95f),
            )
        }
        content()
    }
}

/** Modifier panel kaca: isi semi-transparan + bingkai tipis + sudut membulat. */
fun Modifier.glassSurface(corner: Dp = 20.dp, strong: Boolean = false): Modifier =
    this
        .clip(RoundedCornerShape(corner))
        .background(if (strong) GlassColors.surfaceStrong else GlassColors.surface)
        .border(1.dp, GlassColors.border, RoundedCornerShape(corner))

/** Panel kaca sederhana sebagai wadah (dipakai bar atas, kolom input, kartu). */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    corner: Dp = 20.dp,
    strong: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.glassSurface(corner, strong), content = content)
}

/** Skala kecil saat ditekan — animasi modern untuk tombol/FAB.
 *  Hanya MENGAMATI sentuhan (tanpa consume event), jadi klik/ripple
 *  tombol tetap jalan normal. */
@Composable
fun Modifier.pressScale(): Modifier {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "pressScale",
    )
    return this
        .scale(scale)
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    pressed = event.changes.any { it.pressed }
                }
            }
        }
}
