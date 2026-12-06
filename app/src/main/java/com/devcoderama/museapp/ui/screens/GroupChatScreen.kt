@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.devcoderama.museapp.ui.screens
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.devcoderama.museapp.data.local.GroupMessageEntity
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.Attachment
import com.devcoderama.museapp.ui.ChatViewModel
import com.devcoderama.museapp.ui.copyToCache
import com.devcoderama.museapp.ui.displayNameOf
import com.devcoderama.museapp.ui.components.AttachmentView
import com.devcoderama.museapp.ui.components.Avatar
import com.devcoderama.museapp.ui.components.GlassBackground
import com.devcoderama.museapp.ui.components.GlassPanel
import com.devcoderama.museapp.ui.components.GroupAvatar
import com.devcoderama.museapp.ui.i18n.S
import com.devcoderama.museapp.ui.theme.GlassColors

/**
 * Chat grup ala Telegram: tiap balasan Muse menampilkan avatar + nama akun
 * pengirimnya di atas bubble, persis seperti anggota grup di Telegram.
 * Pesan sendiri rata kanan tanpa avatar. Tema kaca + bisa kirim lampiran.
 */
@Composable
fun GroupChatScreen(
    groupId: String,
    chatVm: ChatViewModel,
    accountsVm: AccountsViewModel,
    onBack: () -> Unit,
) {
    val groups by chatVm.groups.collectAsState()
    val group = groups.firstOrNull { it.id == groupId }
    val accounts by accountsVm.accounts.collectAsState()
    val messages by chatVm.groupMessages(groupId).collectAsState(initial = emptyList())
    val generating by chatVm.isGenerating.collectAsState()
    val replying by chatVm.groupReplying.collectAsState()
    val error by chatVm.error.collectAsState()
    var input by remember { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<Attachment?>(null) }
    var showAttachPicker by remember { mutableStateOf(false) }
    // P2-3: dialog kelola anggota grup (tambah/hapus akun anggota).
    var showManageMembers by remember { mutableStateOf(false) }
    val s = S
    val listState = rememberLazyListState()
    val imeVisible = WindowInsets.isImeVisible
    val context = LocalContext.current

    val mediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        uri?.let {
            // P1-2: copyToCache melempar AttachmentException kalau file > 50 MB,
            // tidak bisa dibaca, atau kosong — tampilkan pesannya, jangan crash.
            runCatching { copyToCache(context, it, displayNameOf(context.contentResolver, it)) }
                .onSuccess { pendingAttachment = it }
                .onFailure { Toast.makeText(context, it.message ?: "Gagal melampirkan file", Toast.LENGTH_LONG).show() }
        }
    }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        uri?.let {
            // P1-2: copyToCache melempar AttachmentException kalau file > 50 MB,
            // tidak bisa dibaca, atau kosong — tampilkan pesannya, jangan crash.
            runCatching { copyToCache(context, it, displayNameOf(context.contentResolver, it)) }
                .onSuccess { pendingAttachment = it }
                .onFailure { Toast.makeText(context, it.message ?: "Gagal melampirkan file", Toast.LENGTH_LONG).show() }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    GlassBackground {
        Column(modifier = Modifier.fillMaxSize()) {
            // Bar atas grup kaca: avatar grup + nama + daftar anggota.
            GlassPanel(
                corner = 0.dp,
                strong = true,
                modifier = Modifier.fillMaxWidth().statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = s["back"])
                    }
                    val memberLabels = group?.memberIds?.mapNotNull { id -> accounts.firstOrNull { it.id == id }?.label } ?: emptyList()
                    GroupAvatar(memberLabels = memberLabels, size = 40.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(group?.title ?: s["group_default"], fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text(
                            memberLabels.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = GlassColors.textSecondary,
                        )
                    }
                    // P2-3: kelola anggota grup (tambah/hapus akun).
                    if (group != null) {
                        IconButton(onClick = { showManageMembers = true }) {
                            Icon(Icons.Default.People, contentDescription = s["manage_members"])
                        }
                    }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    AnimatedMessage(modifier = Modifier.animateItemPlacement()) {
                        GroupMessageBubble(msg, accounts)
                    }
                }
                if (generating) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.padding(8.dp))
                            Text(
                                replying?.let { s["typing", it] } ?: s["waiting_reply"],
                                color = GlassColors.textSecondary,
                            )
                        }
                    }
                }
            }
            error?.let {
                Text(s["error_prefix", it], color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
            }
            pendingAttachment?.let { att ->
                GlassPanel(
                    corner = 16.dp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            att.name,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(start = 8.dp),
                        )
                        IconButton(onClick = { pendingAttachment = null }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = s["remove_attachment"])
                        }
                    }
                }
            }
            GlassPanel(
                corner = 0.dp,
                strong = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (imeVisible) Modifier.imePadding() else Modifier.navigationBarsPadding()),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { showAttachPicker = true },
                        enabled = !generating,
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = s["attach_desc"])
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(s["input_hint_group"]) },
                        enabled = !generating,
                        maxLines = 4,
                    )
                    // P0-2: saat Muse menjawab, tombol Kirim berubah menjadi
                    // tombol Stop — selalu aktif selama generating, supaya user
                    // bisa menghentikan jawaban kapan pun.
                    if (generating) {
                        IconButton(onClick = { chatVm.stopChat() }) {
                            Icon(Icons.Default.Stop, contentDescription = s["stop"])
                        }
                    } else {
                        IconButton(
                            onClick = { chatVm.sendGroup(input, pendingAttachment); input = ""; pendingAttachment = null },
                            enabled = (input.isNotBlank() || pendingAttachment != null) && !generating,
                        ) {
                            Icon(Icons.Default.Send, contentDescription = s["send"])
                        }
                    }
                }
            }
        }
    }

    if (showAttachPicker) {
        AlertDialog(
            onDismissRequest = { showAttachPicker = false },
            title = { Text(s["attach_title"]) },
            text = { Text(s["attach_text_group"]) },
            confirmButton = {
                TextButton(onClick = {
                    showAttachPicker = false
                    mediaLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }) { Text(s["photo_video"]) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAttachPicker = false
                    fileLauncher.launch("*/*")
                }) { Text(s["file"]) }
            },
        )
    }

    // P2-3: kelola anggota grup — tambah/hapus akun anggota. Sebelumnya
    // addMember/removeMember di ChatViewModel mati (tidak ada pemanggil);
    // dialog ini yang memakainya, jadi grup bisa diperbaiki setelah dibuat
    // (mis. akun anggotanya di-disable) tanpa harus hapus dan buat ulang.
    // Daftar akun mengikuti daftar di CreateGroupScreen (hanya yang aktif).
    if (showManageMembers && group != null) {
        val currentGroup = group
        AlertDialog(
            onDismissRequest = { showManageMembers = false },
            title = { Text(s["manage_members_title"]) },
            text = {
                Column {
                    Text(
                        s["manage_members_min_note"],
                        style = MaterialTheme.typography.bodySmall,
                        color = GlassColors.textSecondary,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        items(accounts.filter { it.enabled }, key = { it.id }) { acc ->
                            val isMember = acc.id in currentGroup.memberIds
                            // Jangan biarkan grup tersisa kurang dari 2 anggota.
                            val canRemove = currentGroup.memberIds.size > 2
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isMember) {
                                            if (canRemove) chatVm.removeMember(currentGroup, acc.id)
                                        } else {
                                            chatVm.addMember(currentGroup, acc.id)
                                        }
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = isMember,
                                    onCheckedChange = {
                                        if (it) chatVm.addMember(currentGroup, acc.id)
                                        else if (canRemove) chatVm.removeMember(currentGroup, acc.id)
                                    },
                                    enabled = !isMember || canRemove,
                                )
                                Avatar(label = acc.label, colorIndex = acc.avatarColorIndex, size = 36.dp)
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(acc.label, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showManageMembers = false }) { Text(s["accounts_close_msg"]) }
            },
        )
    }
}

