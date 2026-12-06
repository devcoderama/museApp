package com.devcoderama.museapp.ui.components

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.devcoderama.museapp.ui.theme.GlassColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Muat bitmap dari Uri di thread IO (tanpa Coil — dependensi itu sudah dicopot). */
@Composable
private fun rememberBitmap(uri: Uri): ImageBitmap? {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    return bitmap
}

/**
 * Tampilan lampiran di dalam bubble chat: foto tampil langsung, video/file
 * tampil sebagai kartu nama file — ketuk untuk dibuka aplikasi lain.
 */
@Composable
fun AttachmentView(uri: String, type: String?, name: String?) {
    val context = LocalContext.current
    val parsed = remember(uri) { runCatching { Uri.parse(uri) }.getOrNull() } ?: return
    Column(modifier = Modifier.fillMaxWidth()) {
        if (type == "image") {
            val bitmap = rememberBitmap(parsed)
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = name ?: "Foto",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { openAttachment(context, parsed, "image/*") },
                )
            } else {
                AttachmentChip(type = "image", name = name ?: "Foto", onClick = { openAttachment(context, parsed, "image/*") })
            }
        } else {
            AttachmentChip(
                type = type ?: "file",
                name = name ?: "Lampiran",
                onClick = {
                    openAttachment(
                        context, parsed,
                        if (type == "video") "video/*" else "*/*",
                    )
                },
            )
        }
    }
}

@Composable
private fun AttachmentChip(type: String, name: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (type == "video") Icons.Default.PlayCircle else Icons.Default.Description,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
        )
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            color = GlassColors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

private fun openAttachment(context: android.content.Context, uri: Uri, mime: String) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Buka lampiran")) }
}
