package com.devcoderama.museapp.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.devcoderama.museapp.data.local.LocalMuseAccount
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.components.GlassBackground
import com.devcoderama.museapp.ui.components.GlassPanel
import com.devcoderama.museapp.ui.i18n.S

@Composable
fun AccountsScreen(vm: AccountsViewModel, onOpenLogin: (String) -> Unit) {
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
            if (showAdd) AddAccountSection(vm, onOpenLogin) { showAdd = false }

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
                    // P1-3: badge "AKTIF" hanya untuk kartu yang benar-benar
                    // terpilih DAN masih aktif. Akun yang dipilih lalu
                    // di-disable tidak lagi tampil sebagai akun aktif.
                    AccountCard(acc, selectedId == acc.id && acc.enabled, vm)
                }
            }
        }
    }
}

@Composable
private fun AccountCard(acc: LocalMuseAccount, selected: Boolean, vm: AccountsViewModel) {
    val s = S
    // P2-2: kedaluwarsa lengkap dari satu sumber (LocalMuseAccount.expiryText,
    // "dd MMM yyyy HH:mm") — sama seperti yang dipakai daftar chat, supaya
    // tidak ada lagi format yang terpotong di satu tempat dan lengkap di tempat lain.
    val exp = acc.expiryText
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

@Composable
private fun AddAccountSection(
    vm: AccountsViewModel,
    onOpenLogin: (String) -> Unit,
    onAdded: () -> Unit,
) {
    val s = S
    var mode by remember { mutableStateOf("webview") } // webview | paste
    var label by remember { mutableStateOf("") }
    var cookieText by remember { mutableStateOf("") }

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
                    s["add_webview_status"],
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                // Login dibuka di layar WebView LAYAR PENUH (LoginWebViewScreen),
                // bukan kotak kecil di dalam panel: di v0.3.74 kotak 420dp itu
                // hanya menampilkan hitam polos — indikator muat yang di-overlay
                // tertutup WebView itu sendiri, dan halaman muse.ai yang tinggi
                // susah dijangkau. Di layar penuh, halaman tampil utuh dengan
                // progress bar yang terlihat, dan cookie diambil otomatis
                // begitu login berhasil (seperti ekstensi cookie muse2api).
                Button(
                    // Label kosong membuat segmen route kosong
                    // ("login_webview/") dan Navigation Compose crash
                    // karena tidak ada destination yang cocok — jadi isi
                    // label default dulu bila kosong (v0.3.76 crash di sini).
                    onClick = { onOpenLogin(label.ifBlank { "muse-${System.currentTimeMillis() % 10000}" }) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) { Text(s["open_login"]) }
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
