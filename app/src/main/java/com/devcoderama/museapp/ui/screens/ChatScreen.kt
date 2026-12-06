package com.devcoderama.museapp.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.viewinterop.AndroidView
import com.devcoderama.museapp.data.local.ChatMessageEntity
import com.devcoderama.museapp.data.muse.MuseChatRepository
import com.devcoderama.museapp.data.muse.MuseWebEngine
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.ChatViewModel
import com.devcoderama.museapp.ui.components.Avatar

@Composable
fun ChatScreen(
    chatVm: ChatViewModel,
    accountsVm: AccountsViewModel,
    repo: MuseChatRepository,
    accountId: String? = null,
    onBack: (() -> Unit)? = null,
) {
    val threads by chatVm.threads.collectAsState()
    val currentId by chatVm.currentThreadId.collectAsState()
    val streaming by chatVm.streamingText.collectAsState()
    val generating by chatVm.isGenerating.collectAsState()
    val error by chatVm.error.collectAsState()
    val accounts by accountsVm.accounts.collectAsState()
    val selectedId by accountsVm.selectedId.collectAsState()
    val activeAccount = accounts.firstOrNull { it.id == (accountId ?: selectedId) }
        ?: accounts.firstOrNull { it.id == selectedId } ?: accounts.firstOrNull { it.enabled }

    // Engine WebView tersembunyi (1dp) — di sinilah muse.ai berjalan, lokal di HP.
    // Dibuat sekali per kunjungan ke tab Chat; saat pindah tab, engine dilepas
    // dan dibuat ulang saat kembali (cookie akun tersimpan, jadi tinggal login ulang otomatis).
    val context = LocalContext.current
    val engine = remember { MuseWebEngine(context) }
    DisposableEffect(engine) {
        repo.attachEngine(engine)
        onDispose {
            repo.detachEngine()
            engine.destroy()
        }
    }

    val messages by if (currentId != null) {
        chatVm.messages(currentId!!).collectAsState(initial = emptyList())
    } else {
        remember { mutableStateOf(emptyList<ChatMessageEntity>()) }
    }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, streaming) {
        if (messages.isNotEmpty() || streaming.isNotEmpty()) {
            listState.animateScrollToItem(maxOf(0, messages.size - 1))
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { engine.webView },
            modifier = Modifier.size(1.dp),
        )
        // Bar atas ala Telegram: ketuk profil di daftar chat -> halaman ini.
        // Avatar + nama akun + sisa token / kedaluwarsa cookie.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Kembali")
                }
            }
            if (activeAccount != null) {
                Avatar(label = activeAccount.label, colorIndex = activeAccount.avatarColorIndex, size = 40.dp)
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.size(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(activeAccount.label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(
                        activeAccount.listSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (activeAccount.isExpired) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text(
                    "Belum ada akun — tambah di tab Akun",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
        if (currentId == null) {
            Text(
                "Pilih thread di bawah, atau langsung ketik untuk memulai chat baru.",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(threads) { thread ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(thread.title, modifier = Modifier.weight(1f))
                        IconButton(onClick = { chatVm.selectThread(thread.id) }) { Text("Buka") }
                        IconButton(onClick = { chatVm.deleteThread(thread.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Hapus thread")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages) { msg -> MessageBubble(msg) }
                if (streaming.isNotEmpty()) {
                    item {
                        MessageBubble(
                            ChatMessageEntity(role = "assistant", content = streaming, threadId = currentId!!),
                        )
                    }
                }
                if (generating && streaming.isEmpty()) {
                    item { CircularProgressIndicator(modifier = Modifier.padding(8.dp)) }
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
            IconButton(onClick = { chatVm.newThread() }) {
                Icon(Icons.Default.Add, contentDescription = "Chat baru")
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Tulis pesan ke Muse…") },
                enabled = !generating,
                maxLines = 4,
            )
            IconButton(
                onClick = { chatVm.send(input); input = "" },
                enabled = input.isNotBlank() && !generating,
            ) {
                Icon(Icons.Default.Send, contentDescription = "Kirim")
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessageEntity) {
    val isUser = msg.role == "user"
    Surface(
        color = if (isUser) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(if (isUser) 0.92f else 1f),
    ) {
        Text(
            text = msg.content,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
