package com.devcoderama.museapp.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.devcoderama.museapp.data.local.GroupMessageEntity
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.ChatViewModel
import com.devcoderama.museapp.ui.components.Avatar
import com.devcoderama.museapp.ui.components.GroupAvatar

/**
 * Chat grup ala Telegram: tiap balasan Muse menampilkan avatar + nama akun
 * pengirimnya di atas bubble, persis seperti anggota grup di Telegram.
 * Pesan sendiri rata kanan tanpa avatar.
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
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Bar atas grup: avatar grup + nama + daftar anggota
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Kembali")
            }
            val memberLabels = group?.memberIds?.mapNotNull { id -> accounts.firstOrNull { it.id == id }?.label } ?: emptyList()
            GroupAvatar(memberLabels = memberLabels, size = 40.dp)
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(group?.title ?: "Grup", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(
                    memberLabels.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(messages) { msg -> GroupMessageBubble(msg, accounts) }
            if (generating) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.padding(8.dp))
                        Text(replying?.let { "$it sedang mengetik…" } ?: "Menunggu jawaban…")
                    }
                }
            }
        }
        error?.let {
            Text("Error: $it", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Tulis pesan ke grup…") },
                enabled = !generating,
                maxLines = 4,
            )
            IconButton(
                onClick = { chatVm.sendGroup(input); input = "" },
                enabled = input.isNotBlank() && !generating,
            ) {
                Icon(Icons.Default.Send, contentDescription = "Kirim")
            }
        }
    }
}

@Composable
private fun GroupMessageBubble(msg: GroupMessageEntity, accounts: List<com.devcoderama.museapp.data.local.LocalMuseAccount>) {
    val isUser = msg.role == "user"
    if (isUser) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(0.92f),
        ) {
            Text(msg.content, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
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
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(msg.content, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
