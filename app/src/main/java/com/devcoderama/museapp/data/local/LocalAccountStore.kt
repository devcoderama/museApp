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
/**
 * Kuota muse.ai satu akun, dibaca dari panel Settings web (General -> Usage),
 * port dari muse2api/engine.py quota() / _parse_quota():
 *   "Free plan / Weekly limit resets on Sep 30 / 1% used /
 *    Additional tokens / Never expires / 0% used (2B tokens left)"
 * Semua field nullable: null = belum pernah dicek, tampilkan "—" di UI.
 */
@Serializable
data class AccountQuota(
    val weeklyUsedPct: Double? = null,
    val extraTokensLeft: String? = null, // isi "(...)" sesudah "Additional tokens", mis. "2B tokens left"
    val weeklyReset: String? = null, // mis. "Sep 30"
    val plan: String? = null,
    val raw: String = "",
) {
    /** Teks ringkas untuk baris daftar chat: "Sisa token: 99% • Reset 30 Sep". */
    val summary: String get() = summary("id")

    /** Versi lokal dari [summary]: "id" = "Sisa token: …", "en" = "Tokens left: …". */
    fun summary(lang: String): String {
        val used = weeklyUsedPct
        val left = if (used != null) "${(100.0 - used).let { if (it == it.toInt().toDouble()) it.toInt().toString() else it.toString() }}%" else null
        val extra = extraTokensLeft?.let { " + $it" } ?: ""
        val reset = weeklyReset?.let { " • Reset $it" } ?: ""
        val label = if (lang == "en") "Tokens left" else "Sisa token"
        return if (left != null) "$label: $left$extra$reset" else "$label: —"
    }
}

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
    val quota: AccountQuota? = null,
    val quotaUpdatedAt: Long? = null,
) {
    /** Huruf awal untuk avatar lingkaran ala Telegram. */
    val initial: String get() = label.trim().firstOrNull()?.uppercase() ?: "M"
    /** Warna avatar deterministik dari label — akun yang sama selalu sama warnanya. */
    val avatarColorIndex: Int get() = (label.hashCode() and 0x7fffffff) % AVATAR_COLORS.size

    /** Baris bawah nama di daftar chat: sisa token + kedaluwarsa cookie. */
    val listSubtitle: String get() = listSubtitle("id")

    /** Versi lokal dari [listSubtitle]. */
    fun listSubtitle(lang: String): String {
        val exp = expiresAtMillis?.let {
            java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it))
        } ?: "?"
        val expMark = if (isExpired) (if (lang == "en") " — EXPIRED" else " — KEDALUWARSA") else ""
        return "${quota?.summary(lang) ?: (if (lang == "en") "Tokens left: —" else "Sisa token: —")} • Exp $exp$expMark"
    }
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

    fun updateQuota(id: String, quota: AccountQuota) {
        persist(_accounts.value.map {
            if (it.id == id) it.copy(quota = quota, quotaUpdatedAt = System.currentTimeMillis()) else it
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

/** Palet avatar ala Telegram (ARGB) — dipakai via avatarColorIndex. */
val AVATAR_COLORS: List<Long> = listOf(
    0xFF4E9BD8, 0xFF4CAF50, 0xFFE91E63, 0xFFFF9800,
    0xFF9C27B0, 0xFF00BCD4, 0xFF8BC34A, 0xFFF44336,
)

/**
 * Port muse2api/engine.py _parse_quota(): baca teks panel Settings
 * (General -> Usage). Mencari plan, "Weekly limit resets on ...",
 * persentase mingguan sebelum baris "Additional tokens", dan sisa token
 * tambahan di dalam "(...)". Mengembalikan quota kosong (found=false)
 * kalau tidak ada persentase yang valid.
 */
fun parseQuotaText(text: String): AccountQuota {
    val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return AccountQuota()
    val start = lines.indexOfFirst { it.lowercase() in listOf("usage", "用量", "使用量") }.let { if (it >= 0) it + 1 else 0 }
    val end = lines.indexOfFirst { it.lowercase() in listOf("language", "语言", "語言") }.let { if (it >= 0) it else lines.size }
    if (start >= end) return AccountQuota(raw = text.take(1000))
    val use = lines.subList(start, end)
    if (use.isEmpty()) return AccountQuota(raw = text.take(1000))
    val plan = use.firstOrNull { Regex(""".{1,60}?(?:\s+plan|計劃|计划|方案)""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
    val joined = use.joinToString("\n")
    val reset = Regex("""Weekly limit resets? on ([^\n]+)""", RegexOption.IGNORE_CASE).find(joined)?.groupValues?.getOrNull(1)?.trim()
    val extraAt = use.indexOfFirst { Regex("""^(?:(?:Additional|Extra)\s+tokens|(?:額外|额外)(?:的)?(?:符元|符記|代幣|代币|令牌|憑證|凭证|tokens))""", RegexOption.IGNORE_CASE).containsMatchIn(it) }.let { if (it >= 0) it else use.size }
    fun percentage(line: String): Double? {
        val m = Regex("""(\d+(?:\.\d+)?)\s*%\s*(?:used\b|已(?:使)?用)""", RegexOption.IGNORE_CASE).find(line)
            ?: Regex("""已(?:使)?用\s*(\d+(?:\.\d+)?)\s*%""").find(line)
            ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        return if (v in 0.0..100.0) v else null
    }
    val weeklyUsed = use.subList(0, extraAt).firstNotNullOfOrNull { percentage(it) }
    var extraLeft: String? = null
    var extraUsed: Double? = null
    for (ln in use.subList(extraAt, use.size)) {
        extraUsed = percentage(ln)
        if (extraUsed != null) {
            extraLeft = Regex("""\(([^)]+)\)""").find(ln)?.groupValues?.getOrNull(1)?.trim()
            break
        }
    }
    if (weeklyUsed == null && extraUsed == null) return AccountQuota(raw = use.joinToString("\n").take(1000))
    return AccountQuota(
        weeklyUsedPct = weeklyUsed,
        extraTokensLeft = extraLeft,
        weeklyReset = reset,
        plan = plan,
        raw = use.joinToString("\n").take(1000),
    )
}

