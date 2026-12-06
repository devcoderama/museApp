package com.devcoderama.museapp.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.devcoderama.museapp.data.local.AVATAR_COLORS

/** Avatar lingkaran ala Telegram: huruf awal nama di atas warna deterministik. */
@Composable
fun Avatar(
    label: String,
    colorIndex: Int,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
) {
    val color = Color(AVATAR_COLORS[colorIndex % AVATAR_COLORS.size])
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.trim().firstOrNull()?.uppercase() ?: "M",
            color = Color.White,
            fontSize = (size.value * 0.42f).sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Avatar grup: dua huruf awal anggota pertama, latar biru Telegram. */
@Composable
fun GroupAvatar(
    memberLabels: List<String>,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
) {
    val initials = memberLabels.take(2).mapNotNull { it.trim().firstOrNull()?.uppercase() }.joinToString("")
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(Color(0xFF5288C1)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials.ifBlank { "G" },
            color = Color.White,
            fontSize = (size.value * 0.34f).sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
