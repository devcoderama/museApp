package com.devcoderama.museapp.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.devcoderama.museapp.ui.Attachment
import com.devcoderama.museapp.ui.ChatViewModel
import com.devcoderama.museapp.ui.copyToCache
import com.devcoderama.museapp.ui.displayNameOf
import com.devcoderama.museapp.ui.components.AttachmentView
import com.devcoderama.museapp.ui.components.Avatar
import com.devcoderama.museapp.ui.components.GlassBackground
import com.devcoderama.museapp.ui.components.GlassPanel
import com.devcoderama.museapp.ui.components.pressScale
import com.devcoderama.museapp.ui.theme.GlassColors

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
    var pendingAttachment by remember { mutableStateOf<Attachment?>(null) }
    var showAttachPicker by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val imeVisible = WindowInsets.isImeVisible

    // Pemilih lampiran: foto/video (photo picker sistem) atau file apa pun.
    val mediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        uri?.let {
            pendingAttachment = copyToCache(context, it, displayNameOf(context.contentResolver, it))
        }
    }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        uri?.let {
            pendingAttachment = copyToCache(context, it, displayNameOf(context.contentResolver, it))
        }
    }

    LaunchedEffect(messages.size, streaming) {
        if (messages.isNotEmpty() || streaming.isNotEmpty()) {
            listState.animateScrollToItem(maxOf(0, messages.size - 1))
        }
    }

    GlassBackground {
        Column(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                factory = { engine.webView },
                modifier = Modifier.size(1.dp),
            )
            // Bar atas kaca: avatar + nama akun + sisa token / kedaluwarsa.
            // statusBarsPadding() supaya tidak tertutup jam status bar (bug v0.3).
            GlassPanel(
                corner = 0.dp,
                strong = true,
                modifier = Modifier.fillMaxWidth().statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        IconButton(onClick = onBack, modifier = Modifier.pressScale()) {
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
                                else GlassColors.textSecondary,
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
            }
            if (currentId == null) {
                Text(
                    "Pilih thread di bawah, atau langsung ketik untuk memulai chat baru.",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = GlassColors.textSecondary,
                )
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(threads, key = { it.id }) { thread ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                                .animateItemPlacement(),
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
                    items(messages, key = { it.id }) { msg ->
                        AnimatedMessage(modifier = Modifier.animateItemPlacement()) { MessageBubble(msg) }
                    }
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
            // Lampiran yang dipilih, sebelum dikirim.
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
                            Icon(Icons.Default.Close, contentDescription = "Hapus lampiran")
                        }
                    }
                }
            }
            // Kolom input kaca — naik saat keyboard muncul, di atas nav bar saat tidak.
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
                    IconButton(onClick = { chatVm.newThread() }, modifier = Modifier.pressScale()) {
                        Icon(Icons.Default.Add, contentDescription = "Chat baru")
                    }
                    IconButton(
                        onClick = { showAttachPicker = true },
                        enabled = !generating,
                        modifier = Modifier.pressScale(),
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Lampirkan foto, video, atau file")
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
                        onClick = { chatVm.send(input, pendingAttachment); input = ""; pendingAttachment = null },
                        enabled = (input.isNotBlank() || pendingAttachment != null) && !generating,
                        modifier = Modifier.pressScale(),
                    ) {
                        Icon(Icons.Default.Send, contentDescription = "Kirim")
                    }
                }
            }
        }
    }

    if (showAttachPicker) {
        AlertDialog(
            onDismissRequest = { showAttachPicker = false },
            title = { Text("Lampirkan") },
            text = { Text("Foto atau video dari galeri, atau file apa pun dari HP.") },
            confirmButton = {
                TextButton(onClick = {
                    showAttachPicker = false
                    mediaLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }) { Text("Foto / Video") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAttachPicker = false
                    fileLauncher.launch("*/*")
                }) { Text("File") }
            },
        )
    }
}

/** Animasi kemunculan pesan: fade + membesar pelan dari 95%. */
@Composable
fun AnimatedMessage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = state,
        enter = fadeIn() + scaleIn(initialScale = 0.95f),
        modifier = modifier,
    ) { content() }
}

@Composable
private fun MessageBubble(msg: ChatMessageEntity) {
    val isUser = msg.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        GlassPanel(
            corner = 18.dp,
            strong = isUser,
            modifier = Modifier.fillMaxWidth(if (isUser) 0.88f else 1f),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                msg.attachmentUri?.let { uri ->
                    AttachmentView(uri = uri, type = msg.attachmentType, name = msg.attachmentName)
                }
                if (msg.content.isNotBlank()) {
                    Text(
                        text = msg.content,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
