@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.devcoderama.museapp.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.components.Avatar
import com.devcoderama.museapp.ui.components.GlassBackground
import com.devcoderama.museapp.ui.components.GlassPanel
import com.devcoderama.museapp.ui.theme.GlassColors

/**
 * Buat grup chat antar akun Muse: beri nama grup, lalu tambahkan anggota
 * satu per satu (centang akun yang mau ikut). Pesan yang dikirim ke grup
 * akan dijawab bergiliran oleh tiap anggota — lihat MuseChatRepository.sendToGroup.
 */
@Composable
fun CreateGroupScreen(
    accountsVm: AccountsViewModel,
    onCreate: (String, List<String>) -> Unit,
    onCancel: () -> Unit,
) {
    val accounts by accountsVm.accounts.collectAsState()
    var title by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    val imeVisible = WindowInsets.isImeVisible

    GlassBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            // Bar atas kaca — statusBarsPadding() supaya judul tidak tertutup
            // jam status bar (bug di screenshot user v0.3).
            GlassPanel(
                corner = 0.dp,
                strong = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Kembali")
                    }
                    Text(
                        "Buat Grup Muse",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    "Anggota grup menjawab bergiliran, satu per satu. Satu akun aktif " +
                        "dalam satu waktu, jadi jawaban muncul berurutan, bukan bersamaan.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GlassColors.textSecondary,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Nama grup (mis. Tim Riset)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Text(
                    "Tambah anggota (${selected.size} dipilih):",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(accounts.filter { it.enabled }, key = { it.id }) { acc ->
                        val checked = acc.id in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (checked) selected.remove(acc.id) else selected.add(acc.id)
                                }
                                .padding(vertical = 8.dp)
                                .animateItemPlacement(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = {
                                if (it) selected.add(acc.id) else selected.remove(acc.id)
                            })
                            Avatar(label = acc.label, colorIndex = acc.avatarColorIndex, size = 40.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(acc.label, fontWeight = FontWeight.Bold)
                                Text(
                                    acc.listSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = GlassColors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
            // Tombol bawah kaca — naik saat keyboard muncul.
            GlassPanel(
                corner = 0.dp,
                strong = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (imeVisible) Modifier.imePadding() else Modifier.navigationBarsPadding()),
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Button(
                        onClick = { onCreate(title.trim(), selected.toList()) },
                        enabled = selected.size >= 2,
                        modifier = Modifier.weight(1f),
                    ) { Text("Buat grup (${selected.size})") }
                    Spacer(modifier = Modifier.width(8.dp))
                    androidx.compose.material3.OutlinedButton(
                        onClick = onCancel,
                    ) { Text("Batal") }
                }
            }
            if (selected.size < 2) {
                Text(
                    "Pilih minimal 2 akun Muse untuk grup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GlassColors.textSecondary,
                    modifier = Modifier.padding(start = 16.dp, bottom = 12.dp),
                )
            }
        }
    }
}
