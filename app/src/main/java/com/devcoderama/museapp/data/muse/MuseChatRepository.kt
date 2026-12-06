package com.devcoderama.museapp.data.muse

import com.devcoderama.museapp.data.local.AccountQuota
import com.devcoderama.museapp.data.local.AppDatabase
import com.devcoderama.museapp.data.local.ChatMessageEntity
import com.devcoderama.museapp.data.local.ChatThreadEntity
import com.devcoderama.museapp.data.local.GroupEntity
import com.devcoderama.museapp.data.local.GroupMessageEntity
import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.local.LocalMuseAccount
import com.devcoderama.museapp.data.local.parseQuotaText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Orkestrasi chat lokal: akun (cookie terenkripsi) + sesi HTTP + WebView.
 *
 * - Satu akun aktif dalam satu waktu (batasan CookieManager, lihat MuseWebEngine).
 * - Sebelum chat pertama per akun (atau >10 menit sejak renew terakhir),
 *   panggil /api/session dulu — ini yang memperbarui cookie hasil rotasi dan
 *   membangunkan VM cloud muse.ai, persis ensure_page() di engine.py.
 * - Riwayat multi-turn TIDAK dikirim ulang sebagai JSON: thread web muse.ai
 *   sendiri yang menyimpan riwayat. Kirim hanya prompt baru per giliran.
 *   Thread baru = navigasi ke /thread/new.
 */
