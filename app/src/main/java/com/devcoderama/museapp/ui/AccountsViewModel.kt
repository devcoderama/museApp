package com.devcoderama.museapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.local.LocalMuseAccount
import com.devcoderama.museapp.data.muse.MuseChatRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AccountsViewModel(
    private val store: LocalAccountStore,
    private val repo: MuseChatRepository,
) : ViewModel() {

    val accounts: StateFlow<List<LocalMuseAccount>> = store.accounts
    val selectedId: StateFlow<String?> = store.selectedId

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun clearMessage() { _message.value = null }

    fun selectAccount(id: String?) {
        if (id == null) {
            store.select(null)
            return
        }
        val acc = store.accounts.value.firstOrNull { it.id == id } ?: return
        // P1-3: akun nonaktif tidak bisa dipilih — jangan diam-diam pindah
        // WebView ke akun itu, dan jangan simpan pilihannya. Beri tahu user.
        if (!acc.enabled) {
            _message.value = "Akun '${acc.label}' nonaktif — aktifkan dulu sebelum memilih."
            return
        }
        store.select(id)
        // Pindah akun berikutnya akan diterapkan saat chat berikutnya
        // (WebView di-set ulang cookie-nya di MuseChatRepository.switchTo).
        viewModelScope.launch {
            runCatching { repo.switchTo(acc) }
                .onFailure { _message.value = it.message }
        }
    }

    /** Dipanggil setelah login WebView berhasil / setelah tempel cookie. */
    fun addFromCookies(label: String, cookies: Map<String, String>, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            _loading.value = true
            runCatching { store.addFromCookies(label, cookies) }
                .onSuccess {
                    _message.value = "Akun '${it.label}' ditambahkan (lokal, di HP ini saja)."
                    onDone(true)
                }
                .onFailure { _message.value = it.message; onDone(false) }
            _loading.value = false
        }
    }

    fun addFromCookieText(label: String, cookieText: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            _loading.value = true
            runCatching { store.addFromCookieText(label, cookieText) }
                .onSuccess {
                    _message.value = "Akun '${it.label}' ditambahkan."
                    onDone(true)
                }
                .onFailure { _message.value = it.message; onDone(false) }
            _loading.value = false
        }
    }

    fun addBatch(batchText: String) {
        viewModelScope.launch {
            var added = 0
            batchText.lines().forEach { line ->
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) return@forEach
                val label = if ("|" in t && "=" !in t.substringBefore("|")) t.substringBefore("|").trim() else ""
                val body = if (label.isNotEmpty()) t.substringAfter("|") else t
                runCatching { store.addFromCookieText(label, body) }.onSuccess { added++ }
            }
            _message.value = "Ditambahkan $added akun."
        }
    }

    fun setEnabled(account: LocalMuseAccount, enabled: Boolean) = store.setEnabled(account.id, enabled)

    fun delete(account: LocalMuseAccount) = store.delete(account.id)

    /** Perbarui sisa token akun dari panel Settings web muse.ai (memakai engine WebView level aplikasi). */
    fun refreshQuota(account: LocalMuseAccount) {
        viewModelScope.launch {
            _loading.value = true
            runCatching { repo.refreshQuota(account, force = true) }
                .onSuccess { quota ->
                    _message.value = if (quota != null) "✅ ${account.label}: ${quota.summary}"
                    else "❌ ${account.label}: panel kuota tidak terbaca — coba lagi nanti."
                }
                .onFailure { _message.value = it.message }
            _loading.value = false
        }
    }

    /** Tes via GET /api/session langsung ke muse.ai (tanpa WebView). */
    fun test(account: LocalMuseAccount) {
        viewModelScope.launch {
            _loading.value = true
            runCatching { repo.testAccount(account) }
                .onSuccess { res ->
                    _message.value = if (res.ok) "✅ ${account.label}: sesi valid (VM: ${res.vmState ?: "?"})"
                    else "❌ ${account.label}: ${res.message ?: "sesi tidak assigned (${res.status}) — login ulang."}"
                }
                .onFailure { _message.value = it.message }
            _loading.value = false
        }
    }
}
