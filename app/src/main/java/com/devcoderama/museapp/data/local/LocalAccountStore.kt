package com.devcoderama.museapp.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Akun Muse lokal — TIDAK ADA SERVER.
 *
 * Satu akun = satu set cookie muse.ai yang disimpan TERENKRIPSI di HP ini
 * (EncryptedSharedPreferences, AES256-GCM). Cookie tidak pernah dikirim ke
 * mana pun kecuali https://muse.ai itu sendiri.
 *
 * Cookie inti (lihat muse2api/engine.py): hatch_sess wajib ada; hatch_vml
 * menentukan masa hidup sesi (±2 hari, tidak diperpanjang oleh pemakaian).
 * Kalau hatch_vml tidak ada expiry-nya, perkirakan import + 2 hari.
 */
@Serializable
data class LocalMuseAccount(
    val id: String = UUID.randomUUID().toString().take(12),
    val label: String,
    val cookies: Map<String, String> = emptyMap(),
    val expires: Map<String, Long> = emptyMap(),
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long? = null,
    val useCount: Int = 0,
    val ok: Boolean? = null, // true=sehat, false=rusak, null=belum dicek
    val note: String = "",
) {
    val expiresAtMillis: Long?
        get() {
            val vml = expires["hatch_vml"]?.takeIf { it > 0 }?.times(1000)
            if (vml != null) return vml
            val earliest = expires.values.filter { it > 0 }.minOrNull()?.times(1000)
            return earliest ?: (createdAt + 2L * 24 * 3600 * 1000)
        }
    val isExpired: Boolean get() = (expiresAtMillis ?: Long.MAX_VALUE) <= System.currentTimeMillis()
}

class LocalAccountStore(context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "museapp_local_accounts",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private val _accounts = MutableStateFlow(loadAccounts())
    val accounts: StateFlow<List<LocalMuseAccount>> = _accounts.asStateFlow()

    private val _selectedId = MutableStateFlow(prefs.getString(KEY_SELECTED, null))
    val selectedId: StateFlow<String?> = _selectedId.asStateFlow()

    val selectedAccount: LocalMuseAccount?
        get() = _accounts.value.firstOrNull { it.id == _selectedId.value }
            ?: _accounts.value.firstOrNull { it.enabled }

    private fun loadAccounts(): List<LocalMuseAccount> {
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<LocalMuseAccount>>(raw) }.getOrDefault(emptyList())
    }

    private fun persist(list: List<LocalMuseAccount>) {
        prefs.edit().putString(KEY_ACCOUNTS, json.encodeToString(list)).apply()
        _accounts.value = list
    }

    fun select(id: String?) {
        if (id == null) prefs.edit().remove(KEY_SELECTED).apply()
        else prefs.edit().putString(KEY_SELECTED, id).apply()
        _selectedId.value = id
    }

    /** Dipanggil setelah login WebView berhasil / tempel cookie. */
    fun addFromCookies(label: String, cookies: Map<String, String>, expires: Map<String, Long> = emptyMap()): LocalMuseAccount {
        require(cookies.containsKey("hatch_sess")) {
            "Cookie wajib berisi hatch_sess — login dulu di muse.ai."
        }
        val acc = LocalMuseAccount(
            label = label.ifBlank { "muse-${System.currentTimeMillis() % 10000}" },
            cookies = cookies,
            expires = expires.filterValues { it > 0 },
        )
        persist(_accounts.value + acc)
        if (_selectedId.value == null) select(acc.id)
        return acc
    }

    fun addFromCookieText(label: String, cookieText: String): LocalMuseAccount =
        addFromCookies(label, parseCookieText(cookieText))

    fun updateCookies(id: String, cookies: Map<String, String>, expires: Map<String, Long>) {
        persist(_accounts.value.map {
            if (it.id == id) it.copy(cookies = cookies, expires = expires.filterValues { v -> v > 0 }) else it
        })
    }

    fun mark(id: String, ok: Boolean?, note: String = "") {
        persist(_accounts.value.map {
            if (it.id == id) it.copy(ok = ok, note = note.take(200)) else it
        })
    }

    fun setEnabled(id: String, enabled: Boolean) {
        persist(_accounts.value.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun rename(id: String, label: String) {
        persist(_accounts.value.map { if (it.id == id) it.copy(label = label) else it })
    }

    fun delete(id: String) {
        persist(_accounts.value.filter { it.id != id })
        if (_selectedId.value == id) select(_accounts.value.firstOrNull { it.enabled }?.id)
    }

    fun touchUsed(id: String) {
        persist(_accounts.value.map {
            if (it.id == id) it.copy(lastUsedAt = System.currentTimeMillis(), useCount = it.useCount + 1) else it
        })
    }

    companion object {
        private const val KEY_ACCOUNTS = "accounts_json"
        private const val KEY_SELECTED = "selected_id"
    }
}

/** Parser "a=1; b=2" / JSON — semantik sama seperti parse_cookie_text() di muse2api/app.py. */
fun parseCookieText(text: String): Map<String, String> {
    val t = text.trim()
    if (t.startsWith("{")) {
        runCatching {
            val map = Json.decodeFromString<Map<String, String>>(t)
            if (map.isNotEmpty()) return map
        }
    }
    val out = linkedMapOf<String, String>()
    t.split(';', '\n').forEach { part ->
        val p = part.trim()
        if ("=" !in p) return@forEach
        val (k, v) = p.split("=", limit = 2)
        if (k.isNotBlank()) out[k.trim()] = v.trim()
    }
    return out
}
