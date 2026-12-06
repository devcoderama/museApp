package com.devcoderama.museapp.data.muse

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Hapus HANYA cookie muse.ai (P0-6). Dipakai bersama oleh MuseWebEngine
 * (ganti akun) dan LoginWebViewScreen (login akun baru), supaya cookie /
 * sesi domain lain di aplikasi tidak ikut terhapus.
 *
 * CookieManager tidak punya API "hapus cookie satu host saja", jadi tiap
 * nama cookie yang terlihat di https://muse.ai di-expire satu per satu
 * (nilai kosong + Expires masa lalu + Max-Age=0), sekali sebagai cookie
 * host-only dan sekali sebagai cookie Domain=.muse.ai — supaya varian
 * keduanya terhapus. Nama sesi yang dikenal (hatch_sess, hatch_vml)
 * selalu di-expire juga, walau getCookie() tidak mengembalikannya.
 * Tidak pernah memanggil removeAllCookies().
 *
 * P2-6: dipindah dari MuseWebEngine.kt ke file sendiri tanpa perubahan
 * logika — package dan nama fungsi sama, pemanggil tidak berubah.
 */
suspend fun clearMuseAiCookies() {
    withContext(Dispatchers.Main) {
        val manager = CookieManager.getInstance()
        val raw = manager.getCookie("https://muse.ai").orEmpty()
        val parsedNames = raw.split(';').mapNotNull { part ->
            val p = part.trim()
            if ("=" !in p) null else p.substringBefore("=").trim()
        }.filter { it.isNotEmpty() }
        // Nama sesi yang dikenal selalu di-expire, walau tidak terlihat
        // di getCookie() saat ini (mis. sudah kedaluwarsa parsial).
        val names = (parsedNames + listOf("hatch_sess", "hatch_vml")).distinct()
        for (name in names) {
            val expired = "Thu, 01 Jan 1970 00:00:00 GMT"
            val variants = listOf(
                "$name=; Path=/; Expires=$expired; Max-Age=0",
                "$name=; Domain=.muse.ai; Path=/; Secure; Expires=$expired; Max-Age=0",
            )
            for (cookie in variants) {
                // Callback setCookie() umumnya langsung terpanggil, TAPI
                // ada perangkat/WebView yang callback-nya tidak pernah
                // datang sebelum ada WebView yang dibuat — dan di layar
                // login, fungsi ini dipanggil SEBELUM WebView dibuat
                // (loginReady menunggu fungsi ini selesai). Tanpa batas
                // waktu, layar login bisa menggantung selamanya di halaman
                // kosong. Batasi tiap setCookie 1,5 detik: kalau callback
                // tidak datang, lanjut saja — penghapusan cookie tetap
                // berjalan di latar belakang (setCookie tidak bisa
                // dibatalkan) dan flush() di bawah tetap dipanggil.
                withTimeoutOrNull(1_500) {
                    suspendCancellableCoroutine<Unit> { cont ->
                        cont.invokeOnCancellation { /* setCookie tak bisa dibatalkan; abaikan callback-nya */ }
                        manager.setCookie("https://muse.ai", cookie) { _ ->
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                }
            }
        }
        manager.flush()
    }
}
