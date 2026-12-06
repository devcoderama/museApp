package com.devcoderama.museapp.ui.screens

import android.annotation.SuppressLint
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.devcoderama.museapp.data.local.LocalMuseAccount
import com.devcoderama.museapp.data.local.parseCookieText
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.components.GlassBackground
import com.devcoderama.museapp.ui.components.GlassPanel
import com.devcoderama.museapp.ui.i18n.S
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AccountsScreen(vm: AccountsViewModel) {
    val s = S
    val accounts by vm.accounts.collectAsState()
    val loading by vm.loading.collectAsState()
    val message by vm.message.collectAsState()
    val selectedId by vm.selectedId.collectAsState()
    var showAdd by remember { mutableStateOf(false) }

    GlassBackground {
        // Seluruh halaman bisa di-scroll: sebelumnya Column luar tidak bisa
        // di-scroll dan WebView tanpa tinggi tetap membuat layout melompat,
        // sehingga tombol/label form tambah akun bisa terdorong keluar layar.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            // Tombol tambah akun — sebelumnya menempel ke status bar dan
            // teksnya tertutup jam (bug v0.3); sekarang di bawah status bar.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                OutlinedButton(
                    onClick = { showAdd = !showAdd },
                ) {
                    Text(if (showAdd) s["accounts_close_add"] else s["accounts_add"])
                }
            }
            message?.let {
                Text(
                    it,
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                TextButton(onClick = { vm.clearMessage() }) { Text(s["accounts_close_msg"]) }
            }
            if (showAdd) AddAccountSection(vm) { showAdd = false }

            Text(
                s["accounts_info", accounts.size],
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            if (loading) {
                Text(s["accounts_loading"], color = MaterialTheme.colorScheme.onBackground)
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (acc in accounts) {
                    AccountCard(acc, selectedId == acc.id, vm)
                }
            }
        }
    }
}

