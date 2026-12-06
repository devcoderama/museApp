package com.devcoderama.museapp.ui

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale
import java.util.UUID

/** Satu lampiran yang dipilih user untuk dikirim ke Muse (foto/video/file). */
data class Attachment(
    /** Uri konten yang bisa dibaca WebView & penampil gambar (FileProvider cache). */
    val uri: Uri,
    /** "image" | "video" | "file" */
    val type: String,
    val name: String,
)

/** Ukuran lampiran maksimum yang diterima (P1-2): 50 MB. */
const val MAX_ATTACHMENT_BYTES: Long = 50L * 1024 * 1024

/** Total maksimum isi cache lampiran (P1-2): 500 MB. */
const val MAX_ATTACHMENT_CACHE_BYTES: Long = 500L * 1024 * 1024

/** Umur maksimum file di cache lampiran (P1-2): 7 hari. */
const val MAX_ATTACHMENT_CACHE_AGE_MS: Long = 7L * 24 * 60 * 60 * 1000

/** Error lampiran yang pesannya aman ditampilkan langsung ke user. */
class AttachmentException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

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

/** Ukuran yang dilaporkan provider untuk [uri], atau null kalau tidak dilaporkan. */
private fun reportedSizeOf(resolver: ContentResolver, uri: Uri): Long? {
    return runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@runCatching null
            val idx = c.getColumnIndex(OpenableColumns.SIZE)
            if (idx < 0 || c.isNull(idx)) null else c.getLong(idx).takeIf { it >= 0 }
        }
    }.getOrNull()
}

private fun formatMb(bytes: Long): String =
    String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))

/**
 * Salin file pilihan user ke cache aplikasi, lalu kembalikan Uri
 * FileProvider-nya. Alasannya dua:
 * 1. Izin baca dari photo picker / file picker bisa hilang setelah aplikasi
 *    ditutup — salinan cache tetap bisa dibuka dari Room di lain waktu.
 * 2. WebView (onShowFileChooser) butuh Uri konten yang bisa dibaca proses
 *    aplikasi sendiri — FileProvider menyediakannya.
 *
 * Batas & keamanan (P1-2):
 * - File di atas [MAX_ATTACHMENT_BYTES] (50 MB) ditolak dengan
 *   [AttachmentException] SEBELUM disalin — dicek dari ukuran yang
 *   dilaporkan provider, dan dihitung ulang saat menyalin (provider boleh
 *   tidak melaporkan ukuran). Jadi file 100 MB tidak pernah memenuhi
 *   memori / disk dengan salinan penuh.
 * - Kalau `openInputStream` null, penyalinan gagal, atau hasil salinannya
 *   kosong (0 byte), file tujuan dihapus dan dilempar [AttachmentException]
 *   — tidak pernah dikembalikan `Attachment` dengan file kosong.
 * - Nama file tujuan selalu diawali UUID acak, jadi dua file dengan nama
 *   sama (atau dipilih di milidetik yang sama) tidak pernah menimpa satu
 *   sama lain. Nama tampilan ([Attachment.name]) tetap nama asli yang
 *   sudah disanitasi.
 */
fun copyToCache(context: Context, source: Uri, name: String): Attachment {
    val resolver = context.contentResolver
    val mime = resolver.getType(source)
    val type = attachmentTypeOf(mime)
    val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80)
        .trim('.').ifBlank { "lampiran" }
    // Tolak file besar sebelum menyalin apa pun (kalau ukurannya dilaporkan).
    val reportedSize = reportedSizeOf(resolver, source)
    if (reportedSize != null && reportedSize > MAX_ATTACHMENT_BYTES) {
        throw AttachmentException(
            "File terlalu besar (${formatMb(reportedSize)} MB). " +
                "Maksimal ${formatMb(MAX_ATTACHMENT_BYTES)} MB — pilih file yang lebih kecil."
        )
    }
    val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
    val dest = File(dir, "${UUID.randomUUID()}_$safeName")
    try {
        val input = resolver.openInputStream(source)
            ?: throw AttachmentException("Tidak bisa membaca file yang dipilih. Coba pilih ulang.")
        input.use { inputStream ->
            dest.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var copied = 0L
                while (true) {
                    val read = inputStream.read(buffer)
                    if (read < 0) break
                    copied += read
                    if (copied > MAX_ATTACHMENT_BYTES) {
                        throw AttachmentException(
                            "File terlalu besar (lebih dari ${formatMb(MAX_ATTACHMENT_BYTES)} MB). " +
                                "Maksimal ${formatMb(MAX_ATTACHMENT_BYTES)} MB — pilih file yang lebih kecil."
                        )
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
    } catch (e: AttachmentException) {
        dest.delete()
        throw e
    } catch (e: Exception) {
        dest.delete()
        throw AttachmentException("Gagal menyalin file yang dipilih. Coba pilih ulang.", e)
    }
    if (!dest.exists() || dest.length() == 0L) {
        dest.delete()
        throw AttachmentException("File yang dipilih kosong. Pilih file yang berisi data.")
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
    return Attachment(uri = uri, type = type, name = safeName)
}

/**
 * Bersihkan cache lampiran (P1-2, best effort — tidak pernah melempar).
 * Dipanggil saat aplikasi start (lihat MuseApp.onCreate).
 * - Hapus file yang lebih dari [MAX_ATTACHMENT_CACHE_AGE_MS] (7 hari).
 * - Kalau total ukuran masih di atas [MAX_ATTACHMENT_CACHE_BYTES] (500 MB),
 *   hapus file terlama dulu sampai totalnya di bawah batas.
 * Jadi cache tidak menumpuk tanpa batas walau user sering mengirim lampiran.
 */
fun cleanupAttachmentCache(context: Context) {
    runCatching {
        val dir = File(context.cacheDir, "attachments")
        if (!dir.isDirectory) return
        val now = System.currentTimeMillis()
        dir.listFiles().orEmpty().forEach { file ->
            if (now - file.lastModified() > MAX_ATTACHMENT_CACHE_AGE_MS) {
                runCatching { file.delete() }
            }
        }
        val remaining = dir.listFiles().orEmpty().sortedBy { it.lastModified() }
        var total = remaining.sumOf { it.length() }
        for (file in remaining) {
            if (total <= MAX_ATTACHMENT_CACHE_BYTES) break
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) total -= size
        }
    }.onFailure { Log.w("Attachment", "Gagal membersihkan cache lampiran", it) }
}
