@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.devcoderama.museapp.ui.screens
import androidx.compose.foundation.ExperimentalFoundationApi

import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.devcoderama.museapp.data.local.ChatMessageEntity
import com.devcoderama.museapp.data.muse.MuseChatRepository
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.Attachment
import com.devcoderama.museapp.ui.ChatViewModel
import com.devcoderama.museapp.ui.copyToCache
import com.devcoderama.museapp.ui.displayNameOf
import com.devcoderama.museapp.ui.components.AttachmentView
import com.devcoderama.museapp.ui.components.Avatar
import com.devcoderama.museapp.ui.components.GlassBackground
import com.devcoderama.museapp.ui.components.GlassPanel
import com.devcoderama.museapp.ui.i18n.S
import com.devcoderama.museapp.ui.theme.GlassColors
import kotlinx.coroutines.launch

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
    val currentThread by chatVm.currentThread.collectAsState()
    val streaming by chatVm.streamingText.collectAsState()
    val generating by chatVm.isGenerating.collectAsState()
    val error by chatVm.error.collectAsState()
    val accounts by accountsVm.accounts.collectAsState()
    val selectedId by accountsVm.selectedId.collectAsState()
    // P1-3: akun aktif HANYA akun yang diminta route / dipilih DAN masih
    // aktif. Tanpa fallback ke akun enabled lain: kalau tidak ada akun yang
    // bisa dipakai, activeAccount null dan bar atas menampilkan state
    // "pilih akun" (bukan tiba-tiba memakai akun lain).
    val activeAccount = accounts.firstOrNull { it.id == (accountId ?: selectedId) }?.takeIf { it.enabled }

    // Engine WebView dibuat sekali di MuseApp.onCreate dan hidup selama
    // aplikasi; layar ini hanya menampilkannya (1dp, tersembunyi) — tidak
    // membuat atau menghancurkan engine sendiri.
    val context = LocalContext.current
    val engineWebView = repo.engine?.webView

    // Satu flow yang stabil, di-collect tanpa syarat (P0-5): messages(null)
    // mengembalikan flow kosong, jadi tidak ada lagi collectAsState di
    // dalam if/else yang melanggar aturan hook Compose.
    val messages by chatVm.messages(currentId).collectAsState(initial = emptyList())
    var input by remember { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<Attachment?>(null) }
    var showAttachPicker by remember { mutableStateOf(false) }
    val s = S
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Jumlah item di LazyColumn pesan: pesan Room + 1 item bubble streaming
    // (saat ada) + 1 item spinner (saat generating tapi belum ada streaming).
    val totalItems = messages.size +
        (if (streaming.isNotEmpty()) 1 else 0) +
        (if (generating && streaming.isEmpty()) 1 else 0)
    // Indeks terakhir yang terlihat di layar. derivedStateOf supaya
    // pembacaan layoutInfo tidak memicu recomposition di tiap frame scroll.
    val lastVisibleIndex by remember {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
    }
    // "Dekat bawah" = 3 item terakhir terlihat (toleransi 3 item sebelum
    // item terakhir). Daftar kosong dianggap di bawah.
    val isNearBottom = totalItems == 0 || (lastVisibleIndex ?: -1) >= totalItems - 4
    // Tombol "ke bawah" hanya muncul saat user jauh dari bawah.
    val showScrollDown = currentId != null && totalItems > 0 && !isNearBottom
    // Thread yang sudah sekali dilompat ke bawah saat dibuka. Direset
    // saat tidak ada thread dipilih, jadi membuka thread — termasuk
    // thread yang sama setelah ditutup — selalu mulai dari pesan terbaru.
    var scrolledThreadId by remember { mutableStateOf<String?>(null) }

    // Pemilih lampiran: foto/video (photo picker sistem) atau file apa pun.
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

    // Auto-scroll hanya kalau user sudah di dekat bawah (P0-5). Kalau user
    // sedang scroll ke atas membaca pesan lama, posisi scroll dibiarkan —
    // delta streaming tiap 60ms tidak lagi menarik layar paksa ke bawah.
    // Target scroll = totalItems - 1: saat streaming aktif, item streaming
    // adalah item tambahan setelah messages, jadi targetnya messages.size
    // (bukan messages.size - 1).
    LaunchedEffect(currentId, messages.size, streaming) {
        if (currentId == null) {
            scrolledThreadId = null
            return@LaunchedEffect
        }
        if (messages.isEmpty() && streaming.isEmpty()) return@LaunchedEffect
        // Thread baru dibuka: lompat langsung ke bawah sekali (tanpa animasi),
        // begitu pesannya termuat — tidak tergantung posisi scroll sebelumnya.
        if (scrolledThreadId != currentId) {
            listState.scrollToItem(maxOf(0, totalItems - 1))
            scrolledThreadId = currentId
            return@LaunchedEffect
        }
        if (isNearBottom) {
            listState.animateScrollToItem(maxOf(0, totalItems - 1))
        }
    }

    GlassBackground {
        Column(modifier = Modifier.fillMaxSize()) {
            engineWebView?.let { wv ->
                AndroidView(
                    factory = { wv },
                    modifier = Modifier.size(1.dp),
                )
            }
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
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.ArrowBack, contentDescription = s["back"])
                        }
                    }
                    if (activeAccount != null) {
                        Avatar(label = activeAccount.label, colorIndex = activeAccount.avatarColorIndex, size = 40.dp)
                        androidx.compose.foundation.layout.Spacer(modifier = Modifier.size(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(activeAccount.label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            Text(
                                activeAccount.listSubtitle(s.language),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (activeAccount.isExpired) MaterialTheme.colorScheme.error
                                else GlassColors.textSecondary,
                            )
                        }
                    } else {
                        // P1-3: bedakan "belum ada akun sama sekali" dengan
                        // "ada akun, tapi tidak ada yang dipilih/aktif".
                        Text(
                            if (accounts.isEmpty()) s["no_account_chat"] else s["no_account_selected"],
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
            if (currentId == null) {
                Text(
                    s["no_thread_hint"],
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
                            IconButton(onClick = { chatVm.selectThread(thread.id) }) { Text(s["open"]) }
                            IconButton(onClick = { chatVm.deleteThread(thread.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = s["delete_thread"])
                            }
                        }
                    }
                }
            } else {
                // P0-4: thread lama (dibuat sebelum webThreadId disimpan) tidak
                // punya konteks web — Muse menjawab sebagai percakapan baru.
                // Banner kecil yang jujur soal itu, chat tetap diizinkan.
                if (currentThread?.webThreadId == null) {
                    GlassPanel(
                        corner = 12.dp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            s["legacy_thread_banner"],
                            style = MaterialTheme.typography.bodySmall,
                            color = GlassColors.textSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
                // Box agar tombol "ke bawah" bisa mengambang di atas daftar pesan.
                Box(modifier = Modifier.weight(1f)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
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
                    // Tombol "↓ ke bawah" (P0-5): muncul hanya saat user jauh
                    // dari bawah, supaya bisa kembali ke pesan terbaru tanpa
                    // harus scroll manual. Warna kaca, mengikuti tema gelap.
                    if (showScrollDown) {
                        SmallFloatingActionButton(
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem(maxOf(0, totalItems - 1))
                                }
                            },
                            modifier = Modifier.align(Alignment.BottomEnd)
                                .padding(end = 8.dp, bottom = 8.dp),
                            containerColor = GlassColors.surfaceStrong,
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = s["scroll_to_bottom"],
                            )
                        }
                    }
                }
            }
            error?.let {
                Text(s["error_prefix", it], color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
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
                            Icon(Icons.Default.Close, contentDescription = s["remove_attachment"])
                        }
                    }
                }
            }
            // Kolom input kaca — naik saat keyboard muncul, di atas nav bar saat tidak.
            // Padding TANPA syarat: imePadding() = 0 saat keyboard tertutup
            // dan = tinggi keyboard saat terbuka; navigationBarsPadding()
            // menutupi nav bar saat keyboard tertutup. Pola lama
            // (if (imeVisible) ...) rapuh: isImeVisible bisa tetap false
            // padahal keyboard sudah tampil, sehingga kolom input tertinggal
            // di balik keyboard (bug 2026-12-07).
            GlassPanel(
                corner = 0.dp,
                strong = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { chatVm.newThread() }) {
                        Icon(Icons.Default.Add, contentDescription = s["new_chat"])
                    }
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
                        placeholder = { Text(s["input_hint"]) },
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
                            onClick = { chatVm.send(input, pendingAttachment); input = ""; pendingAttachment = null },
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
            text = { Text(s["attach_text"]) },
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
