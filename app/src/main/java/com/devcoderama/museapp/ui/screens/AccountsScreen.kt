package com.devcoderama.museapp.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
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
import com.devcoderama.museapp.ui.components.pressScale
import com.devcoderama.museapp.ui.theme.GlassColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AccountsScreen(vm: AccountsViewModel) {
    val accounts by vm.accounts.collectAsState()
    val loading by vm.loading.collectAsState()
    val message by vm.message.collectAsState()
    val selectedId by vm.selectedId.collectAsState()
    var showAdd by remember { mutableStateOf(false) }

    GlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            // Tombol tambah akun — sebelumnya menempel ke status bar dan
            // teksnya tertutup jam (bug v0.3); sekarang di bawah status bar.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                OutlinedButton(
                    onClick = { showAdd = !showAdd },
                    modifier = Modifier.pressScale(),
                ) {
                    Text(if (showAdd) "Tutup tambah akun" else "+ Tambah akun")
                }
            }
            message?.let {
                Text(
                    it,
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                TextButton(onClick = { vm.clearMessage() }) { Text("Tutup") }
            }
            if (showAdd) AddAccountSection(vm) { showAdd = false }

            Text(
                "Akun lokal di HP ini (${accounts.size}). Satu akun aktif dalam satu waktu — " +
                    "pilih akun, chat berikutnya memakai akun itu. Cookie tersimpan terenkripsi, tidak dikirim ke server mana pun.",
                style = MaterialTheme.typography.bodyMedium,
                color = GlassColors.textSecondary,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            if (loading) {
                Text("Memuat…", color = GlassColors.textSecondary)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(accounts, key = { it.id }) { acc ->
                    androidx.compose.foundation.layout.Box(modifier = Modifier.animateItemPlacement()) {
                        AccountCard(acc, selectedId == acc.id, vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountCard(acc: LocalMuseAccount, selected: Boolean, vm: AccountsViewModel) {
    val exp = acc.expiresAtMillis?.let {
        SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date(it))
    } ?: "?"
    val status = when (acc.ok) {
        true -> "Sehat"
        false -> "Rusak: ${acc.note}"
        null -> "Belum dicek"
    }
    GlassPanel(corner = 18.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                "${acc.label} ${if (selected) "• AKTIF" else ""}",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                "Status: $status • Kedaluwarsa: $exp${if (acc.isExpired) " — KEDALUWARSA" else ""}",
                style = MaterialTheme.typography.bodyMedium,
                color = GlassColors.textSecondary,
            )
            Text(
                acc.quota?.summary ?: "Sisa token: — (ketuk “Token” untuk membaca dari panel Settings muse.ai)",
                style = MaterialTheme.typography.bodyMedium,
                color = GlassColors.textSecondary,
            )
            Text(
                "Dipakai ${acc.useCount}x • cookie tersimpan: ${acc.cookies.size}",
                style = MaterialTheme.typography.bodyMedium,
                color = GlassColors.textSecondary,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = acc.enabled, onCheckedChange = { vm.setEnabled(acc, it) })
                Text(if (acc.enabled) "Aktif" else "Nonaktif")
                TextButton(onClick = { vm.selectAccount(if (selected) null else acc.id) }) {
                    Text(if (selected) "Lepas" else "Pilih")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.test(acc) }, modifier = Modifier.pressScale()) { Text("Tes sesi") }
                OutlinedButton(onClick = { vm.refreshQuota(acc) }, modifier = Modifier.pressScale()) { Text("Token") }
                OutlinedButton(onClick = { vm.delete(acc) }, modifier = Modifier.pressScale()) { Text("Hapus") }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AddAccountSection(vm: AccountsViewModel, onAdded: () -> Unit) {
    var mode by remember { mutableStateOf("webview") } // webview | paste
    var label by remember { mutableStateOf("") }
    var cookieText by remember { mutableStateOf("") }
    var webViewStatus by remember { mutableStateOf("Buka muse.ai dan login seperti biasa.") }
    var extracted by remember { mutableStateOf(false) }

    GlassPanel(corner = 18.dp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { mode = "webview" }, modifier = Modifier.pressScale()) { Text("Login di aplikasi") }
                OutlinedButton(onClick = { mode = "paste" }, modifier = Modifier.pressScale()) { Text("Tempel cookie") }
            }
            OutlinedTextField(
                value = label, onValueChange = { label = it },
                label = { Text("Label akun (mis. muse-utama)") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            if (mode == "webview") {
                Text(
                    webViewStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    color = GlassColors.textSecondary,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                AndroidView(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            // Bersihkan sesi akun sebelumnya supaya bisa login akun lain.
                            CookieManager.getInstance().removeAllCookies(null)
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String) {
                                    if (extracted) return
                                    val raw = CookieManager.getInstance()
                                        .getCookie("https://muse.ai").orEmpty()
                                    // CookieManager (native) mengembalikan cookie HttpOnly juga,
                                    // tidak seperti document.cookie di JS.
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
                            }
                            loadUrl("https://muse.ai/")
                        }
                    },
                )
                Text(
                    "Cookie hanya disimpan terenkripsi di HP ini dan dipakai ke muse.ai saja. " +
                        "Sesi berlaku ~2 hari (hatch_vml) — kalau kedaluwarsa, login ulang di sini.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GlassColors.textSecondary,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                OutlinedTextField(
                    value = cookieText, onValueChange = { cookieText = it },
                    label = { Text("Tempel cookie: hatch_sess=...; hatch_vml=...") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    minLines = 4,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Button(onClick = {
                        vm.addFromCookieText(label.ifBlank { "muse-paste" }, cookieText) { ok ->
                            if (ok) onAdded()
                        }
                    }, modifier = Modifier.pressScale()) { Text("Impor 1 akun") }
                    OutlinedButton(onClick = {
                        vm.addBatch(cookieText)
                        onAdded()
                    }, modifier = Modifier.pressScale()) { Text("Impor banyak") }
                }
                Text(
                    "Impor banyak: satu akun per baris, format \"label | hatch_sess=...; ...\". " +
                        "Cara ambil cookie di PC: login muse.ai di Chrome → DevTools → Application → Cookies. " +
                        "Jangan kirim cookie ini ke siapa pun.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GlassColors.textSecondary,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}
