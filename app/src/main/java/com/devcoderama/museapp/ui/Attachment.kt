package com.devcoderama.museapp.ui

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File

/** Satu lampiran yang dipilih user untuk dikirim ke Muse (foto/video/file). */
data class Attachment(
    /** Uri konten yang bisa dibaca WebView & penampil gambar (FileProvider cache). */
    val uri: Uri,
    /** "image" | "video" | "file" */
    val type: String,
    val name: String,
)

/** Tebak jenis lampiran dari MIME type-nya. */
fun attachmentTypeOf(mime: String?): String = when {
    mime?.startsWith("image/") == true -> "image"
    mime?.startsWith("video/") == true -> "video"
    else -> "file"
}

/** Nama file dari Uri konten (fallback: nama generik). */
fun displayNameOf(resolver: ContentResolver, uri: Uri): String {
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) return c.getString(idx) ?: "lampiran"
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "lampiran"
}

/**
 * Salin file pilihan user ke cache aplikasi, lalu kembalikan Uri
 * FileProvider-nya. Alasannya dua:
 * 1. Izin baca dari photo picker / file picker bisa hilang setelah aplikasi
 *    ditutup — salinan cache tetap bisa dibuka dari Room di lain waktu.
 * 2. WebView (onShowFileChooser) butuh Uri konten yang bisa dibaca proses
 *    aplikasi sendiri — FileProvider menyediakannya.
 */
fun copyToCache(context: Context, source: Uri, name: String): Attachment {
    val resolver = context.contentResolver
    val mime = resolver.getType(source)
    val type = attachmentTypeOf(mime)
    val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80).ifBlank { "lampiran" }
    val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
    val dest = File(dir, "${System.currentTimeMillis()}_$safeName")
    resolver.openInputStream(source)?.use { input ->
        dest.outputStream().use { output -> input.copyTo(output) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
    return Attachment(uri = uri, type = type, name = safeName)
}
