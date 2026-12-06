@file:OptIn(ExperimentalFoundationApi::class)

package com.devcoderama.museapp.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.devcoderama.museapp.data.local.parseCookieText
import com.devcoderama.museapp.data.muse.clearMuseAiCookies
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.components.GlassBackground
import com.devcoderama.museapp.ui.components.GlassPanel
import com.devcoderama.museapp.ui.i18n.S

/**
 * Layar login muse.ai LAYAR PENUH (bukan kotak kecil di dalam panel).
 *
 * Kenapa layar penuh? Di v0.3.74 login masih di kotak WebView 420dp di dalam
 * panel tambah akun: (1) indikator muat yang di-overlay di atas WebView
 * tertutup oleh WebView itu sendiri (View native selalu digambar di atas
 * konten Compose yang tumpang-tindih dengannya), jadi user hanya melihat
 * kotak hitam tanpa umpan balik; (2) halaman muse.ai yang tinggi susah
 * dijangkau di kotak kecil; (3) error muat tidak dilaporkan sama sekali.
 * Di layar ini: progress bar ada DI ATAS WebView (bukan overlay), WebView
 * mengisi sisa layar, dan error ditampilkan sebagai teks.
 *
 * Alur (sama seperti ekstensi cookie muse2api): user login seperti biasa
 * di halaman muse.ai; begitu cookie hatch_sess terdeteksi di CookieManager,
 * akun langsung disimpan terenkripsi di HP dan layar ini menutup sendiri.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginWebViewScreen(
    label: String,
    vm: AccountsViewModel,
    onDone: () -> Unit,
) {
    val s = S
    var progress by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf(s["add_webview_status"]) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var extracted by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    // P0-6: WebView baru dibuat HANYA setelah cookie muse.ai lama
    // dibersihkan sekali. LaunchedEffect(Unit) jalan sekali per kunjungan
    // ke layar ini (login akun baru), BUKAN tiap kali factory AndroidView
    // dipanggil — dulu removeAllCookies() ada di dalam factory, jadi
    // setiap pembuatan ulang WebView menghapus SEMUA cookie semua domain,
    // termasuk sesi yang baru saja login.
    var loginReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        clearMuseAiCookies()
        loginReady = true
    }

    fun tryExtractCookies() {
        if (extracted) return
        // CookieManager (native) mengembalikan cookie HttpOnly juga,
        // tidak seperti document.cookie di JS.
        val raw = CookieManager.getInstance().getCookie("https://muse.ai").orEmpty()
        if (raw.contains("hatch_sess=")) {
            extracted = true
            status = "Login terdeteksi, menyimpan akun secara lokal…"
            vm.addFromCookies(
                label.ifBlank { "muse-${System.currentTimeMillis() % 10000}" },
                parseCookieText(raw),
            ) { ok ->
                if (ok) onDone()
                else status = "Impor gagal — cek pesan di halaman Akun."
            }
        }
    }

    GlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            GlassPanel(
                corner = 0.dp,
                strong = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDone) {
                        Icon(Icons.Default.ArrowBack, contentDescription = s["back"])
                    }
                    Text(
                        s["login_title"],
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { webViewRef?.reload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = s["add_webview_reload"])
                    }
                }
            }
            // Progress bar sebagai elemen sendiri DI ATAS WebView (bukan
            // overlay di atasnya) supaya selalu terlihat.
            if (loading) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // P0-6: WebView baru dibuat setelah cookie muse.ai lama
            // dibersihkan (loginReady). Selama menunggu, progress bar di
            // atas sudah tampil karena loading=true.
            if (loginReady) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.setSupportMultipleWindows(true)
                        // User-Agent Chrome Android biasa (tanpa penanda
                        // WebView): supaya muse.ai menampilkan halaman
                        // login normal, bukan interstitial "buka di
                        // aplikasi" yang malah melempar ke aplikasi
                        // Muse yang sudah terinstal.
                        settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        // P0-6: JANGAN hapus cookie di sini. Cookie muse.ai
                        // sudah dibersihkan sekali di LaunchedEffect di
                        // atas, sebelum WebView dibuat — dan hanya cookie
                        // muse.ai, bukan removeAllCookies() untuk semua
                        // domain.
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) {
                                progress = newProgress
                                loading = newProgress < 100
                            }

                            // Link yang membuka tab baru (target=_blank,
                            // mis. alur login) dimuat di WebView utama
                            // ini, bukan tab/aplikasi lain.
                            override fun onCreateWindow(
                                view: WebView,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message,
                            ): Boolean {
                                val popup = WebView(view.context)
                                popup.webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        v: WebView,
                                        request: WebResourceRequest,
                                    ): Boolean {
                                        view.loadUrl(request.url.toString())
                                        return true
                                    }
                                }
                                (resultMsg.obj as WebView.WebViewTransport).webView = popup
                                resultMsg.sendToTarget()
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            // Semua navigasi http(s) tetap di WebView ini.
                            // Link intent:// atau skema aplikasi (muse://,
                            // market://) yang biasanya membuka aplikasi
                            // Muse terinstal DITELAN: kalau ada fallback
                            // https-nya, fallback itu yang dimuat di WebView.
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val url = request.url.toString()
                                if (url.startsWith("http://") || url.startsWith("https://")) {
                                    return false
                                }
                                if (url.startsWith("intent://")) {
                                    val marker = "S.browser_fallback_url="
                                    val start = url.indexOf(marker)
                                    if (start >= 0) {
                                        val end = url.indexOf(';', start + marker.length)
                                        val encoded = if (end >= 0) {
                                            url.substring(start + marker.length, end)
                                        } else {
                                            url.substring(start + marker.length)
                                        }
                                        val fallback = runCatching {
                                            java.net.URLDecoder.decode(encoded, "UTF-8")
                                        }.getOrNull()
                                        if (fallback != null && (fallback.startsWith("http://") || fallback.startsWith("https://"))) {
                                            view.loadUrl(fallback)
                                        }
                                    }
                                    return true
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                loading = true
                                loadError = null
                            }

                            override fun onPageCommitVisible(view: WebView, url: String) {
                                tryExtractCookies()
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                loading = false
                                tryExtractCookies()
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: WebResourceError,
                            ) {
                                if (request.isForMainFrame) {
                                    loading = false
                                    loadError = s["login_failed"]
                                }
                            }
                        }
                        webViewRef = this
                        // Buka /thread/new, bukan landing page muse.ai:
                        // halaman chat langsung mengarahkan ke form login
                        // bila belum login, jadi user tidak terjebak di
                        // landing page yang tombol loginnya baru muncul
                        // setelah JS selesai dimuat (di koneksi lambat
                        // landing itu hanya menampilkan "Pelajari
                        // selengkapnya" berlama-lama).
                        loadUrl("https://muse.ai/thread/new")
                    }
                },
                onRelease = { webView ->
                    webViewRef = null
                    webView.destroy()
                },
                )
            }
            Text(
                loadError ?: status,
                style = MaterialTheme.typography.bodyMedium,
                color = if (loadError != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}