@Composable
private fun GroupMessageBubble(msg: GroupMessageEntity, accounts: List<com.devcoderama.museapp.data.local.LocalMuseAccount>) {
    val isUser = msg.role == "user"
    if (isUser) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            GlassPanel(corner = 18.dp, strong = true, modifier = Modifier.fillMaxWidth(0.88f)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    msg.attachmentUri?.let { uri ->
                        AttachmentView(uri = uri, type = msg.attachmentType, name = msg.attachmentName)
                    }
                    if (msg.content.isNotBlank()) {
                        Text(msg.content, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    } else {
        // Balasan Muse di grup: avatar + nama pengirim di atas bubble (ala Telegram).
        val acc = accounts.firstOrNull { it.id == msg.senderId }
        Row(verticalAlignment = Alignment.Top) {
            Avatar(
                label = msg.senderLabel,
                colorIndex = acc?.avatarColorIndex ?: (msg.senderLabel.hashCode() and 0x7fffffff) % 8,
                size = 36.dp,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    msg.senderLabel,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                GlassPanel(corner = 18.dp) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        msg.attachmentUri?.let { uri ->
                            AttachmentView(uri = uri, type = msg.attachmentType, name = msg.attachmentName)
                        }
                        if (msg.content.isNotBlank()) {
                            Text(msg.content, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