@Composable
private fun AccountCard(acc: LocalMuseAccount, selected: Boolean, vm: AccountsViewModel) {
    val s = S
    val exp = acc.expiresAtMillis?.let {
        SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date(it))
    } ?: "?"
    val status = when (acc.ok) {
        true -> s["acc_healthy"]
        false -> s["acc_broken", acc.note]
        null -> s["acc_unchecked"]
    }
    GlassPanel(corner = 18.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                "${acc.label} ${if (selected) s["acc_active_badge"] else ""}",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                s["acc_status", status, exp, if (acc.isExpired) s["acc_expired_suffix"] else ""],
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                acc.quota?.summary(s.language) ?: s["acc_quota_hint"],
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                s["acc_used", acc.useCount, acc.cookies.size],
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = acc.enabled, onCheckedChange = { vm.setEnabled(acc, it) })
                Text(if (acc.enabled) s["acc_active"] else s["acc_inactive"])
                TextButton(onClick = { vm.selectAccount(if (selected) null else acc.id) }) {
                    Text(if (selected) s["acc_deselect"] else s["acc_select"])
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.test(acc) }) { Text(s["acc_test"]) }
                OutlinedButton(onClick = { vm.refreshQuota(acc) }) { Text(s["acc_token"]) }
                OutlinedButton(onClick = { vm.delete(acc) }) { Text(s["acc_delete"]) }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AddAccountSection(vm: AccountsViewModel, onAdded: () -> Unit) {
    val s = S
    var mode by remember { mutableStateOf("webview") } // webview | paste
    var label by remember { mutableStateOf("") }
    var cookieText by remember { mutableStateOf("") }
    var webViewStatus by remember { mutableStateOf(s["add_webview_status"]) }
    var extracted by remember { mutableStateOf(false) }
    var pageLoading by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    // Ambil cookie sesi dari WebView (cara kerja ekstensi cookie muse2api:
    // login di browser, lalu baca cookie-nya) dan simpan sebagai akun lokal.
    fun tryExtractCookies() {
        if (extracted) return
        // CookieManager (native) mengembalikan cookie HttpOnly juga,
        // tidak seperti document.cookie di JS.
        val raw = CookieManager.getInstance().getCookie("https://muse.ai").orEmpty()
        if (raw.contains("hatch_sess=")) {
            extracted = true
            webViewStatus = "Login terdeteksi, menyimpan akun secara lokal…"
            vm.addFromCookies(
                label.ifBlank { "muse-${System.currentTimeMillis() % 10000}" },
                parseCookieText(raw),
            ) { ok ->
                webViewStatus = if (ok) "Akun berhasil disimpan di HP ini." else "Impor gagal — cek pesan di atas."
                if (ok) onAdded()
            }
        }
    }

    GlassPanel(corner = 18.dp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { mode = "webview" }) { Text(s["add_login_in_app"]) }
                OutlinedButton(onClick = { mode = "paste" }) { Text(s["add_paste_cookie"]) }
            }
            OutlinedTextField(
                value = label, onValueChange = { label = it },
                label = { Text(s["add_label_hint"]) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            if (mode == "webview") {
                Text(
                    webViewStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                // WebView login muse.ai: TINGGI TETAP 420dp + indikator muat.
                // Sebelumnya WebView tanpa tinggi tetap: saat halaman dimuat
                // tingginya berubah-ubah dan kotaknya hitam polos berdetik-
                // detik, sehingga form di atasnya seolah tidak muncul dan
                // user harus bolak-balik halaman supaya tampil.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                // Latar transparan: sebelum halaman termuat,
                                // yang terlihat panel kaca, bukan kotak hitam.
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
                                // Bersihkan sesi akun sebelumnya supaya bisa login akun lain.
                                CookieManager.getInstance().removeAllCookies(null)
                                webChromeClient = object : WebChromeClient() {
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
                                    // Semua navigasi http(s) tetap di WebView
                                    // ini. Link intent:// atau skema aplikasi
                                    // (muse://, market://) yang biasanya
                                    // membuka aplikasi Muse terinstal DITELAN:
                                    // kalau ada fallback https-nya, fallback
                                    // itu yang dimuat di WebView.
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
                                    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                        pageLoading = true
                                    }
                                    override fun onPageCommitVisible(view: WebView, url: String) {
                                        tryExtractCookies()
                                    }
                                    override fun onPageFinished(view: WebView, url: String) {
                                        pageLoading = false
                                        tryExtractCookies()
                                    }
                                }
                                webViewRef = this
                                loadUrl("https://muse.ai/")
                            }
                        },
                        onRelease = { webView ->
                            webViewRef = null
                            webView.destroy()
                        },
                    )
                    if (pageLoading) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Text(
                                s["add_webview_loading"],
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                            TextButton(onClick = { webViewRef?.reload() }) {
                                Text(s["add_webview_reload"])
                            }
                        }
                    }
                }
                // Navigasi di dalam WebView (mis. kalau ada link yang membawa
                // ke halaman lain di muse.ai): kembali & muat ulang.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { if (webViewRef?.canGoBack() == true) webViewRef?.goBack() }) {
                        Text("← ${s["back"]}")
                    }
                    TextButton(onClick = { webViewRef?.reload() }) {
                        Text(s["add_webview_reload"])
                    }
                }
                Text(
                    s["add_cookie_note"],
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                OutlinedTextField(
                    value = cookieText, onValueChange = { cookieText = it },
                    label = { Text(s["add_paste_label"]) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    minLines = 4,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Button(onClick = {
                        vm.addFromCookieText(label.ifBlank { "muse-paste" }, cookieText) { ok ->
                            if (ok) onAdded()
                        }
                    }) { Text(s["add_import_one"]) }
                    OutlinedButton(onClick = {
                        vm.addBatch(cookieText)
                        onAdded()
                    }) { Text(s["add_import_many"]) }
                }
                Text(
                    s["add_import_help"],
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}