class MuseChatRepository(
    private val store: LocalAccountStore,
    private val db: AppDatabase,
    private val sessionApi: MuseSessionApi = MuseSessionApi(),
    private val quotaApi: MuseQuotaApi = MuseQuotaApi(),
) {
    var engine: MuseWebEngine? = null
        private set

    /**
     * Fase streaming engine saat ini (P0-3: WAITING_FIRST / STREAMING /
     * DONE / TIMEOUT). Kalau engine belum di-attach, fasenya IDLE.
     */
    private val idlePhase = MutableStateFlow(StreamPhase.IDLE)
    val streamPhase: StateFlow<StreamPhase> get() = engine?.streamPhase ?: idlePhase

    private var engineAccountId: String? = null
    private var lastRenewAt: Map<String, Long> = emptyMap()

    fun attachEngine(e: MuseWebEngine) {
        engine = e
    }

    /**
     * Engine dibuat sekali di MuseApp.onCreate dan di-attach ke repo sebelum
     * layar mana pun tampil — jadi null di sini berarti WebView benar-benar
     * gagal dibuat di level aplikasi, bukan karena user belum membuka tab
     * Chat. Pesan error menjelaskan itu (dan cara pulih: buka ulang aplikasi).
     */
    private fun requireEngine(): MuseWebEngine =
        engine ?: throw MuseEngineException(
            "Engine WebView gagal dibuat saat aplikasi dibuka — coba tutup lalu buka lagi aplikasi.",
        )

    val currentAccount: LocalMuseAccount? get() = store.selectedAccount

    // ---------- Akses data lokal (P2-6) ----------
    // Satu-satunya jalur ViewModel ke Room: ViewModel tidak lagi memegang
    // DAO / AppDatabase — semua baca-tulis thread, pesan, dan grup lewat
    // sini. Tiap metode hanya meneruskan ke ChatDao tanpa logika tambahan,
    // supaya perilaku penyimpanan (termasuk transaksi insertThreadWithMessage)
    // tidak berubah sedikit pun. Pengecualian yang disengaja: TIDAK ada
    // .reversed() di sini — DAO latestMessages mengembalikan DESC dan
    // ViewModel membalikkannya sendiri ke ASC seperti sebelumnya.

    /** Daftar thread 1:1 (Flow) — dipakai ChatViewModel.threads. */
    fun threads(): Flow<List<ChatThreadEntity>> = db.chatDao().threads()

    /** Daftar grup (Flow) — dipakai ChatViewModel.groups. */
    fun groups(): Flow<List<GroupEntity>> = db.chatDao().groups()

    suspend fun threadById(threadId: String): ChatThreadEntity? = db.chatDao().threadById(threadId)

    suspend fun groupById(groupId: String): GroupEntity? = db.chatDao().groupById(groupId)

    /** Pesan satu thread (Flow) — null threadId ditangani ViewModel dengan flow kosong. */
    fun messages(threadId: String): Flow<List<ChatMessageEntity>> = db.chatDao().messages(threadId)

    /** Pesan satu grup (Flow). */
    fun groupMessages(groupId: String): Flow<List<GroupMessageEntity>> = db.chatDao().groupMessages(groupId)

    /** Pesan terakhir satu thread (DESC LIMIT 1) — pratinjau daftar chat (P2-2). */
    suspend fun lastMessage(threadId: String): ChatMessageEntity? = db.chatDao().lastMessage(threadId)

    /** Pesan terakhir semua thread satu akun (join, DESC LIMIT 1) — dipakai lastMessageByAccount (P2-2). */
    suspend fun lastMessageForAccount(accountId: String): ChatMessageEntity? = db.chatDao().lastMessageForAccount(accountId)

    /** Pesan terakhir satu grup (DESC LIMIT 1) — dipakai lastGroupMessageByGroup (P2-2). */
    suspend fun lastGroupMessage(groupId: String): GroupMessageEntity? = db.chatDao().lastGroupMessage(groupId)

    /** Pagination pesan (P1-5): halaman ke-`offset`, `limit` pesan. */
    suspend fun messagesPaged(threadId: String, limit: Int, offset: Int): List<ChatMessageEntity> =
        db.chatDao().messagesPaged(threadId, limit, offset)

    /** N pesan terbaru thread (DESC dari DAO; ViewModel membalik ke ASC untuk tampil). */
    suspend fun latestMessages(threadId: String, limit: Int): List<ChatMessageEntity> =
        db.chatDao().latestMessages(threadId, limit)

    suspend fun messageCount(threadId: String): Int = db.chatDao().messageCount(threadId)

    /** Pagination pesan grup (P1-5). */
    suspend fun groupMessagesPaged(groupId: String, limit: Int, offset: Int): List<GroupMessageEntity> =
        db.chatDao().groupMessagesPaged(groupId, limit, offset)

    /** N pesan terbaru grup (DESC dari DAO; ViewModel membalik ke ASC untuk tampil). */
    suspend fun latestGroupMessages(groupId: String, limit: Int): List<GroupMessageEntity> =
        db.chatDao().latestGroupMessages(groupId, limit)

    suspend fun groupMessageCount(groupId: String): Int = db.chatDao().groupMessageCount(groupId)

    /**
     * Thread + pesan pertama dalam SATU transaksi Room (P0-4) — dipakai
     * saat thread baru dibuat, supaya tidak ada thread lokal kosong kalau
     * salah satu sisipan gagal.
     */
    suspend fun insertThreadWithMessage(thread: ChatThreadEntity, message: ChatMessageEntity) =
        db.chatDao().insertThreadWithMessage(thread, message)

    suspend fun insertMessage(message: ChatMessageEntity) = db.chatDao().insertMessage(message)

    suspend fun insertGroup(group: GroupEntity) = db.chatDao().insertGroup(group)

    suspend fun insertGroupMessage(message: GroupMessageEntity) = db.chatDao().insertGroupMessage(message)

    suspend fun updateGroup(group: GroupEntity) = db.chatDao().updateGroup(group)

    suspend fun deleteGroup(groupId: String) = db.chatDao().deleteGroup(groupId)

    suspend fun deleteThread(threadId: String) = db.chatDao().deleteThread(threadId)

    suspend fun touchThread(threadId: String) = db.chatDao().touchThread(threadId)

    suspend fun touchGroup(groupId: String) = db.chatDao().touchGroup(groupId)

    suspend fun setWebThreadId(threadId: String, webThreadId: String) =
        db.chatDao().setWebThreadId(threadId, webThreadId)

    /** Pindah akun: set cookie akun itu di WebView + load thread baru. */
    suspend fun switchTo(account: LocalMuseAccount) {
        val eng = requireEngine()
        renewIfNeeded(account)
        val acc = store.accounts.value.firstOrNull { it.id == account.id } ?: account
        eng.setAccountCookies(acc.cookies, acc.expires)
        eng.loadThreadNew()
        if (!eng.waitReady()) {
            store.mark(acc.id, false, "Halaman muse.ai tidak siap — sesi mungkin sudah logout.")
            throw MuseEngineException("Halaman muse.ai tidak siap. Coba Tes di tab Akun, atau login ulang.")
        }
        engineAccountId = acc.id
        store.touchUsed(acc.id)
    }

    private suspend fun renewIfNeeded(account: LocalMuseAccount) {
        val now = System.currentTimeMillis()
        if (now - (lastRenewAt[account.id] ?: 0) <= 10 * 60 * 1000) return
        lastRenewAt = lastRenewAt + (account.id to now)
        try {
            val res = sessionApi.renewSession(account.cookies, account.expires)
            // Simpan SELALU cookie hasil rotasi, walau status bukan assigned.
            if (res.cookies != account.cookies || res.expires != account.expires) {
                store.updateCookies(account.id, res.cookies, res.expires)
            }
            if (!res.ok) {
                // P1-1: tampilkan alasan sebenarnya (mis. timeout wake VM),
                // bukan "belum assigned" yang menyesatkan saat status assigned.
                store.mark(account.id, false, res.message ?: "Sesi belum assigned (${res.status}).")
                throw MuseSessionException(res.message ?: "muse.ai belum memberikan workspace untuk akun ini (status=${res.status}).")
            }
            store.mark(account.id, true, "")
        } catch (e: MuseAuthException) {
            store.mark(account.id, false, e.message ?: "Auth gagal")
            throw e
        }
    }

    /** Tes akun: hanya /api/session, tanpa membuka WebView. */
    suspend fun testAccount(account: LocalMuseAccount): SessionResult {
        val res = sessionApi.renewSession(account.cookies, account.expires)
        if (res.cookies != account.cookies || res.expires != account.expires) {
            store.updateCookies(account.id, res.cookies, res.expires)
        }
        store.mark(account.id, res.ok, if (res.ok) "Sesi valid (VM: ${res.vmState ?: "?"})" else (res.message ?: "Sesi tidak assigned (${res.status})"))
        lastRenewAt = lastRenewAt + (account.id to System.currentTimeMillis())
        return res
    }

    suspend fun newThread() {
        val account = currentAccount ?: throw MuseEngineException("Belum ada akun — tambah akun dulu di tab Akun.")
        val eng = requireEngine()
        if (engineAccountId != account.id) switchTo(account) else {
            eng.loadThreadNew()
            if (!eng.waitReady()) throw MuseEngineException("Gagal membuka thread baru.")
        }
    }

    /**
     * Buka thread web untuk satu thread lokal (P0-4).
     * - Punya webThreadId: load https://muse.ai/thread/<id>, tunggu ready.
     * - Tidak punya (thread lama sebelum P0-4): mulai thread web baru — UI
     * menampilkan banner "Thread lama — konteks web dimulai baru", jadi user
     * tidak ditipu seolah konteks lamanya masih ada.
     * Melempar MuseEngineException kalau halaman gagal siap, supaya
     * ViewModel bisa menampilkannya sebagai error yang jelas.
     */
    suspend fun openThread(webThreadId: String?): Boolean {
        val eng = requireEngine()
        if (webThreadId.isNullOrBlank()) {
            eng.loadThreadNew()
            if (!eng.waitReady()) throw MuseEngineException("Gagal membuka thread baru.")
            return true
        }
        if (!eng.openExistingThread(webThreadId)) {
            throw MuseEngineException("Gagal membuka thread web muse.ai — cek login / jaringan.")
        }
        return true
    }

    /** ID thread web yang sedang terbuka (dari URL WebView — terisi setelah pesan pertama terkirim). */
    suspend fun currentWebThreadId(): String? = requireEngine().currentWebThreadId()

    fun streamChat(prompt: String, attachment: com.devcoderama.museapp.ui.Attachment? = null, webThreadId: String? = null): Flow<String> {
        val account = currentAccount ?: throw MuseEngineException("Belum ada akun — tambah akun dulu di tab Akun.")
        return streamChatFor(account, prompt, attachment, webThreadId)
    }

    /** Chat sebagai akun tertentu (bukan hanya akun terpilih) — dipakai grup. */
    fun streamChatFor(
        account: LocalMuseAccount,
        prompt: String,
        attachment: com.devcoderama.museapp.ui.Attachment? = null,
        webThreadId: String? = null,
    ): Flow<String> {
        val eng = requireEngine()
        return kotlinx.coroutines.flow.flow {
            if (engineAccountId != account.id) switchTo(account)
            // P0-4: switchTo() di atas selalu mendarat di /thread/new — jadi
            // pastikan WebView kembali ke thread web yang benar SEBELUM kirim,
            // kalau tidak jawaban Muse akan masuk ke thread web yang salah
            // (tanpa konteks percakapan lama). Thread lama (null) dibiarkan
            // di /thread/new, sesuai banner di UI.
            if (!webThreadId.isNullOrBlank()) openThread(webThreadId)
            // Lampiran (v0.4): tempel dulu ke composer web; kalau halaman web
            // tidak menerima lampiran, kirim teks + catatan supaya Muse tetap
            // tahu ada file (file-nya tetap tampil lokal di bubble pengirim).
            val effectivePrompt = if (attachment != null) {
                val attached = runCatching { eng.attachFile(attachment.uri) }.getOrDefault(false)
                if (attached) {
                    prompt.ifBlank { "Tolong tanggapi lampiran ini." }
                } else {
                    (prompt.ifBlank { "Saya mengirim lampiran: ${attachment.name}." } +
                        "\n\n(Catatan: lampiran ${attachment.name} tidak bisa ditempel ke composer web muse.ai, jadi hanya teks ini yang terkirim.)")
                }
            } else prompt
            // Snapshot lengkap dari engine diteruskan apa adanya (P0-3) —
            // konsumen akhir yang mengganti teks streaming, bukan menempel.
            eng.streamChat(effectivePrompt).collect { emit(it) }
        }
    }

    /**
     * Hentikan jawaban yang sedang berjalan (P0-2, tombol Stop).
     * Klik tombol Stop di halaman web supaya Muse berhenti menghasilkan
     * di sisi web. Best effort: kalau engine tidak ada / tombol tidak
     * ditemukan, tidak melempar — pembatalan lokal (Job pengumpul Flow
     * di ViewModel) tetap menghentikan streaming. Tidak pernah
     * menghasilkan pesan error.
     */
    suspend fun stopChat() {
        val eng = engine ?: return
        runCatching { eng.stopChat() }
    }

    /**
     * Baca kuota akun — API Server Action dulu, DOM panel sebagai fallback.
     *
     * Jalur API (tanpa WebView): POST Server Action ke https://muse.ai/
     * ([MuseQuotaApi.fetchQuota]) — cepat, tidak butuh halaman siap, dan
     * tidak butuh switchTo(). Kalau gagal (403 / jaringan / respons tanpa
     * subscription — mis. muse.ai redeploy dengan action ID baru), jatuh
     * ke jalur lama: panel Settings web (port engine.py quota()).
     * Hasil disimpan ke store (AccountQuota) dan ditampilkan di daftar chat
     * sebagai "Sisa token: …". Mengembalikan null kalau panel tidak terbaca —
     * UI menampilkan "Sisa token: —" dan tidak menimpa data kuota lama.
     * Throttle: maks 1x per jam per akun, kecuali force=true.
     */
    suspend fun refreshQuota(account: LocalMuseAccount, force: Boolean = false): AccountQuota? {
        val last = store.accounts.value.firstOrNull { it.id == account.id }?.quotaUpdatedAt ?: 0
        if (!force && System.currentTimeMillis() - last < 60 * 60 * 1000) {
            return store.accounts.value.firstOrNull { it.id == account.id }?.quota
        }
        // Jalur API dulu — tanpa engine, tanpa switchTo. Cookie hasil
        // rotasi disimpan seperti di testAccount().
        val apiRes = quotaApi.fetchQuota(account.cookies)
        if (apiRes != null) {
            if (apiRes.cookies != account.cookies || apiRes.expires != account.expires) {
                store.updateCookies(account.id, apiRes.cookies, apiRes.expires)
            }
            if (apiRes.quota.weeklyUsedPct != null || apiRes.quota.extraTokensLeft != null) {
                store.updateQuota(account.id, apiRes.quota)
                return apiRes.quota
            }
        }
        // Fallback DOM: butuh engine + akun aktif di WebView.
        val eng = requireEngine()
        if (engineAccountId != account.id) switchTo(account)
        val raw = eng.readQuotaText() ?: return null
        val quota = parseQuotaText(raw)
        if (quota.weeklyUsedPct == null && quota.extraTokensLeft == null) return null
        store.updateQuota(account.id, quota)
        return quota
    }

    /**
     * Kirim satu pesan ke grup: tiap anggota Muse menjawab BERGILIRAN,
     * satu per satu — karena CookieManager global hanya bisa satu akun aktif.
     * Urutan = urutan anggota di grup. onReply dipanggil per anggota yang
     * selesai menjawab (untuk disimpan sebagai pesan grup dengan nama akun).
     * Akun yang gagal menjawab dilewati dengan pesan error sebagai balasan.
     */
    suspend fun sendToGroup(
        group: GroupEntity,
        prompt: String,
        attachment: com.devcoderama.museapp.ui.Attachment? = null,
        onReply: suspend (LocalMuseAccount, String) -> Unit,
    ) {
        val members = group.memberIds.mapNotNull { id ->
            store.accounts.value.firstOrNull { it.id == id && it.enabled }
        }
        if (members.isEmpty()) throw MuseEngineException("Grup ini tidak punya anggota aktif.")
        for (member in members) {
            // streamChatFor meng-emit snapshot lengkap jawaban (P0-3):
            // ganti isi jawaban, jangan ditempel — kalau tidak, revisi
            // jawaban Muse akan tampil dua kali.
            val answer = StringBuilder()
            try {
                // Lampiran ditempel ulang di tiap giliran anggota.
                streamChatFor(member, prompt, attachment).collect {
                    answer.setLength(0)
                    answer.append(it)
                }
            } catch (e: CancellationException) {
                // Stop ditekan di tengah giliran anggota ini: answer berisi
                // snapshot lengkap terakhir (P0-3), bukan delta — simpan
                // sebagai balasan anggota ini (bukan dibuang, bukan error),
                // lalu teruskan pembatalan — jangan ubah menjadi pesan
                // "⚠️ gagal menjawab" palsu. Penyimpanan dibungkus
                // NonCancellable karena coroutine ini sedang dibatalkan.
                if (answer.isNotEmpty()) {
                    withContext(NonCancellable) { onReply(member, answer.toString()) }
                }
                throw e
            } catch (e: Exception) {
                answer.append("⚠️ ${member.label} gagal menjawab: ${e.message}")
            }
            if (answer.isNotEmpty()) onReply(member, answer.toString())
        }
    }
}
