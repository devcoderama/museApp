package com.devcoderama.museapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.local.LocalMuseAccount
import com.devcoderama.museapp.data.local.parseCookieText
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
            _loading.value = true
            var added = 0
            val failed = mutableListOf<String>()
            val usedLabels = store.accounts.value.map { it.label }.toMutableSet()
            splitBatchEntries(batchText).forEach { (lineNo, raw) ->
                val (label, body) = splitBatchLabel(raw)
                val cookies = parseCookieText(body)
                // Label mungkin bukan label: kalau bodi tanpa label saja yang
                // mengandung hatch_sess (mis. '|' di dalam value cookie),
                // pakai seluruh baris sebagai cookie dengan label otomatis.
                val (finalLabel, finalCookies) = if (!cookies.containsKey("hatch_sess") && label.isNotEmpty()) {
                    val whole = parseCookieText(raw)
                    if (whole.containsKey("hatch_sess")) "" to whole else label to cookies
                } else {
                    label to cookies
                }
                if (!finalCookies.containsKey("hatch_sess")) {
                    failed.add("Baris $lineNo${labelDisplay(finalLabel)} — tidak ada hatch_sess")
                    return@forEach
                }
                val accountLabel = finalLabel.ifBlank { nextAutoLabel(usedLabels) }
                runCatching { store.addFromCookies(accountLabel, finalCookies) }
                    .onSuccess { added++; usedLabels += it.label }
                    .onFailure { failed.add("Baris $lineNo${labelDisplay(accountLabel)} — ${it.message ?: "gagal ditambahkan"}") }
            }
            _message.value = buildBatchSummary(added, failed)
            _loading.value = false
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

/** Satu entri batch: nomor baris awal + teks mentah (bisa JSON multi-baris). */
internal data class BatchEntry(val lineNo: Int, val text: String)

/**
 * Pecah teks batch jadi entri per akun. Satu akun = satu baris; entri JSON
 * yang membentang beberapa baris digabung sampai kurung kurawalnya seimbang.
 * Baris kosong dan komentar `# ...` di luar JSON dilewati.
 */
internal fun splitBatchEntries(batchText: String): List<BatchEntry> {
    val entries = mutableListOf<BatchEntry>()
    val current = StringBuilder()
    var startLine = 0
    var depth = 0
    var inString = false
    var escaped = false
    fun flush() {
        val text = current.toString().trim()
        if (text.isNotEmpty()) entries.add(BatchEntry(startLine, text))
        current.clear()
        depth = 0
    }
    batchText.lines().forEachIndexed { index, rawLine ->
        val lineNo = index + 1
        val trimmed = rawLine.trim()
        if (depth == 0 && (trimmed.isEmpty() || trimmed.startsWith("#"))) return@forEachIndexed
        if (current.isEmpty()) startLine = lineNo
        if (current.isNotEmpty()) current.append('\n')
        current.append(rawLine)
        for (ch in rawLine) {
            if (escaped) { escaped = false; continue }
            when {
                ch == '\\' && inString -> escaped = true
                ch == '"' -> inString = !inString
                !inString && ch == '{' -> depth++
                !inString && ch == '}' -> depth--
            }
        }
        if (depth <= 0) flush()
    }
    flush()
    return entries
}

/** "label | cookie..." -> (label, body), dipisah di '|' pertama saja. Label boleh mengandung '=' atau spasi. Tanpa '|' -> ("", baris). */
internal fun splitBatchLabel(line: String): Pair<String, String> {
    val idx = line.indexOf('|')
    if (idx < 0) return "" to line.trim()
    return line.substring(0, idx).trim() to line.substring(idx + 1).trim()
}

/** "Akun N" pertama yang belum dipakai (dipakai + dicatat ke [used]). */
internal fun nextAutoLabel(used: MutableSet<String>): String {
    var n = used.size + 1
    while ("Akun $n" in used) n++
    val label = "Akun $n"
    used += label
    return label
}

internal fun labelDisplay(label: String): String = if (label.isBlank()) "" else " \"$label\""

/** Ringkasan "Berhasil X, gagal Y: ..." dengan nama baris yang gagal. */
internal fun buildBatchSummary(added: Int, failed: List<String>): String {
    if (failed.isEmpty()) return "Berhasil $added, gagal 0."
    val shown = failed.take(5)
    val rest = if (failed.size > shown.size) " … dan ${failed.size - shown.size} gagal lainnya" else ""
    return "Berhasil $added, gagal ${failed.size}: ${shown.joinToString("; ")}$rest"
}
