@file:OptIn(ExperimentalFoundationApi::class)

package com.devcoderama.museapp.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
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
 *
 * P1-6: link target=_blank / window.open() dimuat di WebView utama ini
 * (injeksi JS di onPageFinished), tanpa WebView popup — popup dulu bocor
 * karena dibuat di onCreateWindow() tapi tidak pernah di-destroy().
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

    // P1-6: link target=_blank / window.open() diarahkan ke WebView utama
    // yang sama TANPA membuat WebView popup kedua. Dulu onCreateWindow()
    // membuat `WebView(view.context)` yang tidak pernah dipasang ke
    // hierarchy dan tidak pernah di-destroy() — tiap klik link login yang
    // membuka tab baru menyisakan satu WebView + renderer yang bocor.
    // Injeksi ini (idempotent, dijaga flag di window): ubah semua
    // <a target="_blank"> yang ada maupun yang ditambahkan belakangan
    // (MutationObserver, halaman muse.ai adalah SPA React) menjadi
    // target="_self", dan override window.open() supaya memuat URL di
    // window yang sama. Navigasi hasil akhirnya tetap lewat
    // shouldOverrideUrlLoading di bawah (hanya http(s) yang diteruskan,
    // intent:// / skema aplikasi tetap ditelan), jadi cookie/sesi tetap
    // terbawa karena CookieManager-nya sama dan tidak ada WebView lain.
    fun injectBlankTargetFix(view: WebView) {
        view.evaluateJavascript(
            """
            (function() {
              try {
                if (window.__museAppBlankFixed) return;
                window.__museAppBlankFixed = true;
                function fixLinks(root) {
                  var links = root.querySelectorAll('a[target="_blank"]');
                  for (var i = 0; i < links.length; i++) { links[i].target = '_self'; }
                }
                function fixNode(node) {
                  if (node.tagName === 'A') {
                    if (node.target === '_blank') node.target = '_self';
                    return;
                  }
                  if (node.querySelectorAll) fixLinks(node);
                }
                fixLinks(document);
                if (window.MutationObserver) {
                  new MutationObserver(function(mutations) {
                    for (var m = 0; m < mutations.length; m++) {
                      var nodes = mutations[m].addedNodes;
                      for (var n = 0; n < nodes.length; n++) {
                        var node = nodes[n];
                        if (node.nodeType !== 1) continue;
                        fixNode(node);
                      }
                    }
                  }).observe(document.documentElement, { childList: true, subtree: true });
                }
                window.open = function(url) {
                  if (url) { window.location.href = url; }
                  return null;
                };
              } catch (e) {}
            })();
            """.trimIndent(),
            null,
        )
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
                        // P2-4 — pengerasan WebView login (sama seperti
                        // engine tersembunyi): Safe Browsing nyala, akses
                        // file:// dan content:// mati (login hanya memuat
                        // https://muse.ai), konten campuran tidak pernah
                        // diizinkan, JS tidak boleh membuka window otomatis.
                        settings.safeBrowsingEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        // User-Agent Chrome Android biasa (tanpa penanda
                        // WebView): supaya muse.ai menampilkan halaman
                        // login normal, bukan interstitial "buka di
                        // aplikasi" yang malah melempar ke aplikasi
                        // Muse yang sudah terinstal.
                        settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                        CookieManager.getInstance().setAcceptCookie(true)
                        // P2-4: cookie pihak ketiga DIBLOKIR di WebView
                        // login. Dulu true. Login muse.ai langsung di
                        // halaman itu sendiri (tidak ada OAuth pihak ketiga
                        // di alur ini — tidak ada referensi IdP di kode /
                        // docs), jadi tidak butuh cookie lintas domain.
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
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

                            // P1-6: JANGAN membuat WebView popup di sini.
                            // Dulu onCreateWindow() membuat WebView baru
                            // yang tidak dipasang dan tidak pernah
                            // di-destroy() — bocor tiap kali ada link
                            // target=_blank. Sekarang kembalikan false:
                            // tidak ada window/popup yang dibuat sama
                            // sekali. Link semacam itu sudah dialihkan
                            // ke WebView utama oleh injectBlankTargetFix()
                            // (target="_self" + window.open override di
                            // onPageFinished). Kalau ada window.open()
                            // yang lolos dari injeksi itu, gagalnya
                            // fail-closed (tidak terjadi apa-apa) daripada
                            // bocor — lebih aman daripada membuat popup
                            // yang tidak terlacak.
                            override fun onCreateWindow(
                                view: WebView,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message,
                            ): Boolean = false
                        }
                        webViewClient = object : WebViewClient() {
                            // Semua navigasi http(s) tetap di WebView ini.
                            // P2-4: tapi HANYA ke muse.ai (host itu sendiri
                            // atau subdomainnya) untuk frame utama — link
                            // ke domain lain diblokir, bukan dimuat. Subframe
                            // (iframe) dibiarkan supaya halaman login tidak
                            // rusak; cookie pihak ketiga sudah diblokir di
                            // atas. Login muse.ai langsung di halaman itu
                            // (tidak ada OAuth pihak ketiga di alur ini).
                            // Link intent:// atau skema aplikasi (muse://,
                            // market://) yang biasanya membuka aplikasi
                            // Muse terinstal DITELAN: kalau ada fallback
                            // https-nya KE muse.ai, fallback itu yang dimuat
                            // di WebView.
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val url = request.url.toString()
                                if (url.startsWith("http://") || url.startsWith("https://")) {
                                    if (request.isForMainFrame) {
                                        val host = request.url.host.orEmpty()
                                        val isMuseAi = host == "muse.ai" || host.endsWith(".muse.ai")
                                        if (!isMuseAi) return true // blokir, jangan muat
                                    }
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
                                            val fallbackHost = runCatching { android.net.Uri.parse(fallback).host }.getOrNull().orEmpty()
                                            if (fallbackHost == "muse.ai" || fallbackHost.endsWith(".muse.ai")) {
                                                view.loadUrl(fallback)
                                            }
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
                                // P1-6: alihkan target=_blank / window.open
                                // ke WebView ini (tanpa popup). Dijalankan
                                // di tiap halaman selesai dimuat; flag di
                                // window membuat injeksi idempotent dan
                                // MutationObserver menjaga link yang
                                // dirender belakangan oleh SPA muse.ai.
                                injectBlankTargetFix(view)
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
                // P1-6: satu-satunya WebView di layar ini dihancurkan di
                // SEMUA jalur keluar komposisi (tombol kembali, login
                // berhasil -> onDone(), maupun navigasi lain): AndroidView
                // memanggil onRelease saat meninggalkan komposisi. Ref
                // dibersihkan dulu, lalu loading dihentikan, client
                // dilepas, dan destroy() dipanggil (dijaga runCatching
                // supaya destroy ganda / view sudah mati tidak crash).
                // Tidak ada lagi WebView popup yang perlu dibersihkan —
                // onCreateWindow() di atas tidak pernah membuatnya.
                onRelease = { webView ->
                    webViewRef = null
                    runCatching {
                        webView.stopLoading()
                        webView.webChromeClient = null
                        webView.webViewClient = null
                        webView.removeAllViews()
                        webView.destroy()
                    }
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
