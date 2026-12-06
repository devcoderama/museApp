package com.devcoderama.museapp.data.muse

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

open class MuseEngineException(message: String) : RuntimeException(message)

/**
 * Timeout streaming yang terjadi setelah sebagian jawaban diterima.
 * [partialText] adalah teks lengkap jawaban sejauh ini — pemanggil WAJIB
 * menyimpannya ke Room sebelum menampilkan error (lihat P0-3), jangan dibuang.
 */
class MuseStreamTimeoutException(message: String, val partialText: String) : MuseEngineException(message)

/**
 * Batas satu panggilan evaluateJavascript. WebView TIDAK memberi timeout
 * sendiri: kalau renderer macet (halaman masih memuat di data lambat /
 * VM dingin), callback tidak pernah datang dan coroutine pemanggil
 * menggantung selamanya — semua timeout di atasnya (40/300 dtk streaming,
 * waitReady 60 dtk) jadi tidak pernah jalan, UI loading terus tanpa error.
 */
private const val EVAL_TIMEOUT_MS = 5_000L

/** Fase streaming jawaban Muse — untuk log dan state UI, bukan sekadar error string. */
enum class StreamPhase {
    IDLE,          // belum / tidak sedang streaming
    WAITING_FIRST, // prompt terkirim, menunggu token pertama
    STREAMING,     // token sudah mengalir
    DONE,          // selesai normal (teks stabil + tombol Stop hilang)
    TIMEOUT,       // jawaban pertama 40 dtk atau total 300 dtk tercapai
}

/**
 * Mesin chat lokal: WebView tersembunyi yang menjalankan muse.ai persis
 * seperti MuseEngine di muse2api/engine.py — hanya saja di HP, bukan di server.
 *
 * Alur (sama dengan engine.py):
 *   set cookies akun -> load https://muse.ai/thread/new
 *   -> tunggu textarea + hydration + hilang "Connecting..."
 *   -> reset thread kalau bubble sudah >= 24 / ada Stop / ada attachment
 *   -> isi textarea lewat React prototype setter + dispatch input/change
 *   -> klik tombol Send (aria-label / data-testid hatch-composer-send-button)
 *   -> polling 120ms bubble terakhir (div hatch-chat-groupable-bubble +
 *      hatch-agent-bubble-bg), emit delta teks sebagai streaming.
 *
 * Kenapa WebView, bukan REST? muse2api tidak menemukan endpoint chat REST —
 * chat hanya terjadi lewat halaman web + WebSocket internal-nya. Jadi satu-
 * satunya jalur lokal yang terbukti adalah mengotomasi halaman itu sendiri.
 *
 * Batasan yang disengaja: satu WebView = satu akun aktif dalam satu waktu.
 * CookieManager Android itu global per aplikasi, jadi ganti akun = hapus
 * cookie muse.ai, set cookie akun baru, reload halaman. Akun lain tetap
 * tersimpan terenkripsi di LocalAccountStore dan tidak hilang.
 *
 * P2-6: file ini dipecah supaya tiap bagian fokus dan bisa dibaca — API
 * publik kelas ini TIDAK berubah (pemanggil: MuseChatRepository, ChatScreen):
 * - [MuseWebCookies] — clearMuseAiCookies() (dipakai juga LoginWebViewScreen).
 * - Selector DOM terpusat di [MuseWebEngine.Dom] (P2-1) — semua snippet
 *   JS di komponen memakai interpolasi lewat MuseWebEngine.Dom, satu sumber
 *   kebenaran, supaya perubahan UI muse.ai hanya diedit di satu tempat.
 * - [MuseWebQuota] — baca panel kuota Settings ([readQuotaText]).
 * - [MuseWebAttachments] — tempel lampiran ke composer ([attachFile]).
 * - [MuseWebStreaming] — kirim prompt + polling + streaming ([streamChat],
 *   [pollChat], [sendPrompt], [stopChat]).
 * Komponen-komponen itu internal; yang terlihat dari luar tetap kelas ini.
 */
@SuppressLint("SetJavaScriptEnabled")
class MuseWebEngine(context: Context) {

