package com.devcoderama.museapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devcoderama.museapp.data.local.AppDatabase
import com.devcoderama.museapp.data.local.ChatMessageEntity
import com.devcoderama.museapp.data.local.ChatThreadEntity
import com.devcoderama.museapp.data.local.GroupEntity
import com.devcoderama.museapp.data.local.GroupMessageEntity
import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.muse.MuseChatRepository
import com.devcoderama.museapp.data.muse.MuseStreamTimeoutException
import com.devcoderama.museapp.data.muse.StreamPhase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ChatViewModel(
    private val repo: MuseChatRepository,
    private val store: LocalAccountStore,
    private val db: AppDatabase,
) : ViewModel() {

    val threads = db.chatDao().threads()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val groups = db.chatDao().groups()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _currentGroupId = MutableStateFlow<String?>(null)
    val currentGroupId: StateFlow<String?> = _currentGroupId.asStateFlow()

    private val _groupReplying = MutableStateFlow<String?>(null) // label akun yang sedang menjawab di grup
    val groupReplying: StateFlow<String?> = _groupReplying.asStateFlow()

    /** Buka chat 1:1 dengan akun tertentu (dari daftar chat ala Telegram). */
    fun openAccountChat(accountId: String) {
        store.select(accountId)
        _currentGroupId.value = null
        _currentThreadId.value = threads.value.firstOrNull { it.accountId == accountId }?.id
    }

    fun openGroup(groupId: String) {
        _currentGroupId.value = groupId
        _currentThreadId.value = null
    }

    fun groupMessages(groupId: String) = db.chatDao().groupMessages(groupId)

    fun createGroup(title: String, memberIds: List<String>) {
        if (memberIds.isEmpty()) return
        viewModelScope.launch {
            val group = GroupEntity(
                title = title.ifBlank { memberIds.mapNotNull { id -> store.accounts.value.firstOrNull { it.id == id }?.label }.joinToString(", ") },
                memberIdsJson = Json.encodeToString(memberIds),
            )
            db.chatDao().insertGroup(group)
            _currentGroupId.value = group.id
        }
    }

    fun addMember(group: GroupEntity, accountId: String) {
        viewModelScope.launch {
            val ids = (group.memberIds + accountId).distinct()
            db.chatDao().updateGroup(group.copy(memberIdsJson = Json.encodeToString(ids)))
        }
    }

    fun removeMember(group: GroupEntity, accountId: String) {
        viewModelScope.launch {
            val ids = group.memberIds - accountId
            db.chatDao().updateGroup(group.copy(memberIdsJson = Json.encodeToString(ids)))
        }
    }

    fun deleteGroup(id: String) {
        viewModelScope.launch {
            db.chatDao().deleteGroup(id)
            if (_currentGroupId.value == id) _currentGroupId.value = null
        }
    }

    /** Kirim ke grup: pesan user sekali, lalu tiap anggota Muse menjawab bergiliran. */
    fun sendGroup(prompt: String, attachment: Attachment? = null) {
        val text = prompt.trim()
        val groupId = _currentGroupId.value ?: return
        if ((text.isEmpty() && attachment == null) || _isGenerating.value) return
        viewModelScope.launch {
            _isGenerating.value = true
            _error.value = null
            try {
                val group = db.chatDao().groupById(groupId) ?: return@launch
                db.chatDao().insertGroupMessage(
                    GroupMessageEntity(
                        groupId = groupId, senderId = "user", senderLabel = "Kamu", role = "user", content = text,
                        attachmentUri = attachment?.uri?.toString(),
                        attachmentType = attachment?.type,
                        attachmentName = attachment?.name,
                    ),
                )
                repo.sendToGroup(group, text, attachment) { member, answer ->
                    _groupReplying.value = member.label
                    db.chatDao().insertGroupMessage(
                        GroupMessageEntity(groupId = groupId, senderId = member.id, senderLabel = member.label, role = "assistant", content = answer),
                    )
                }
                db.chatDao().touchGroup(groupId)
            } catch (e: Exception) {
                _error.value = e.message ?: "Chat grup gagal"
            } finally {
                _isGenerating.value = false
                _groupReplying.value = null
            }
        }
    }

    private val _currentThreadId = MutableStateFlow<String?>(null)
    val currentThreadId: StateFlow<String?> = _currentThreadId.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    /** Fase streaming engine (P0-3) — dibaca layar untuk status/log. */
    val streamPhase: StateFlow<StreamPhase> get() = repo.streamPhase

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun selectThread(id: String?) { _currentThreadId.value = id }

    fun newThread() {
        _currentThreadId.value = null
        viewModelScope.launch {
            runCatching { repo.newThread() }.onFailure { _error.value = it.message }
        }
    }

    fun messages(threadId: String?): Flow<List<ChatMessageEntity>> =
        // threadId null (belum ada thread dipilih) -> flow kosong yang stabil,
        // supaya pemanggil bisa collectAsState tanpa if/else (P0-5).
        threadId?.let { db.chatDao().messages(it) } ?: flowOf(emptyList())

    fun clearError() { _error.value = null }

    fun send(prompt: String, attachment: Attachment? = null) {
        val text = prompt.trim()
        if ((text.isEmpty() && attachment == null) || _isGenerating.value) return
        viewModelScope.launch {
            _isGenerating.value = true
            _error.value = null
            _streamingText.value = ""
            try {
                val isNew = _currentThreadId.value == null
                val threadId = _currentThreadId.value ?: run {
                    val thread = ChatThreadEntity(
                        title = text.ifBlank { attachment?.name ?: "Lampiran" }.take(40),
                        accountId = store.selectedAccount?.id,
                    )
                    db.chatDao().insertThread(thread)
                    _currentThreadId.value = thread.id
                    thread.id
                }
                if (isNew) repo.newThread()
                db.chatDao().insertMessage(
                    ChatMessageEntity(
                        threadId = threadId, role = "user", content = text,
                        attachmentUri = attachment?.uri?.toString(),
                        attachmentType = attachment?.type,
                        attachmentName = attachment?.name,
                    ),
                )
                // Riwayat multi-turn sudah ada di thread web muse.ai — kirim
                // hanya prompt baru, dan simpan salinannya ke Room untuk dibaca offline.
                // streamChat meng-emit snapshot lengkap jawaban (P0-3):
                // ganti teks streaming, jangan ditempel — kalau tidak,
                // revisi jawaban Muse akan tampil dua kali di bubble.
                val sb = StringBuilder()
                repo.streamChat(text, attachment).collect { fullText ->
                    sb.setLength(0)
                    sb.append(fullText)
                    _streamingText.value = fullText
                }
                val answer = sb.toString()
                if (answer.isNotBlank()) {
                    db.chatDao().insertMessage(
                        ChatMessageEntity(threadId = threadId, role = "assistant", content = answer),
                    )
                }
                db.chatDao().touchThread(threadId)
            } catch (e: Exception) {
                // Timeout total (P0-3): jawaban parsial tetap disimpan ke
                // Room, jangan dibuang — user tetap bisa membacanya.
                val partial = (e as? MuseStreamTimeoutException)?.partialText.orEmpty()
                val tid = _currentThreadId.value
                if (partial.isNotBlank() && tid != null) {
                    db.chatDao().insertMessage(
                        ChatMessageEntity(threadId = tid, role = "assistant", content = partial),
                    )
                    db.chatDao().touchThread(tid)
                }
                _error.value = e.message ?: "Chat gagal"
            } finally {
                _isGenerating.value = false
                _streamingText.value = ""
            }
        }
    }

    fun deleteThread(id: String) {
        viewModelScope.launch {
            db.chatDao().deleteThread(id)
            if (_currentThreadId.value == id) _currentThreadId.value = null
        }
    }
}
