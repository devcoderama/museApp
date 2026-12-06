package com.devcoderama.museapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devcoderama.museapp.data.local.AppDatabase
import com.devcoderama.museapp.data.local.ChatMessageEntity
import com.devcoderama.museapp.data.local.ChatThreadEntity
import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.muse.MuseChatRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ChatViewModel(
    private val repo: MuseChatRepository,
    private val store: LocalAccountStore,
    private val db: AppDatabase,
) : ViewModel() {

    val threads = db.chatDao().threads()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _currentThreadId = MutableStateFlow<String?>(null)
    val currentThreadId: StateFlow<String?> = _currentThreadId.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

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

    fun messages(threadId: String) = db.chatDao().messages(threadId)

    fun clearError() { _error.value = null }

    fun send(prompt: String) {
        val text = prompt.trim()
        if (text.isEmpty() || _isGenerating.value) return
        viewModelScope.launch {
            _isGenerating.value = true
            _error.value = null
            _streamingText.value = ""
            try {
                val isNew = _currentThreadId.value == null
                val threadId = _currentThreadId.value ?: run {
                    val thread = ChatThreadEntity(
                        title = text.take(40),
                        accountId = store.selectedAccount?.id,
                    )
                    db.chatDao().insertThread(thread)
                    _currentThreadId.value = thread.id
                    thread.id
                }
                if (isNew) repo.newThread()
                db.chatDao().insertMessage(
                    ChatMessageEntity(threadId = threadId, role = "user", content = text),
                )
                // Riwayat multi-turn sudah ada di thread web muse.ai — kirim
                // hanya prompt baru, dan simpan salinannya ke Room untuk dibaca offline.
                val sb = StringBuilder()
                repo.streamChat(text).collect { delta ->
                    sb.append(delta)
                    _streamingText.value = sb.toString()
                }
                val answer = sb.toString()
                if (answer.isNotBlank()) {
                    db.chatDao().insertMessage(
                        ChatMessageEntity(threadId = threadId, role = "assistant", content = answer),
                    )
                }
                db.chatDao().touchThread(threadId)
            } catch (e: Exception) {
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
