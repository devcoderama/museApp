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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/**
 * Hapus HANYA cookie muse.ai (P0-6). Dipakai bersama oleh MuseWebEngine
 * (ganti akun) dan LoginWebViewScreen (login akun baru), supaya cookie /
 * sesi domain lain di aplikasi tidak ikut terhapus.
 *
 * CookieManager tidak punya API "hapus cookie satu host saja", jadi tiap
 * nama cookie yang terlihat di https://muse.ai di-expire satu per satu
 * (nilai kosong + Expires masa lalu + Max-Age=0), sekali sebagai cookie
 * host-only dan sekali sebagai cookie Domain=.muse.ai — supaya varian
 * keduanya terhapus. Nama sesi yang dikenal (hatch_sess, hatch_vml)
 * selalu di-expire juga, walau getCookie() tidak mengembalikannya.
 * Tidak pernah memanggil removeAllCookies().
 */
suspend fun clearMuseAiCookies() {
    withContext(Dispatchers.Main) {
        val manager = CookieManager.getInstance()
        val raw = manager.getCookie("https://muse.ai").orEmpty()
        val parsedNames = raw.split(';').mapNotNull { part ->
            val p = part.trim()
            if ("=" !in p) null else p.substringBefore("=").trim()
        }.filter { it.isNotEmpty() }
        // Nama sesi yang dikenal selalu di-expire, walau tidak terlihat
        // di getCookie() saat ini (mis. sudah kedaluwarsa parsial).
        val names = (parsedNames + listOf("hatch_sess", "hatch_vml")).distinct()
        for (name in names) {
            val expired = "Thu, 01 Jan 1970 00:00:00 GMT"
            val variants = listOf(
                "$name=; Path=/; Expires=$expired; Max-Age=0",
                "$name=; Domain=.muse.ai; Path=/; Secure; Expires=$expired; Max-Age=0",
            )
            for (cookie in variants) {
                suspendCancellableCoroutine<Unit> { cont ->
                    cont.invokeOnCancellation { /* setCookie tak bisa dibatalkan; abaikan callback-nya */ }
                    manager.setCookie("https://muse.ai", cookie) { _ ->
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
        }
        manager.flush()
    }
}

class MuseEngineException(message: String) : RuntimeException(message)

/**
 * Timeout streaming yang terjadi setelah sebagian jawaban diterima.
 * [partialText] adalah teks lengkap jawaban sejauh ini — pemanggil WAJIB
 * menyimpannya ke Room sebelum menampilkan error (lihat P0-3), jangan dibuang.
 */
class MuseStreamTimeoutException(message: String, val partialText: String) : MuseEngineException(message)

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
 */
@SuppressLint("SetJavaScriptEnabled")
class MuseWebEngine(context: Context) {

    val webView: WebView = WebView(context.applicationContext).apply {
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
     */
    private val pendingAttachment = AtomicReference<Uri?>(null)

    /**
     * Sekali pakai (P0-4): streamChat() berikutnya tidak me-reset ke
     * /thread/new. Diset oleh openExistingThread() saat membuka thread lama —
     * tanpa ini, resetThreadIfNeeded() akan membuang konteks thread lama
     * begitu bubble-nya sudah >= 24. Dikonsumsi (di-reset) di awal streamChat().
     */
    @Volatile
    private var suppressNextThreadReset = false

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

        /**
         * Selector DOM muse.ai — SATU-SATUNYA tempat selector ditulis (P2-1).
         *
         * muse.ai tidak punya API chat, jadi engine mengotomasi halaman
         * web-nya lewat selector CSS (textarea, tombol Kirim/Stop, bubble,
         * dialog, menu Settings). Kalau muse.ai mengubah UI-nya, yang perlu
         * diedit HANYA konstanta di sini — semua snippet JS di bawah memakai
         * interpolasi ${Dom.X}, tidak ada lagi string selector yang ditulis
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
         * menjadi satu companion object ini.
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
            /**
             * Ekspresi JS "tombol Stop" — dipakai pollJs, stopChat(),
             * resetThreadIfNeeded(). Mengembalikan elemen tombol atau null.
             */
            const val STOP_BUTTON_QUERY = """document.querySelector('${STOP_TESTID}')
    ||document.querySelector('${STOP_ARIA_EN}')
    ||document.querySelector('${STOP_ARIA_JA}')"""

            // --- Composer: tombol Kirim ---
            /** Pola aria-label / teks tombol Kirim (sumber regex JS, tanpa /.../i). */
            const val SEND_LABEL_PATTERN = """^(?:send(?:\\s+message)?|发送(?:消息)?|發送(?:訊息)?|傳送(?:訊息)?|送出)$"""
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
            const val DIALOG_CLOSE_BUTTON = """button[aria-label*="close" i],button[aria-label*="Close"]"""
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
            const val SETTINGS_LABELS_JS = "'Settings','設定','设置'"
        }
    }

    /** true begitu onShowFileChooser terpanggil (tanda tombol lampiran bekerja). */
    @Volatile
    private var chooserFired = false

    /** Fase streaming saat ini — diobservasi repository / ViewModel / UI. */
    private val _streamPhase = MutableStateFlow(StreamPhase.IDLE)
    val streamPhase: StateFlow<StreamPhase> = _streamPhase.asStateFlow()

    private val cookieManager: CookieManager = CookieManager.getInstance().apply {
        setAcceptCookie(true)
        // P2-4: cookie pihak ketiga DIBLOKIR di WebView tersembunyi.
        // Dulu true — tracker/iklan di iframe halaman muse.ai bisa
        // membaca/menulis cookie lintas domain. Halaman chat itu sendiri
        // adalah first-party muse.ai, jadi login/chat tidak butuh ini.
        setAcceptThirdPartyCookies(webView, false)
    }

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
     */
    private suspend fun eval(rawJs: String): String? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { /* evaluateJavascript tak bisa dibatalkan; abaikan callback-nya */ }
            webView.evaluateJavascript(rawJs) { value ->
                if (cont.isActive) cont.resume(value)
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

    private suspend fun evalString(js: String): String? = decodeString(eval(js))

    // ---------- Ready / poll / send — porting langsung dari engine.py ----------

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

    // ---------- Kuota (Settings panel) — port muse2api/engine.py quota() ----------
    // Panel: tombol dock "more" (Settings) -> menu Settings -> dialog General -> Usage.
    // Bedanya dengan engine.py: klik dilakukan lewat element.click() di JS,
    // bukan CDP Input.dispatchMouseEvent — WebView tidak punya CDP mouse.
    // Mengembalikan teks mentah dialog, atau null kalau panel tidak muncul.

    private val quotaSettingsJs = """(function(){
        function visible(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';}
        var labels=[${Dom.SETTINGS_LABELS_JS}];
        var b=[...document.querySelectorAll('${Dom.DOCK_MORE}')].find(visible)
            ||[...document.querySelectorAll('${Dom.BUTTONS}')].find(function(e){
                return visible(e)&&labels.includes((e.getAttribute('aria-label')||'').trim());});
        if(!b)return 'not-found';
        b.click();return 'clicked';
    })()"""

    private val quotaMenuJs = """(function(){
        function visible(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';}
        var labels=[${Dom.SETTINGS_LABELS_JS}];
        function exact(e){return labels.includes((e.textContent||'').trim());}
        var b=[...document.querySelectorAll('${Dom.MENU_ITEM}')].find(function(e){
                return visible(e)&&(exact(e)||[...e.querySelectorAll('${Dom.MENU_ITEM_CHILD}')].some(exact));})
            ||[...document.querySelectorAll('${Dom.MENU_BUTTONS}')]
                .find(function(e){return visible(e)&&exact(e);});
        if(!b)return 'not-found';
        b.click();return 'clicked';
    })()"""

    private val quotaDialogJs = """(function(){
        var d=[...${Dom.DIALOG_QUERY_ALL}]
            .find(function(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';});
        return d?(d.innerText||''):'';
    })()"""

    private val quotaCloseJs = """(function(){
        var d=[...${Dom.DIALOG_QUERY_ALL}]
            .find(function(e){return e.getClientRects().length>0;});
        if(!d)return 'no-dialog';
        var b=d.querySelector('${Dom.DIALOG_CLOSE_BUTTON}');
        if(b){b.click();return 'closed';}
        return 'no-button';
    })()"""

    /** Baca teks panel Usage untuk akun yang sedang aktif di WebView. */
    suspend fun readQuotaText(): String? {
        if (!waitReady()) return null
        val deadline = System.currentTimeMillis() + 8_000
        var clicked = false
        while (System.currentTimeMillis() < deadline) {
            if (evalString(quotaSettingsJs) == "clicked") { clicked = true; break }
            delay(200)
        }
        if (!clicked) return null
        delay(600)
        val deadline2 = System.currentTimeMillis() + 8_000
        clicked = false
        while (System.currentTimeMillis() < deadline2) {
            if (evalString(quotaMenuJs) == "clicked") { clicked = true; break }
            delay(200)
        }
        if (!clicked) return null
        val deadline3 = System.currentTimeMillis() + 12_000
        while (System.currentTimeMillis() < deadline3) {
            val txt = evalString(quotaDialogJs).orEmpty()
            if (txt.contains("Usage", ignoreCase = true) || txt.contains("用量") || txt.contains("使用量")) {
                evalString(quotaCloseJs)
                return txt
            }
            delay(300)
        }
        evalString(quotaCloseJs)
        return null
    }

    // P0-6: polling ini jalan tiap ~120ms selama streaming, jadi harus
    // murah. Versi lama memindai SELURUH DOM (querySelectorAll('*')) dan
    // memanggil getComputedStyle() untuk tiap elemen — itu memaksa style
    // recalc di Main thread tiap polling dan membuat input/scroll jank.
    // Versi ini tidak lagi memakai getComputedStyle() sama sekali:
    // container scroll dicari hanya di kandidat yang sudah ditarget
    // (scope chat itu sendiri + elemen yang class-nya mengandung
    // "scroll"), dan kelayakan scroll dicek dari scrollHeight /
    // clientHeight (properti murah, tanpa style recalc). Bubble jawaban
    // tetap dibaca dari scope chat yang sama seperti sebelumnya.
    private val pollJs = """(function(){
        var scope=${Dom.CHAT_SCOPE_QUERY};
        var candidates=[scope].concat([].slice.call(document.querySelectorAll('${Dom.SCROLL_CANDIDATE}')));
        for(var i=0;i<candidates.length;i++){
            var e=candidates[i];
            if(e&&e.scrollHeight>e.clientHeight+100){e.scrollTop=e.scrollHeight;break;}
        }
        var bs=[].slice.call(scope.querySelectorAll('${Dom.BUBBLE}'))
            .filter(function(b){return /${Dom.AGENT_BUBBLE_CLASS}/.test(b.className||'');});
        var nonEmpty=bs.filter(function(b){return ((b.innerText||'').trim().length)>0;});
        var txt=nonEmpty.length?(nonEmpty[nonEmpty.length-1].innerText||'').trim():'';
        var stop=!!(${Dom.STOP_BUTTON_QUERY});
        return JSON.stringify({cnt:nonEmpty.length,txt:txt,stop:stop});
    })()"""

    data class PollResult(val count: Int, val text: String, val hasStop: Boolean)

    suspend fun pollChat(): PollResult {
        val raw = evalString(pollJs) ?: return PollResult(0, "", false)
        return runCatching {
            val o = JSONObject(raw)
            PollResult(o.optInt("cnt"), o.optString("txt"), o.optBoolean("stop"))
        }.getOrDefault(PollResult(0, "", false))
    }

    private val sendButtonJs = """(function(){
        function visible(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';}
        var ta=document.activeElement;
        if(!ta||!ta.matches('${Dom.TEXTAREA}')||!visible(ta)){ta=Array.from(${Dom.TEXTAREA_ALL_QUERY}).find(visible);}
        if(!ta)return null;
        var label=/${Dom.SEND_LABEL_PATTERN}/i;
        var testId=/${Dom.SEND_TESTID_PATTERN}/i;
        function isSend(b){
            if(!visible(b)||b.closest('${Dom.SEND_EXCLUSION}'))return false;
            return label.test((b.getAttribute('aria-label')||'').trim())
                ||testId.test((b.getAttribute('data-testid')||'').trim())
                ||label.test((b.innerText||'').trim());
        }
        for(var r=ta.parentElement;r&&r!==document.body;r=r.parentElement){
            var b=Array.from(r.querySelectorAll('${Dom.BUTTONS}')).find(isSend);
            if(b)return b;
            if(r.matches('${Dom.SEND_BOUNDARY}'))break;
        }
        return null;
    })()"""

    private suspend fun clickSend(): String {
        val js = "(function(){var b=$sendButtonJs;" +
            "if(!b)return 'no-button';" +
            "if(b.disabled||b.matches(':disabled')||b.getAttribute('aria-disabled')==='true')return 'disabled';" +
            "b.click();return 'clicked';})()"
        return evalString(js) ?: "error"
    }

    /**
     * Klik tombol Stop di composer web muse.ai (P0-2, tombol Stop).
     * Selector terpusat di [Dom.STOP_BUTTON_QUERY] (sama dengan yang dipakai
     * pollJs / resetThreadIfNeeded): data-testid hatch-composer-stop-button,
     * lalu fallback aria-label Stop.
     * Mengembalikan true kalau tombol ditemukan dan diklik; false kalau
     * tombol tidak ada (mis. Muse sudah selesai menjawab sendiri).
     * Tidak melempar — pemanggil (repository) memperlakukannya best effort.
     */
    suspend fun stopChat(): Boolean {
        val js = """(function(){
            var b=${Dom.STOP_BUTTON_QUERY};
            if(!b)return 'not-found';
            b.click();return 'clicked';
        })()"""
        return evalString(js) == "clicked"
    }

    suspend fun sendPrompt(prompt: String): Boolean {
        withContext(Dispatchers.Main) {
            eval("""(function(){var ta=${Dom.TEXTAREA_QUERY};
                if(ta){ta.scrollIntoView({block:'center'});ta.focus();}})()""")
        }
        delay(100)
        // React prototype setter + event input/change — persis engine.py _send().
        val setterJs = "(function(t){var ta=${Dom.TEXTAREA_QUERY};" +
            "if(!ta)return 0;ta.focus();" +
            "var s=Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set;" +
            "s.call(ta,t);" +
            "ta.dispatchEvent(new Event('input',{bubbles:true}));" +
            "ta.dispatchEvent(new Event('change',{bubbles:true}));" +
            "return (ta.value||'').length;})(${JSONObject.quote(prompt)})"
        val len = evalString(setterJs)?.toIntOrNull() ?: 0
        if (len == 0) throw MuseEngineException("Tidak bisa mengisi kotak chat muse.ai — halaman mungkin belum siap / sesi habis.")
        val deadline = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < deadline) {
            if (clickSend() == "clicked") return true
            delay(80)
        }
        // Fallback: Enter di textarea.
        withContext(Dispatchers.Main) {
            eval("""(function(){var ta=${Dom.TEXTAREA_QUERY};
                if(!ta)return;ta.focus();
                ta.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',bubbles:true}));
                ta.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',bubbles:true}));})()""")
        }
        delay(1000)
        val stillThere = evalString("(${Dom.TEXTAREA_QUERY}||{value:''}).value")?.isNotEmpty() ?: true
        return !stillThere
    }

    suspend fun resetThreadIfNeeded(): Boolean {
        val js = """(function(){
            var d=document.querySelector('${Dom.DIALOG_ROLE_ONLY}');
            if(d){var b=d.querySelector('${Dom.DIALOG_CLOSE_BUTTON_ANY}');if(b)b.click();}
            var scope=${Dom.CHAT_SCOPE_QUERY};
            var bubbleCount=scope?scope.querySelectorAll('${Dom.BUBBLE}').length:0;
            var hasAtts=document.querySelectorAll('${Dom.ATTACHMENT_TESTID_PREFIX}').length>0;
            var hasStop=!!(${Dom.STOP_BUTTON_QUERY});
            var bodyTxt=document.body?(document.body.innerText||''):'';
            var hasStuck=bodyTxt.indexOf('Still sending')!==-1||bodyTxt.indexOf('Connecting...')!==-1;
            if(hasStop||hasStuck||hasAtts)return true;
            return bubbleCount>=24;
        })()"""
        return evalString(js) == "true"
    }

    /**
     * Tempel satu lampiran ke composer web muse.ai (v0.4).
     * Klik tombol lampiran (paperclip / "Attach") di composer; begitu halaman
     * membuka file picker, onShowFileChooser menyerahkan Uri file user.
     * Mengembalikan true kalau picker web terpanggil (= file diterima halaman).
     * False kalau composer web tidak punya tombol lampiran / input file —
     * pemanggil lalu mengirim teks saja dan lampiran tetap tampil lokal di
     * bubble (lihat AttachmentView). Selector web bisa berubah sewaktu-waktu.
     *
     * Thread-safety & timeout (P1-2):
     * - Pending disimpan di AtomicReference; kalau sudah ada lampiran lain
     *   yang menunggu, panggilan ini ditolak (false) supaya tidak menimpa.
     * - Kalau picker tidak terpanggil dalam 5 detik (50 x 100ms), pending
     *   dibersihkan di finally — lampiran basi tidak akan diserahkan ke
     *   picker berikutnya.
     * - Kalau coroutine dibatalkan saat menunggu (mis. user tekan Stop),
     *   finally yang sama membersihkan pending, dan CancellationException
     *   diteruskan apa adanya (tidak ditelan jadi false).
     */
    suspend fun attachFile(uri: Uri): Boolean {
        if (!pendingAttachment.compareAndSet(null, uri)) return false
        chooserFired = false
        try {
            val js = """(function(){
            var btns=document.querySelectorAll('${Dom.BUTTONS}');
            for(var i=0;i<btns.length;i++){
                var b=btns[i];
                var label=((b.getAttribute('aria-label')||'')+' '+(b.getAttribute('title')||'')+' '+(b.innerText||'')).toLowerCase();
                if(label.indexOf('attach')>=0||label.indexOf('upload')>=0||label.indexOf('lampirkan')>=0||label.indexOf('file')>=0){b.click();return 'clicked';}
            }
            var inp=document.querySelector('${Dom.FILE_INPUT}');
            if(inp){inp.click();return 'input';}
            return 'none';
        })()"""
            evalString(js)
            repeat(50) {
                if (chooserFired) return true
                delay(100)
            }
            return false
        } finally {
            // Hanya bersihkan kalau masih Uri kita sendiri: kalau chooser
            // sudah mengambilnya (getAndSet(null)), compareAndSet gagal
            // dan tidak mengubah apa-apa — lampiran berikutnya aman.
            pendingAttachment.compareAndSet(uri, null)
        }
    }

    /**
     * Chat streaming: kirim prompt, lalu polling bubble terakhir tiap
     * 120ms (P0-6: dulu 60ms — separuh beban polling, masih cukup halus
     * untuk streaming kata demi kata).
     *
     * Kontrak aliran (diubah P0-3): tiap emit adalah TEKS LENGKAP jawaban
     * sejauh ini (snapshot), BUKAN delta. Konsumen harus MENGGANTI teks
     * streaming dengan nilai emit terbaru, bukan menempelkannya — Muse bisa
     * merevisi bagian awal jawabannya, dan delta berbasis prefix
     * (`cur.substring(sent.length)`) akan menduplikasi teks di UI saat
     * revisi itu terjadi. Bubble lama sebelum kirim diabaikan lewat
     * baseCount/baseText dari [pollChat] sebelum [sendPrompt].
     *
     * Selesai kalau teks tidak berubah selama >= 15 polling berturut-turut
     * (~1,8 dtk pada polling 120ms) DAN >= 1 dtk sejak token terakhir,
     * dengan tombol Stop sudah hilang. Kalau tombol Stop masih tampil
     * padahal teks diam 80 polling (~9,6 dtk), dianggap macet dan selesai
     * juga — jangan gantung.
     *
     * Dua timeout terpisah, masing-masing dengan deadline sendiri:
     * - jawaban pertama: 40 dtk sejak kirim -> "Timeout menunggu jawaban
     *   pertama Muse (40 dtk)."
     * - total: [timeoutSec] (default 300 dtk) sejak kirim -> "Timeout total
     *   300 detik." (pesan memakai nilai [timeoutSec] yang dipakai).
     * Timeout total yang terjadi setelah sebagian jawaban diterima melempar
     * [MuseStreamTimeoutException] yang membawa teks parsial itu, supaya
     * pemanggil tetap bisa menyimpannya ke Room.
     *
     * Fase ([streamPhase]) berjalan IDLE -> WAITING_FIRST -> STREAMING ->
     * DONE / TIMEOUT, dan tiap transisi dicatat ke log (tag "MuseWebEngine").
     *
     * P0-6: flow ini jalan di Dispatchers.Default, BUKAN Main — dulu
     * .flowOn(Dispatchers.Main) memaksa seluruh loop polling + delay ke
     * Main thread. evaluateJavascript tetap dipanggil di Main di dalam
     * eval() (syarat WebView), tapi loop, delay, dan olah teks kini di
     * luar Main, jadi input dan scroll tetap responsif saat streaming.
     *
     * Pembatalan (P0-2, tombol Stop): loop memeriksa ensureActive() di
     * tiap iterasi dan sesudah pollChat(). CancellationException
     * diteruskan apa adanya ke collector — tidak diubah menjadi
     * MuseEngineException / MuseStreamTimeoutException — supaya pemanggil
     * bisa menyimpan snapshot parsial terakhir tanpa error palsu.
     * finally di bawah mengembalikan fase ke IDLE saat dibatalkan.
     */
    fun streamChat(prompt: String, timeoutSec: Int = 300): Flow<String> = flow {
        if (!waitReady()) throw MuseEngineException("Halaman muse.ai tidak siap (textarea tidak muncul) — cek login / jaringan.")
        // P0-4: kalau baru saja membuka thread lama, JANGAN reset ke /thread/new.
        // Flag dikonsumsi di sini — sekali pakai, stream berikutnya normal lagi.
        val suppressReset = suppressNextThreadReset
        suppressNextThreadReset = false
        if (!suppressReset && resetThreadIfNeeded()) {
            // P0-6: flow ini jalan di Default, tapi loadUrl wajib Main.
            withContext(Dispatchers.Main) { loadThreadNew() }
            if (!waitReady(12_000)) throw MuseEngineException("Gagal membuka thread baru.")
        }
        val (baseCount, baseText, _) = pollChat()
        if (!sendPrompt(prompt)) throw MuseEngineException("Pesan tidak terkirim (tombol Send tidak merespons).")
        val sentAt = System.currentTimeMillis()
        val firstAnswerDeadline = sentAt + FIRST_ANSWER_TIMEOUT_MS
        val totalDeadline = sentAt + timeoutSec * 1000L
        Log.d(TAG, "streamChat: menunggu jawaban pertama (timeout pertama 40 dtk, total ${timeoutSec} dtk)")
        _streamPhase.value = StreamPhase.WAITING_FIRST
        // P1-8: state snapshot (emit / stabil / selesai) tinggal di
        // StreamSnapshotTracker murni — logika yang sama, teruji unit test.
        val tracker = StreamSnapshotTracker(baseCount, baseText)
        try {
            while (System.currentTimeMillis() < totalDeadline) {
                // P0-2: hormati pembatalan (tombol Stop) — delay() sudah
                // melempar CancellationException, tapi cek eksplisit di
                // sini supaya pembatalan yang tiba saat pollChat() langsung
                // dihormati dan tidak pernah ditelan menjadi error generik.
                currentCoroutineContext().ensureActive()
                if (!tracker.gotFirst && System.currentTimeMillis() >= firstAnswerDeadline) {
                    _streamPhase.value = StreamPhase.TIMEOUT
                    Log.w(TAG, "streamChat: timeout jawaban pertama 40 dtk")
                    throw MuseStreamTimeoutException(
                        "Timeout menunggu jawaban pertama Muse (40 dtk).", tracker.lastEmitted.orEmpty())
                }
                delay(120)
                val (cnt, cur, hasStop) = pollChat()
                currentCoroutineContext().ensureActive()
                val nowMs = System.currentTimeMillis()
                when (val decision = tracker.step(cnt, cur, hasStop, nowMs)) {
                    is SnapshotDecision.Ignore -> {
                        // Bubble lama / belum ada jawaban baru — abaikan.
                        if (nowMs - sentAt > 14_000) {
                            val tail = evalString("document.body.innerText.slice(-500)") ?: ""
                            if ("Still sending" in tail || "Connecting..." in tail) {
                                _streamPhase.value = StreamPhase.TIMEOUT
                                Log.w(TAG, "streamChat: Cloud VM muse.ai timeout (Still sending)")
                                throw MuseEngineException("Cloud VM muse.ai timeout (Still sending).")
                            }
                        }
                        continue
                    }
                    is SnapshotDecision.Emit -> {
                        // Teks berubah (termasuk kalau Muse merevisi jawaban):
                        // emit snapshot lengkap — konsumen mengganti, bukan menempel.
                        if (_streamPhase.value == StreamPhase.WAITING_FIRST) {
                            _streamPhase.value = StreamPhase.STREAMING
                            Log.d(TAG, "streamChat: streaming dimulai")
                        }
                        emit(decision.text)
                    }
                    is SnapshotDecision.Finish -> {
                        _streamPhase.value = StreamPhase.DONE
                        Log.d(TAG, "streamChat: selesai (stabil ${tracker.stable} polling, ${nowMs - tracker.lastChangeAt}ms tanpa token baru, stop=$hasStop)")
                        return@flow
                    }
                    is SnapshotDecision.Continue -> {
                        // Teks sama, tapi belum stabil cukup lama — polling lagi.
                    }
                }
            }
            // Keluar loop = deadline total tercapai tanpa selesai normal.
            _streamPhase.value = StreamPhase.TIMEOUT
            if (!tracker.gotFirst && System.currentTimeMillis() >= firstAnswerDeadline) {
                Log.w(TAG, "streamChat: timeout jawaban pertama 40 dtk")
                throw MuseStreamTimeoutException(
                    "Timeout menunggu jawaban pertama Muse (40 dtk).", "")
            }
            Log.w(TAG, "streamChat: timeout total ${timeoutSec} dtk (parsial ${tracker.lastEmitted?.length ?: 0} karakter)")
            throw MuseStreamTimeoutException(
                "Timeout total $timeoutSec detik.", tracker.lastEmitted.orEmpty())
        } finally {
            // Dibatalkan (mis. tombol Stop P0-2): jangan biarkan fase
            // menggantung di WAITING_FIRST / STREAMING.
            if (!currentCoroutineContext().isActive) {
                _streamPhase.value = StreamPhase.IDLE
                Log.d(TAG, "streamChat: dibatalkan, fase kembali IDLE")
            }
        }
    }.flowOn(Dispatchers.Default)

    fun destroy() {
        runCatching {
            webView.stopLoading()
            webView.destroy()
        }
    }
}
