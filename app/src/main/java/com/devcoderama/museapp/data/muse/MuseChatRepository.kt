package com.devcoderama.museapp.data.muse

import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.local.LocalMuseAccount
import kotlinx.coroutines.flow.Flow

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
    private val sessionApi: MuseSessionApi = MuseSessionApi(),
) {
    var engine: MuseWebEngine? = null
        private set

    private var engineAccountId: String? = null
    private var lastRenewAt: Map<String, Long> = emptyMap()

    fun attachEngine(e: MuseWebEngine) {
        engine = e
    }

    fun detachEngine() {
        engine = null
        engineAccountId = null
    }

    val currentAccount: LocalMuseAccount? get() = store.selectedAccount

    /** Pindah akun: set cookie akun itu di WebView + load thread baru. */
    suspend fun switchTo(account: LocalMuseAccount) {
        val eng = engine ?: throw MuseEngineException("Engine WebView belum siap — buka tab Chat dulu.")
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
                store.mark(account.id, false, "Sesi belum assigned (${res.status}).")
                throw MuseSessionException("muse.ai belum memberikan workspace untuk akun ini (status=${res.status}).")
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
        store.mark(account.id, res.ok, if (res.ok) "Sesi valid (VM: ${res.vmState ?: "?"})" else "Sesi tidak assigned (${res.status})")
        lastRenewAt = lastRenewAt + (account.id to System.currentTimeMillis())
        return res
    }

    suspend fun newThread() {
        val account = currentAccount ?: throw MuseEngineException("Belum ada akun — tambah akun dulu di tab Akun.")
        val eng = engine ?: throw MuseEngineException("Engine WebView belum siap.")
        if (engineAccountId != account.id) switchTo(account) else {
            eng.loadThreadNew()
            if (!eng.waitReady()) throw MuseEngineException("Gagal membuka thread baru.")
        }
    }

    fun streamChat(prompt: String): Flow<String> {
        val account = currentAccount ?: throw MuseEngineException("Belum ada akun — tambah akun dulu di tab Akun.")
        val eng = engine ?: throw MuseEngineException("Engine WebView belum siap — buka tab Chat dulu.")
        return kotlinx.coroutines.flow.flow {
            if (engineAccountId != account.id) switchTo(account)
            eng.streamChat(prompt).collect { emit(it) }
        }
    }
}