    val webView: WebView = WebView(context.applicationContext).apply {
        // Latar transparan: WebView ini tersembunyi (1dp), tapi kalau ia
        // sempat ter-gambar (mis. saat re-attach / reload) latar putih
        // bawaannya akan menutupi tema kaca gelap dengan layar putih
        // (bug 2026-12-07: halaman chat kadang blank putih saat dibuka).
        // Transparan membuat yang terlihat tetap latar gelap aplikasi.
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        // P2-4 — pengerasan WebView tersembunyi (hanya memuat muse.ai):
        // - Safe Browsing eksplisit nyala (default WebView memang nyala,
        //   tapi jangan bergantung pada default diam-diam).
        // - Akses file:// dan content:// dimatikan: engine tidak pernah
        //   memuat URL lokal. (File chooser lampiran tidak terpengaruh —
        //   Uri diserahkan lewat callback onShowFileChooser, bukan lewat
        //   navigasi file://.)
        // - Konten campuran (http di halaman https) tidak pernah diizinkan.
        // - JS tidak boleh membuka window baru otomatis.
        settings.safeBrowsingEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.javaScriptCanOpenWindowsAutomatically = false
        // Biarkan User-Agent bawaan WebView (Chrome Mobile) — muse.ai mengenalinya.
        // P2-4 — navigasi frame utama HANYA ke muse.ai (host itu sendiri
        // atau subdomainnya). Link/redirect ke domain lain diblokir dan
        // dicatat, bukan dimuat. Subframe (iframe) dibiarkan supaya halaman
        // tidak rusak; cookie pihak ketiga sudah diblokir di bawah, jadi
        // iframe tidak bisa membaca/menulis cookie lintas domain.
        // loadUrl() langsung dari kode (loadThreadNew/openExistingThread)
        // tidak lewat sini — hanya navigasi yang dipicu halaman/user.
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val url = request.url
                val host = url.host.orEmpty()
                val isMuseAi = (url.scheme == "http" || url.scheme == "https") &&
                    (host == "muse.ai" || host.endsWith(".muse.ai"))
                if (!isMuseAi) {
                    Log.w("MuseWebEngine", "Navigasi di luar muse.ai diblokir: $url")
                    return true
                }
                return false
            }
        }
        // Jembatan lampiran (v0.4): saat halaman web membuka file picker
        // (karena attachFile() mengklik tombol lampiran composer), serahkan
        // Uri file yang dipilih user di aplikasi — tanpa membuka picker sistem.
        // P1-2: callback SELALU dipanggil, juga saat tidak ada lampiran yang
        // menunggu (onReceiveValue(null) = batalkan pilihan) — jangan pernah
        // return false tanpa callback, WebView bisa hang menunggu jawaban.
        webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                val uri = pendingAttachment.getAndSet(null)
                chooserFired = true
                filePathCallback.onReceiveValue(uri?.let { arrayOf(it) })
                return true
            }
        }
    }

    /**
     * Lampiran yang menunggu diserahkan ke file picker web (lihat attachFile).
     * AtomicReference (P1-2): onShowFileChooser jalan di Main thread sementara
     * attachFile() menunggu di thread lain — getAndSet / compareAndSet membuat
     * ambil-dan-bersihkan atomik, jadi Uri tidak bisa diserahkan dua kali
     * atau tertukar dengan lampiran berikutnya.
     * Internal: dipakai [MuseWebAttachments] dan WebChromeClient di atas.
     */
    internal val pendingAttachment = AtomicReference<Uri?>(null)

    /**
     * Sekali pakai (P0-4): streamChat() berikutnya tidak me-reset ke
     * /thread/new. Diset oleh openExistingThread() saat membuka thread lama —
     * tanpa ini, resetThreadIfNeeded() akan membuang konteks thread lama
     * begitu bubble-nya sudah >= 24. Dikonsumsi (di-reset) di awal streamChat().
     * Internal: dipakai [MuseWebStreaming].
     */
    @Volatile
    internal var suppressNextThreadReset = false

    companion object {
        /**
         * Ambil <id> dari URL https://muse.ai/thread/<id>.
         * null untuk /thread/new, home, atau URL di luar pola itu.
         * Fungsi murni (tanpa WebView) supaya mudah di-test.
         */
        fun parseWebThreadId(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val path = runCatching { Uri.parse(url).path }.getOrNull() ?: return null
            val seg = path.trim('/').split('/').filter { it.isNotEmpty() }
            if (seg.size < 2 || seg[0] != "thread") return null
            val id = seg[1]
            return if (id == "new" || id.isBlank()) null else id
        }

        private const val TAG = "MuseWebEngine"
        /** Timeout jawaban pertama (P0-3): 40 dtk sejak prompt terkirim. */
        private const val FIRST_ANSWER_TIMEOUT_MS = StreamSnapshotTracker.FIRST_ANSWER_TIMEOUT_MS
        // Ambang stabil/selesai tinggal di StreamSnapshotTracker (P1-8)
        // — satu sumber kebenaran, supaya engine dan test tidak menyimpang.

    }

    /**
     * Selector DOM muse.ai — SATU-SATUNYA tempat selector ditulis (P2-1).
     *
     * muse.ai tidak punya API chat, jadi engine mengotomasi halaman
     * web-nya lewat selector CSS (textarea, tombol Kirim/Stop, bubble,
     * dialog, menu Settings). Kalau muse.ai mengubah UI-nya, yang perlu
     * diedit HANYA konstanta di sini — semua snippet JS di bawah memakai
     * interpolasi ${MuseWebEngine.Dom.X}, tidak ada lagi string selector yang ditulis
     * langsung di JS. Ekspresi JS yang dipakai di lebih dari satu tempat
     * (trio tombol Stop, scope chat, query textarea/dialog) juga
     * didefinisikan sekali di sini supaya strukturnya tidak duplikat.
     *
     * Aturan: jangan tulis literal selector di snippet JS; tambah
     * konstanta di sini dulu, lalu pakai lewat interpolasi.
     *
     * Catatan: dulu file ini punya DUA blok companion object (satu untuk
     * parseWebThreadId, satu untuk TAG) — itu tidak legal di Kotlin
     * (hanya satu companion object per class) dan lolos tanpa terdeteksi
     * karena CI lama gagal lebih dulu di lint. P2-1 menggabungkannya
     * menjadi satu companion object.
     *
     * Dom sengaja BUKAN di dalam companion object: object yang bersarang
     * di dalam companion tidak bisa di-resolve sebagai MuseWebEngine.Dom
     * dari file lain (CI: 35x "Unresolved reference 'Dom'" di
     * MuseWebAttachments/MuseWebQuota/MuseWebStreaming). Sebagai object
     * bersarang langsung di class, MuseWebEngine.Dom.X resolve normal.
     */
    object Dom {
        // --- Composer: textarea ---
        /** Kotak input chat. */
        const val TEXTAREA = "textarea"
        /** document.querySelector('textarea') — dipakai ready/send/fallback. */
        const val TEXTAREA_QUERY = "document.querySelector('${TEXTAREA}')"
        /** document.querySelectorAll('textarea') — cari textarea yang terlihat. */
        const val TEXTAREA_ALL_QUERY = "document.querySelectorAll('${TEXTAREA}')"

        // --- Hydration shell ---
        /** Nama atribut status hydration shell muse.ai. */
        const val HYDRATION_STATE_ATTR = "data-hatch-shell-hydration-state"
        /** Selector elemen status hydration. */
        const val HYDRATION_STATE = "[${HYDRATION_STATE_ATTR}]"

        // --- Chat: scope, bubble, lampiran ---
        /** Scope kolom chat (fallback: document.body). */
        const val CHAT_SCOPE = """main,[class*="chat-scroll"],[class*="hatch-chat-scroll"]"""
        /** Ekspresi JS scope chat — dipakai pollJs, resetThreadIfNeeded(). */
        const val CHAT_SCOPE_QUERY = "document.querySelector('${CHAT_SCOPE}')||document.body"
        /** Kandidat container scroll di dalam scope. */
        const val SCROLL_CANDIDATE = """[class*="scroll"]"""
        /** Bubble pesan (grup chat Muse). */
        const val BUBBLE = """div[class*="hatch-chat-groupable-bubble"]"""
        /** Class penanda bubble jawaban Muse (bukan user). */
        const val AGENT_BUBBLE_CLASS = "hatch-agent-bubble-bg"
        /** Prefix data-testid presentasi lampiran di bubble. */
        const val ATTACHMENT_TESTID_PREFIX = """[data-testid^="hatch-chat-attachment-presentation-"]"""

        // --- Composer: tombol Stop ---
        const val STOP_TESTID = """[data-testid="hatch-composer-stop-button"]"""
        const val STOP_ARIA_EN = """button[aria-label*="Stop" i]"""
        const val STOP_ARIA_JA = """button[aria-label*="停止"]"""
        const val STOP_ARIA_ID = """button[aria-label*="Berhenti" i]"""
        /**
         * Ekspresi JS "tombol Stop" — dipakai pollJs, stopChat(),
         * resetThreadIfNeeded(). Mengembalikan elemen tombol atau null.
         */
        const val STOP_BUTTON_QUERY = """document.querySelector('${STOP_TESTID}')
||document.querySelector('${STOP_ARIA_EN}')
||document.querySelector('${STOP_ARIA_JA}')
||document.querySelector('${STOP_ARIA_ID}')"""

        // --- Composer: tombol Kirim ---
        /** Pola aria-label / teks tombol Kirim (sumber regex JS, tanpa /.../i). */
        const val SEND_LABEL_PATTERN = """^(?:send(?:\\s+message)?|kirim(?:\\s+pesan)?|发送(?:消息)?|發送(?:訊息)?|傳送(?:訊息)?|送出)$"""
        /** Pola data-testid tombol Kirim (sumber regex JS, tanpa /.../i). */
        const val SEND_TESTID_PATTERN = """^(?:hatch-composer-send-button|composer-send-button|send-button)$"""
        /** Elemen yang tidak boleh dianggap tombol Kirim (closest). */
        const val SEND_EXCLUSION = """aside,nav,[role="navigation"],div[class*="chat-user-bubble"],div[class*="group/msg"],${BUBBLE}"""
        /** Batas pencarian tombol Kirim ke atas (matches). */
        const val SEND_BOUNDARY = """form,main,[role="main"]"""

        // --- Tombol umum / file picker ---
        /** Semua tombol (dipakai cari tombol lampiran + tombol Kirim). */
        const val BUTTONS = """button,[role="button"]"""
        /** Input file tersembunyi composer (fallback tombol lampiran). */
        const val FILE_INPUT = "input[type=file]"

        // --- Dialog / menu Settings (kuota) ---
        /** Dialog modal apa pun (Settings / General). */
        const val DIALOG = "[role=dialog],[aria-modal=true]"
        /** document.querySelectorAll(...) dialog — dipakai quotaDialogJs/CloseJs. */
        const val DIALOG_QUERY_ALL = "document.querySelectorAll('${DIALOG}')"
        /** Dialog saja (tanpa aria-modal) — dipakai resetThreadIfNeeded(). */
        const val DIALOG_ROLE_ONLY = """[role="dialog"]"""
        /** Tombol tutup dialog (Settings). */
        const val DIALOG_CLOSE_BUTTON = """button[aria-label*="close" i],button[aria-label*="Close"],button[aria-label*="tutup" i]"""
        /** Tombol tutup dialog apa pun (reset thread). */
        const val DIALOG_CLOSE_BUTTON_ANY = """button[aria-label*="close" i],button"""
        /** Tombol "more" di dock (membuka menu Settings). */
        const val DOCK_MORE = """[data-testid="hatch-dock-more"]"""
        /** Item menu (dropdown Settings). */
        const val MENU_ITEM = "[role=menuitem]"
        /** Anak item menu yang teksnya dicek. */
        const val MENU_ITEM_CHILD = "span,div"
        /** Tombol/teks di dalam menu dropdown. */
        const val MENU_BUTTONS = "[role=menu] button,[role=menu] span,[role=menu] div"
        /** Label menu Settings (isi array JS, tanpa [ ]). */
        const val SETTINGS_LABELS_JS = "'Settings','Pengaturan','設定','设置'"
    }

    /** true begitu onShowFileChooser terpanggil (tanda tombol lampiran bekerja). Internal: dipakai [MuseWebAttachments]. */
    @Volatile
    internal var chooserFired = false

    /** Fase streaming saat ini — diobservasi repository / ViewModel / UI. */
    private val _streamPhase = MutableStateFlow(StreamPhase.IDLE)
    val streamPhase: StateFlow<StreamPhase> = _streamPhase.asStateFlow()

    /** Internal: [MuseWebStreaming] mengubah fase lewat sini. */
    internal fun setStreamPhase(phase: StreamPhase) {
        _streamPhase.value = phase
    }

    /** Internal: fase saat ini, dibaca [MuseWebStreaming]. */
    internal val currentPhase: StreamPhase get() = _streamPhase.value

    private val cookieManager: CookieManager = CookieManager.getInstance().apply {
        setAcceptCookie(true)
        // P2-4: cookie pihak ketiga DIBLOKIR di WebView tersembunyi.
        // Dulu true — tracker/iklan di iframe halaman muse.ai bisa
        // membaca/menulis cookie lintas domain. Halaman chat itu sendiri
        // adalah first-party muse.ai, jadi login/chat tidak butuh ini.
        setAcceptThirdPartyCookies(webView, false)
    }

    // Komponen fokus (P2-6) — logika ada di file masing-masing, kelas ini
    // hanya meneruskan panggilan supaya API publik tidak berubah.
    private val quota = MuseWebQuota(this)
    private val attachments = MuseWebAttachments(this)
    private val streaming = MuseWebStreaming(this)

    // ---------- Cookies (CookieManager mengembalikan cookie HttpOnly juga) ----------

    suspend fun setAccountCookies(cookies: Map<String, String>, expires: Map<String, Long>) {
        withContext(Dispatchers.Main) {
            removeMuseCookies()
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            cookies.forEach { (name, value) ->
                val exp = expires[name]?.takeIf { it > System.currentTimeMillis() / 1000 + 3600 }
                    ?: (System.currentTimeMillis() / 1000 + 7 * 86400)
                val cookie = "$name=$value; Domain=.muse.ai; Path=/; Secure; Expires=${fmt.format(Date(exp * 1000))}"
                suspendCancellableCoroutine<Unit> { cont ->
                    cont.invokeOnCancellation { /* setCookie tak bisa dibatalkan; abaikan callback-nya */ }
                    cookieManager.setCookie("https://muse.ai", cookie) { _ ->
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
            cookieManager.flush()
        }
    }

    /**
     * Hapus HANYA cookie muse.ai (P0-6) — delegasi ke [clearMuseAiCookies].
     * Jangan pernah memakai CookieManager.removeAllCookies() di sini:
     * itu menghapus cookie semua domain di aplikasi, termasuk WebView
     * lain di luar muse.ai.
     */
    suspend fun removeMuseCookies() {
        clearMuseAiCookies()
    }

    /** Cookie yang sedang ada di WebView — untuk impor akun setelah login manual. */
    fun currentCookies(): Map<String, String> {
        val raw = cookieManager.getCookie("https://muse.ai").orEmpty()
        return raw.split(';').mapNotNull { part ->
            val p = part.trim()
            if ("=" !in p) null else p.split("=", limit = 2).let { it[0].trim() to it[1].trim() }
        }.toMap()
    }

    fun loadThreadNew() {
        checkMain()
        webView.loadUrl("https://muse.ai/thread/new")
    }

    /**
     * Buka thread web yang sudah ada (P0-4): load https://muse.ai/thread/<id>
     * lalu tunggu ready seperti biasa. Kalau WebView sudah berada di thread
     * itu, jangan reload — supaya kirim pesan langsung setelah buka thread
     * tidak me-reset halaman. Menyetel suppressNextThreadReset supaya
     * streamChat() tidak melempar kita kembali ke /thread/new hanya karena
     * thread lama itu sudah punya banyak bubble (>= 24).
     */
    suspend fun openExistingThread(webThreadId: String): Boolean {
        if (currentWebThreadId() == webThreadId) return waitReady()
        suppressNextThreadReset = true
        withContext(Dispatchers.Main) {
            webView.loadUrl("https://muse.ai/thread/$webThreadId")
        }
        return waitReady()
    }

    /** ID thread web yang sedang terbuka di WebView, atau null kalau di /thread/new. */
    suspend fun currentWebThreadId(): String? = withContext(Dispatchers.Main) {
        parseWebThreadId(webView.url)
    }

    /**
     * Muat ulang thread web yang sedang terbuka, PAKSA walau URL-nya sama
     * (berbeda dengan openExistingThread yang melewati reload kalau sudah
     * di thread itu). Dipakai pemulihan jawaban pertama di streamChat:
     * kalau DOM WebView basi (socket streaming stall di data lambat)
     * padahal jawaban sudah ada di server sebagai riwayat, reload
     * mengambil riwayat lengkap lewat HTTP dan bubble jawaban muncul.
     * Mengembalikan false kalau tidak sedang di thread web (/thread/new
     * atau belum ada halaman).
     *
     * @param waitReady kalau true (default), tunggu halaman siap seperti
     * biasa. Kalau false, langsung kembali true setelah loadUrl — dipakai
     * pemulihan jawaban: di data lambat, halaman thread yang berat bisa
     * gagal lolos cek waitReady (textarea/hydrate) sampai 60 dtk padahal
     * riwayat bubble sudah ter-render; pemulihan lalu membaca bubble
     * langsung lewat polling, bukan menunggu cek itu.
     */
    suspend fun reloadCurrentThread(waitReady: Boolean = true): Boolean {
        val url = withContext(Dispatchers.Main) { webView.url } ?: return false
        val id = parseWebThreadId(url) ?: return false
        withContext(Dispatchers.Main) {
            webView.loadUrl("https://muse.ai/thread/$id")
        }
        return if (waitReady) waitReady() else true
    }

    fun loadHome() {
        checkMain()
        webView.loadUrl("https://muse.ai/")
    }

    // ---------- JS helpers ----------

    private fun checkMain() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "WebView harus di main thread" }
    }

    /**
     * Jalankan JS, kembalikan nilai mentah dari callback evaluateJavascript.
     * P0-6: daftarkan invokeOnCancellation dan hanya resume kalau coroutine
     * masih aktif — evaluateJavascript tidak punya API batal, jadi kalau
     * pemanggil dibatalkan (mis. Stop / pindah layar), callback yang datang
     * belakangan tidak boleh me-resume coroutine yang sudah batal
     * (itu yang dulu bisa memicu "Already resumed" / leak callback).
     * Panggilan ini tetap harus di Main thread (syarat WebView), tapi
     * pemanggil di luar eval() tidak lagi dipaksa ke Main (lihat streamChat).
     * Internal: dipakai komponen fokus (kuota, lampiran, streaming).
     */
    internal suspend fun eval(rawJs: String): String? = withContext(Dispatchers.Main) {
        // withTimeoutOrNull: kalau callback tidak datang dalam 5 dtk,
        // kembalikan null (pemanggil menganggapnya "tidak ada hasil" dan
        // mengulang / gagal dengan jelas) — jangan gantung selamanya.
        // Callback yang datang terlambat diabaikan (cont sudah tidak aktif).
        withTimeoutOrNull(EVAL_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { /* evaluateJavascript tak bisa dibatalkan; abaikan callback-nya */ }
                webView.evaluateJavascript(rawJs) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }
    }

    /** Decode nilai callback evaluateJavascript (string JSON / boolean / angka). */
    private fun decodeString(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return try {
            when (val v = JSONTokener(raw).nextValue()) {
                is String -> v
                else -> v.toString()
            }
        } catch (_: Exception) {
            raw.trim().trim('"')
        }
    }

    /** Internal: dipakai komponen fokus (kuota, lampiran, streaming). */
    internal suspend fun evalString(js: String): String? = decodeString(eval(js))

    // ---------- Ready ----------

    private val readyJs = """(function(){
        if (document.readyState !== 'complete') return 'loading';
        if (!${Dom.TEXTAREA_QUERY}) return 'no-ta';
        var h = document.querySelector('${Dom.HYDRATION_STATE}');
        if (h && h.getAttribute('${Dom.HYDRATION_STATE_ATTR}') !== 'hydrated') return 'hydrating';
        var b = document.body ? (document.body.innerText || '') : '';
        if (b.indexOf('Connecting...') !== -1) return 'connecting';
        if (${Dom.TEXTAREA_QUERY}.disabled) return 'input-disabled';
        return 'ready';
    })()"""

    suspend fun waitReady(timeoutMs: Long = 60_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (evalString(readyJs) == "ready") return true
            delay(200)
        }
        return false
    }

    // ---------- Delegasi ke komponen fokus (P2-6) ----------

    /** Baca teks panel Usage untuk akun yang sedang aktif di WebView. Logika di [MuseWebQuota]. */
    suspend fun readQuotaText(): String? = quota.readQuotaText()

    /** Tempel satu lampiran ke composer web. Logika di [MuseWebAttachments]. */
    suspend fun attachFile(uri: Uri): Boolean = attachments.attachFile(uri)

    /** Satu polling bubble jawaban. Logika di [MuseWebStreaming]. */
    suspend fun pollChat(): PollResult = streaming.pollChat()

    /** Isi textarea + klik Send (React setter). Logika di [MuseWebStreaming]. */
    suspend fun sendPrompt(prompt: String): Boolean = streaming.sendPrompt(prompt)

    /** Klik tombol Stop di composer web (P0-2). Logika di [MuseWebStreaming]. */
    suspend fun stopChat(): Boolean = streaming.stopChat()

    /** Perlu reset thread baru? Logika di [MuseWebStreaming]. */
    suspend fun resetThreadIfNeeded(): Boolean = streaming.resetThreadIfNeeded()

    /** Chat streaming (snapshot, timeout 40/300 dtk). Logika di [MuseWebStreaming]. */
    fun streamChat(prompt: String, timeoutSec: Int = 300): Flow<String> =
        streaming.streamChat(prompt, timeoutSec)

    fun destroy() {
        runCatching {
            webView.stopLoading()
            webView.destroy()
        }
    }
}
