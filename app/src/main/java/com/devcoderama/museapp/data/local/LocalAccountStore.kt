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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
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
    // P1-3: ID akun penuh (UUID 36 karakter). Dulu dipotong jadi 12 karakter
    // (take(12)) sehingga dua akun bisa kebetulan ber-ID sama.
    val id: String = UUID.randomUUID().toString(),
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
        val expMark = if (isExpired) (if (lang == "en") " — EXPIRED" else " — KEDALUWARSA") else ""
        return "${quota?.summary(lang) ?: (if (lang == "en") "Tokens left: —" else "Sisa token: —")} • Exp $expiryText$expMark"
    }
    /**
     * Kedaluwarsa lengkap "dd MMM yyyy HH:mm" (P2-2) — satu-satunya sumber
     * format kedaluwarsa di UI: dipakai subtitle daftar chat, sudut baris
     * akun, dan kartu akun, supaya tanggal + jam + tahun selalu lengkap
     * dan konsisten, bukan "HH:mm" saja atau tanpa tahun. "?" hanya kalau
     * expiresAtMillis null (saat ini tidak pernah terjadi: ada fallback
     * createdAt + 2 hari).
     */
    val expiryText: String
        get() = expiresAtMillis?.let {
            java.text.SimpleDateFormat("dd MMM yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it))
        } ?: "?"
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

    // P1-3: diisi loadAccounts() kalau ada ID lama yang dimigrasi; init
    // lalu menyimpan hasil migrasinya sekali. Harus dideklarasi sebelum
    // _accounts karena loadAccounts() dipanggil dari initializer itu.
    private var idsMigratedOnLoad = false

    private val _accounts = MutableStateFlow(loadAccounts())
    val accounts: StateFlow<List<LocalMuseAccount>> = _accounts.asStateFlow()

    private val _selectedId = MutableStateFlow(prefs.getString(KEY_SELECTED, null))
    val selectedId: StateFlow<String?> = _selectedId.asStateFlow()

    init {
        // P1-3: kalau load tadi memigrasi ID lama (pendek/duplikat), simpan
        // hasil migrasinya sekali supaya ID baru yang unik itu yang dipakai
        // seterusnya, bukan di-regenerate lagi di setiap start aplikasi.
        if (idsMigratedOnLoad) persist(_accounts.value)
    }

    /**
     * P1-3: akun yang sedang dipilih — HANYA akun yang tersimpan sebagai
     * pilihan DAN masih ada di daftar DAN masih aktif (enabled).
     *
     * Tidak ada lagi fallback diam-diam ke akun enabled pertama: kalau akun
     * yang dipilih di-disable atau dihapus, hasilnya null dan UI harus
     * menampilkan state "pilih akun" yang jelas, bukan tiba-tiba pindah
     * ke akun lain. ID pilihan yang usang sengaja tetap tersimpan di
     * [KEY_SELECTED] supaya pilihan pulih sendiri kalau akun itu
     * diaktifkan lagi.
     */
    val selectedAccount: LocalMuseAccount?
        get() {
            val id = _selectedId.value ?: return null
            return _accounts.value.firstOrNull { it.id == id && it.enabled }
        }

    private fun loadAccounts(): List<LocalMuseAccount> {
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        val decoded = runCatching { json.decodeFromString<List<LocalMuseAccount>>(raw) }.getOrDefault(emptyList())
        val migrated = migrateLegacyAccountIds(decoded)
        idsMigratedOnLoad = migrated.map { it.id } != decoded.map { it.id }
        return migrated
    }

    private fun persist(list: List<LocalMuseAccount>) {
        // P1-3: tegakkan invarian di setiap penulisan — daftar yang
        // tersimpan tidak pernah berisi ID duplikat/pendek, apa pun jalur
        // yang menulisnya (tambah akun, impor batch, dsb.).
        val clean = migrateLegacyAccountIds(list)
        prefs.edit().putString(KEY_ACCOUNTS, json.encodeToString(clean)).apply()
        _accounts.value = clean
    }

    /**
     * P1-3: hanya simpan pilihan yang valid. ID yang tidak ada di daftar
     * (mis. sisa dari data lama / ID yang sudah dihapus) dan ID akun yang
     * sedang nonaktif diabaikan — pilihan lama tetap apa adanya, jangan
     * menimpa dengan ID yang tidak bisa dipakai. `null` membersihkan pilihan.
     */
    fun select(id: String?) {
        if (id == null) {
            prefs.edit().remove(KEY_SELECTED).apply()
            _selectedId.value = null
            return
        }
        val target = _accounts.value.firstOrNull { it.id == id && it.enabled } ?: return
        prefs.edit().putString(KEY_SELECTED, target.id).apply()
        _selectedId.value = target.id
    }

    /** Dipanggil setelah login WebView berhasil / tempel cookie. */
    fun addFromCookies(label: String, cookies: Map<String, String>, expires: Map<String, Long> = emptyMap()): LocalMuseAccount {
        require(cookies.containsKey("hatch_sess")) {
            "Cookie wajib berisi hatch_sess — login dulu di muse.ai."
        }
        val acc = LocalMuseAccount(
            label = label.ifBlank { uniqueAutoLabel() },
            cookies = cookies,
            expires = expires.filterValues { it > 0 },
        )
        persist(_accounts.value + acc)
        // P1-3: pilih otomatis hanya kalau saat ini tidak ada akun yang
        // bisa dipakai (belum ada pilihan, atau pilihan lama menunjuk akun
        // yang sudah di-disable/dihapus). Jangan menimpa pilihan yang ada.
        if (selectedAccount == null) select(acc.id)
        return acc
    }

    fun addFromCookieText(label: String, cookieText: String): LocalMuseAccount =
        addFromCookies(label, parseCookieText(cookieText))

    /** Label otomatis "Akun N" yang belum dipakai akun mana pun. */
    private fun uniqueAutoLabel(): String {
        val used = _accounts.value.map { it.label }.toSet()
        var n = used.size + 1
        while ("Akun $n" in used) n++
        return "Akun $n"
    }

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
        // P1-3: kalau yang dihapus adalah akun yang sedang dipilih,
        // bersihkan pilihan — jangan diam-diam pindah ke akun lain.
        // UI lalu menampilkan state "pilih akun".
        if (_selectedId.value == id) select(null)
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

/**
 * P1-3: migrasi ID akun lama ke UUID penuh yang unik.
 *
 * Aturan: sebuah ID dipertahankan hanya kalau (a) bisa di-parse sebagai
 * UUID penuh (36 karakter) dan (b) belum dipakai akun lain di daftar.
 * ID yang kosong, pendek (mis. 12 karakter dari `take(12)` versi lama),
 * atau duplikat diganti UUID baru — kemunculan pertama dari sebuah ID
 * duplikat dipertahankan, kemunculan berikutnya diganti. Fungsi ini murni
 * (tidak menyentuh storage), jadi aman dipanggil dari load maupun dari
 * setiap penulisan, dan mudah di-unit-test.
 *
 * Catatan: ID baru TIDAK merambat ke `ChatThreadEntity.accountId` /
 * `GroupEntity.memberIds` yang merujuk ID lama (kolom itu hanya info —
 * thread lama tetap bisa dibuka dari daftar thread). Yang dijamin di sini:
 * tidak ada lagi dua akun dengan ID sama.
 */
fun migrateLegacyAccountIds(accounts: List<LocalMuseAccount>): List<LocalMuseAccount> {
    val seen = mutableSetOf<String>()
    return accounts.map { acc ->
        val valid = acc.id.isNotBlank() && runCatching { UUID.fromString(acc.id) }.isSuccess
        if (valid && seen.add(acc.id)) acc
        else {
            var fresh: String
            do {
                fresh = UUID.randomUUID().toString()
            } while (!seen.add(fresh))
            acc.copy(id = fresh)
        }
    }
}

/** Nama atribut cookie (bukan cookie) yang diabaikan saat parsing teks tempel. */
private val COOKIE_ATTRIBUTE_NAMES = setOf("expires", "max-age", "domain", "path", "samesite")

/**
 * Regex baris header cookie dari tab Network / cURL (case-insensitive).
 * - "Cookie: hatch_sess=...; hatch_vml=..." — huruf kecil "cookie:" juga
 *   cocok (gaya header HTTP/2), dan boleh dibungkus "-H '...'" / '--header "..."'.
 * - "Set-Cookie: hatch_sess=...; Path=/; ..." (header respons) — hanya
 *   pasangan pertama yang dipakai, sisanya atribut.
 * Kalau ada SATU SAJA baris seperti ini, HANYA baris-baris itu yang dipakai
 * sebagai sumber cookie: baris header lain (Host, User-Agent, Sec-CH-UA,
 * ...) diabaikan supaya tidak kepasarse jadi cookie (mis.
 * `Sec-CH-UA: "Chromium";v="135"` akan menghasilkan cookie palsu `v=135`
 * kalau ikut diurai sebagai teks biasa).
 */
private val NETWORK_COOKIE_LINE =
    Regex("""^\s*cookie\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)
private val NETWORK_SET_COOKIE_LINE =
    Regex("""^\s*set-cookie\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

/** Fallback perintah cURL satu baris, mis. `curl 'https://muse.ai/...' -H 'Cookie: a=1; b=2'`. */
private val NETWORK_COOKIE_CURL_INLINE =
    Regex("""["']\s*cookie\s*:\s*([^'"]+)["']""", RegexOption.IGNORE_CASE)

/** Kupas pembungkus cURL "-H '...'" / '--header "..."' dari satu baris. */
internal fun unwrapCurlHeader(line: String): String {
    val t = line.trim()
    val afterFlag = when {
        t.startsWith("-H ") || t.startsWith("-H\t") -> t.substring(2).trim()
        t.startsWith("--header ") || t.startsWith("--header\t") -> t.substring(8).trim()
        else -> return t
    }
    // Hanya buang sepasang kutip pembungkus kalau awal-akhirnya sama —
    // kutip di dalam value cookie tidak boleh ikut terpotong.
    if (afterFlag.length >= 2 &&
        (afterFlag.first() == '\'' || afterFlag.first() == '"') &&
        afterFlag.last() == afterFlag.first()
    ) {
        return afterFlag.substring(1, afterFlag.length - 1)
    }
    return afterFlag
}

/**
 * Kalau teks tempel berisi baris header jaringan (Cookie: / Set-Cookie:),
 * kembalikan teks cookie gabungan dari baris-baris itu saja; kalau tidak
 * ada, kembalikan null supaya pemanggil memakai jalur biasa (teks/JSON).
 */
internal fun extractNetworkCookieText(text: String): String? {
    val found = mutableListOf<String>()
    text.lines().forEach { rawLine ->
        val line = unwrapCurlHeader(rawLine)
        NETWORK_COOKIE_LINE.find(line)?.let { found += it.groupValues[1].trim() }
            ?: NETWORK_SET_COOKIE_LINE.find(line)?.let {
                // Set-Cookie: hanya pasangan pertama; atribut setelah ';'
                // diabaikan (pakai pemecah yang sadar tanda kutip).
                splitCookieSegments(it.groupValues[1])
                    .firstOrNull { seg -> seg.isNotBlank() }
                    ?.trim()?.let { first -> found += first }
            }
    }
    if (found.isEmpty() && !text.trimStart().startsWith("{")) {
        // Perintah cURL satu baris — tidak diawali '{', jadi tidak akan
        // menyambar JSON yang kebetulan berisi kata "cookie:".
        NETWORK_COOKIE_CURL_INLINE.find(text)?.let { found += it.groupValues[1].trim() }
    }
    return found.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

/**
 * Parser "a=1; b=2" / JSON — semantik sama seperti parse_cookie_text() di muse2api/app.py.
 * Format: teks `hatch_sess=...; hatch_vml=...` (satu baris) atau satu cookie per baris;
 * JSON `{"hatch_sess": "..."}` (boleh multi-baris / pretty-printed); baris kosong dan
 * komentar `# ...` diabaikan. Value dikutip ("..." / '...') dipertahankan utuh: `;` dan
 * `=` di dalam tanda kutip tidak memecah cookie. Atribut cookie (Path, Domain, Expires,
 * Max-Age, SameSite) bukan cookie dan diabaikan. Teks berawalan `{` tapi bukan JSON valid
 * menghasilkan map kosong, supaya pemanggil bisa melaporkan hatch_sess hilang.
 * Format header jaringan (tab Network / cURL) juga diterima: baris "Cookie: ..." /
 * "Set-Cookie: ..." (boleh dibungkus "-H '...'"), atau perintah cURL satu baris —
 * lihat [extractNetworkCookieText].
 */
fun parseCookieText(text: String): Map<String, String> {
    // Format header jaringan: kalau ada baris Cookie:/Set-Cookie:, HANYA
    // baris itu yang dipakai — baris header lain diabaikan. Kalau tidak
    // ada, jalur biasa (teks "a=1; b=2" / JSON) tetap jalan seperti dulu.
    val source = extractNetworkCookieText(text) ?: text
    val cleaned = source.lines()
        .filter { val t = it.trim(); t.isNotEmpty() && !t.startsWith("#") }
        .joinToString("\n")
        .trim()
    if (cleaned.isEmpty()) return emptyMap()
    if (cleaned.startsWith("{")) return parseCookieJson(cleaned)
    val out = linkedMapOf<String, String>()
    splitCookieSegments(cleaned).forEach { segment ->
        val p = segment.trim()
        if (p.isEmpty() || "=" !in p) return@forEach
        val eq = p.indexOf('=')
        val key = p.substring(0, eq).trim()
        if (key.isEmpty()) return@forEach
        if (key.lowercase() in COOKIE_ATTRIBUTE_NAMES) return@forEach
        out[key] = unquoteCookieValue(p.substring(eq + 1).trim())
    }
    return out
}

/** Pecah teks cookie pada ';' / baris baru, tapi bukan yang di dalam tanda kutip. */
internal fun splitCookieSegments(text: String): List<String> {
    val parts = mutableListOf<String>()
    val cur = StringBuilder()
    var quote: Char? = null
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (quote != null) {
            cur.append(c)
            if (c == '\\' && i + 1 < text.length) { cur.append(text[i + 1]); i += 2; continue }
            if (c == quote) quote = null
            i++
            continue
        }
        when (c) {
            '"', '\'' -> { quote = c; cur.append(c) }
            ';', '\n', '\r' -> { parts.add(cur.toString()); cur.clear() }
            else -> cur.append(c)
        }
        i++
    }
    parts.add(cur.toString())
    return parts
}

/** Lepas tanda kutip luar value ("..." / '...') dan unescape \", \', \\. */
internal fun unquoteCookieValue(value: String): String {
    val v = value.trim()
    if (v.length >= 2 && (v.first() == '"' || v.first() == '\'') && v.last() == v.first()) {
        val q = v.first()
        val inner = StringBuilder()
        var i = 1
        while (i < v.length - 1) {
            val c = v[i]
            if (c == '\\' && i + 1 < v.length - 1 && (v[i + 1] == q || v[i + 1] == '\\')) {
                inner.append(v[i + 1]); i += 2
            } else {
                inner.append(c); i++
            }
        }
        return inner.toString()
    }
    return v
}

/**
 * Parse objek JSON {"nama": "nilai", ...}; hanya nilai STRING yang dipakai.
 * PENYESUAIAN P1-8 (test jsonWithNonStringValue): nilai non-string (angka/bool/null/
 * objek/array) DILEWATI, bukan diubah jadi string — {"a":1} harus menghasilkan map
 * kosong. Kalau JSON-nya sendiri rusak -> map kosong.
 */
internal fun parseCookieJson(text: String): Map<String, String> {
    val map = runCatching { Json.decodeFromString<Map<String, JsonElement>>(text) }.getOrNull()
        ?: return emptyMap()
    val out = linkedMapOf<String, String>()
    map.forEach { (key, value) ->
        val primitive = value as? JsonPrimitive ?: return@forEach
        if (!primitive.isString) return@forEach
        out[key] = primitive.content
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
    if (weeklyUsed == null && extraUsed == null) return AccountQuota(raw = use.joinToString("\n").take(1000), weeklyReset = reset, plan = plan)
    return AccountQuota(
        weeklyUsedPct = weeklyUsed,
        extraTokensLeft = extraLeft,
        weeklyReset = reset,
        plan = plan,
        raw = use.joinToString("\n").take(1000),
    )
}

