@file:OptIn(ExperimentalFoundationApi::class)

package com.devcoderama.museapp.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.devcoderama.museapp.data.local.ChatMessageEntity
import com.devcoderama.museapp.data.local.GroupEntity
import com.devcoderama.museapp.data.local.GroupMessageEntity
import com.devcoderama.museapp.data.local.LocalMuseAccount
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.ChatViewModel
import com.devcoderama.museapp.ui.components.Avatar
import com.devcoderama.museapp.ui.components.GlassBackground
import com.devcoderama.museapp.ui.components.GlassPanel
import com.devcoderama.museapp.ui.components.GroupAvatar
import com.devcoderama.museapp.ui.i18n.S

/**
 * Layar utama ala Telegram (lihat screenshot Nekogram user):
 * daftar obrolan — satu baris per akun Muse (nama di atas, sisa token +
 * kedaluwarsa cookie di bawahnya), lalu grup chat antar Muse di bawahnya.
 * Ketuk profil/baris -> halaman chat akun itu. FAB "+" -> buat grup baru.
 */
@Composable
fun ChatListScreen(
    chatVm: ChatViewModel,
    accountsVm: AccountsViewModel,
    onOpenAccountChat: (String) -> Unit,
    onOpenGroup: (String) -> Unit,
    onCreateGroup: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val s = S
    val accounts by accountsVm.accounts.collectAsState()
    val groups by chatVm.groups.collectAsState()
    // P2-2: isi pesan terakhir yang sebenarnya per akun / grup (bukan
    // judul thread). `threads` tidak lagi dipakai di layar ini.
    val lastMessageByAccount by chatVm.lastMessageByAccount.collectAsState()
    val lastGroupMessageByGroup by chatVm.lastGroupMessageByGroup.collectAsState()
    var query by remember { mutableStateOf("") }
    // Menu titik tiga ala WhatsApp: Profil & Pengaturan pindah ke sini,
    // tombol orang di bar atas dihapus (permintaan user).
    var menuExpanded by remember { mutableStateOf(false) }

    val shownAccounts = accounts.filter {
        query.isBlank() || it.label.contains(query, ignoreCase = true)
    }
    val shownGroups = groups.filter {
        query.isBlank() || it.title.contains(query, ignoreCase = true)
    }

    GlassBackground {
        androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Bar atas kaca: judul + kelola akun. statusBarsPadding()
                // supaya tidak tertutup jam status bar (bug v0.3).
                GlassPanel(
                    corner = 0.dp,
                    strong = true,
                    modifier = Modifier.fillMaxWidth().statusBarsPadding(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            s["app_title"],
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        // Tombol titik tiga ala WhatsApp.
                        androidx.compose.foundation.layout.Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = s["settings"])
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                                containerColor = Color(0xFF1E2A38),
                            ) {
                                DropdownMenuItem(
                                    text = { Text(s["profile"]) },
                                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenAccounts()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(s["settings"]) },
                                    leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenSettings()
                                    },
                                )
                            }
                        }
                    }
                }
                // Pencarian ala Telegram: "Cari Obrolan"
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    placeholder = { Text(s["search_hint"]) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                )
                if (accounts.isEmpty() && groups.isEmpty()) {
                    Text(
                        s["empty_hint"],
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    // --- Akun Muse (satu baris per akun) ---
                    items(shownAccounts, key = { it.id }) { acc ->
                        androidx.compose.foundation.layout.Box(modifier = Modifier.animateItemPlacement()) {
                            AccountRow(
                                account = acc,
                                lastMessage = lastMessageByAccount[acc.id],
                                onClick = { onOpenAccountChat(acc.id) },
                            )
                        }
                    }
                    // --- Grup chat antar Muse ---
                    if (shownGroups.isNotEmpty()) {
                        item {
                            Text(
                                s["groups_title"],
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                            )
                        }
                        items(shownGroups, key = { it.id }) { group ->
                            androidx.compose.foundation.layout.Box(modifier = Modifier.animateItemPlacement()) {
                                GroupRow(
                                    group = group,
                                    memberLabels = group.memberIds.mapNotNull { id ->
                                        accounts.firstOrNull { it.id == id }?.label
                                    },
                                    lastMessage = lastGroupMessageByGroup[group.id],
                                    onClick = { onOpenGroup(group.id) },
                                )
                            }
                        }
                    }
                }
            }
            FloatingActionButton(
                onClick = onCreateGroup,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .navigationBarsPadding()
            ) {
                Icon(Icons.Default.Add, contentDescription = s["create_group"])
            }
        }
    }
}

@Composable
private fun AccountRow(
    account: LocalMuseAccount,
    lastMessage: ChatMessageEntity?,
    onClick: () -> Unit,
) {
    val s = S
    // P2-2: isi pesan terakhir yang sebenarnya (bukan judul thread).
    val lastPreview = lastMessage?.let { lastMessagePreview(it.content, it.attachmentName) }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(label = account.label, colorIndex = account.avatarColorIndex)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    account.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // P2-2: kedaluwarsa lengkap "dd MMM yyyy HH:mm" (dulu
                // hanya "HH:mm" — tanggal + tahun terpotong).
                Text(
                    text = account.expiryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Di bawah nama: sisa token + kedaluwarsa cookie (permintaan user).
            Text(
                account.listSubtitle(s.language),
                style = MaterialTheme.typography.bodyMedium,
                color = if (account.isExpired) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (lastPreview != null) {
                Text(
                    lastPreview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GroupRow(
    group: GroupEntity,
    memberLabels: List<String>,
    lastMessage: GroupMessageEntity?,
    onClick: () -> Unit,
) {
    val s = S
    // P2-2: pesan grup terakhir, dengan nama pengirim (di grup ada
    // beberapa pengirim, jadi tanpa nama tidak jelas siapa yang bicara).
    val lastPreview = lastMessage?.let { msg ->
        lastMessagePreview(msg.content, msg.attachmentName)?.let { "${msg.senderLabel}: $it" }
    }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GroupAvatar(memberLabels = memberLabels)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    group.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                s["group_members", memberLabels.joinToString(", "), memberLabels.size],
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (lastPreview != null) {
                Text(
                    lastPreview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Teks pratinjau pesan terakhir untuk baris daftar chat (P2-2):
 * isi pesan yang sebenarnya (baris baru diganti spasi supaya muat satu
 * baris dengan ellipsis), atau nama lampiran kalau pesannya hanya
 * lampiran tanpa teks. null = tidak ada yang bisa ditampilkan (belum
 * ada pesan sama sekali) — barisnya disembunyikan pemanggil.
 */
internal fun lastMessagePreview(content: String, attachmentName: String?): String? {
    val text = content.replace('\n', ' ').trim()
    if (text.isNotEmpty()) return text
    return attachmentName?.takeIf { it.isNotBlank() }
}
