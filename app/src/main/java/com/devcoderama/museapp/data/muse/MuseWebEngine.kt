package com.devcoderama.museapp.data.muse

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume

class MuseEngineException(message: String) : RuntimeException(message)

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
 *   -> polling 60ms bubble terakhir (div hatch-chat-groupable-bubble +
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
        // Biarkan User-Agent bawaan WebView (Chrome Mobile) — muse.ai mengenalinya.
        webViewClient = WebViewClient()
        // Jembatan lampiran (v0.4): saat halaman web membuka file picker
        // (karena attachFile() mengklik tombol lampiran composer), serahkan
        // Uri file yang dipilih user di aplikasi — tanpa membuka picker sistem.
        webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                val uri = pendingAttachment ?: return false
                pendingAttachment = null
                chooserFired = true
                filePathCallback.onReceiveValue(arrayOf(uri))
                return true
            }
        }
    }

    /** Lampiran yang menunggu diserahkan ke file picker web (lihat attachFile). */
    private var pendingAttachment: Uri? = null

    /** true begitu onShowFileChooser terpanggil (tanda tombol lampiran bekerja). */
    @Volatile
    private var chooserFired = false

    private val cookieManager: CookieManager = CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(webView, true)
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
                    cookieManager.setCookie("https://muse.ai", cookie) { _ -> cont.resume(Unit) }
                }
            }
            cookieManager.flush()
        }
    }

    suspend fun removeMuseCookies() {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                cookieManager.removeAllCookies { _ -> cont.resume(Unit) }
            }
            cookieManager.flush()
        }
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

    fun loadHome() {
        checkMain()
        webView.loadUrl("https://muse.ai/")
    }

    // ---------- JS helpers ----------

    private fun checkMain() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "WebView harus di main thread" }
    }

    /** Jalankan JS, kembalikan nilai mentah dari callback evaluateJavascript. */
    private suspend fun eval(rawJs: String): String? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript(rawJs) { value -> cont.resume(value) }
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
        if (!document.querySelector('textarea')) return 'no-ta';
        var h = document.querySelector('[data-hatch-shell-hydration-state]');
        if (h && h.getAttribute('data-hatch-shell-hydration-state') !== 'hydrated') return 'hydrating';
        var b = document.body ? (document.body.innerText || '') : '';
        if (b.indexOf('Connecting...') !== -1) return 'connecting';
        if (document.querySelector('textarea').disabled) return 'input-disabled';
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
        var labels=['Settings','設定','设置'];
        var b=[...document.querySelectorAll('[data-testid="hatch-dock-more"]')].find(visible)
            ||[...document.querySelectorAll('button,[role=button]')].find(function(e){
                return visible(e)&&labels.includes((e.getAttribute('aria-label')||'').trim());});
        if(!b)return 'not-found';
        b.click();return 'clicked';
    })()"""

    private val quotaMenuJs = """(function(){
        function visible(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';}
        var labels=['Settings','設定','设置'];
        function exact(e){return labels.includes((e.textContent||'').trim());}
        var b=[...document.querySelectorAll('[role=menuitem]')].find(function(e){
                return visible(e)&&(exact(e)||[...e.querySelectorAll('span,div')].some(exact));})
            ||[...document.querySelectorAll('[role=menu] button,[role=menu] span,[role=menu] div')]
                .find(function(e){return visible(e)&&exact(e);});
        if(!b)return 'not-found';
        b.click();return 'clicked';
    })()"""

    private val quotaDialogJs = """(function(){
        var d=[...document.querySelectorAll('[role=dialog],[aria-modal=true]')]
            .find(function(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';});
        return d?(d.innerText||''):'';
    })()"""

    private val quotaCloseJs = """(function(){
        var d=[...document.querySelectorAll('[role=dialog],[aria-modal=true]')]
            .find(function(e){return e.getClientRects().length>0;});
        if(!d)return 'no-dialog';
        var b=d.querySelector('button[aria-label*="close" i],button[aria-label*="Close"]');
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

    private val pollJs = """(function(){
        var els=[...document.querySelectorAll('*')].filter(function(e){
            var s=getComputedStyle(e);
            return (s.overflowY==='auto'||s.overflowY==='scroll')&&e.scrollHeight>e.clientHeight+100;});
        els.sort(function(a,b){return b.scrollHeight-a.scrollHeight;});
        if(els[0])els[0].scrollTop=els[0].scrollHeight;
        var scope=document.querySelector('main,[class*="chat-scroll"],[class*="hatch-chat-scroll"]')||document.body;
        var bs=[].slice.call(scope.querySelectorAll('div[class*="hatch-chat-groupable-bubble"]'))
            .filter(function(b){return /hatch-agent-bubble-bg/.test(b.className||'');});
        var nonEmpty=bs.filter(function(b){return ((b.innerText||'').trim().length)>0;});
        var txt=nonEmpty.length?(nonEmpty[nonEmpty.length-1].innerText||'').trim():'';
        var stop=!!(document.querySelector('[data-testid="hatch-composer-stop-button"]')
            ||document.querySelector('button[aria-label*="Stop" i]')
            ||document.querySelector('button[aria-label*="停止"]'));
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
        if(!ta||!ta.matches('textarea')||!visible(ta)){ta=Array.from(document.querySelectorAll('textarea')).find(visible);}
        if(!ta)return null;
        var label=/^(?:send(?:\\s+message)?|发送(?:消息)?|發送(?:訊息)?|傳送(?:訊息)?|送出)$/i;
        var testId=/^(?:hatch-composer-send-button|composer-send-button|send-button)$/i;
        function isSend(b){
            if(!visible(b)||b.closest('aside,nav,[role="navigation"],div[class*="chat-user-bubble"],div[class*="group/msg"],div[class*="hatch-chat-groupable-bubble"]'))return false;
            return label.test((b.getAttribute('aria-label')||'').trim())
                ||testId.test((b.getAttribute('data-testid')||'').trim())
                ||label.test((b.innerText||'').trim());
        }
        for(var r=ta.parentElement;r&&r!==document.body;r=r.parentElement){
            var b=Array.from(r.querySelectorAll('button,[role="button"]')).find(isSend);
            if(b)return b;
            if(r.matches('form,main,[role="main"]'))break;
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

    suspend fun sendPrompt(prompt: String): Boolean {
        withContext(Dispatchers.Main) {
            eval("""(function(){var ta=document.querySelector('textarea');
                if(ta){ta.scrollIntoView({block:'center'});ta.focus();}})()""")
        }
        delay(100)
        // React prototype setter + event input/change — persis engine.py _send().
        val setterJs = "(function(t){var ta=document.querySelector('textarea');" +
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
            eval("""(function(){var ta=document.querySelector('textarea');
                if(!ta)return;ta.focus();
                ta.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',bubbles:true}));
                ta.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',bubbles:true}));})()""")
        }
        delay(1000)
        val stillThere = evalString("(document.querySelector('textarea')||{value:''}).value")?.isNotEmpty() ?: true
        return !stillThere
    }

    suspend fun resetThreadIfNeeded(): Boolean {
        val js = """(function(){
            var d=document.querySelector('[role="dialog"]');
            if(d){var b=d.querySelector('button[aria-label*="close" i],button');if(b)b.click();}
            var scope=document.querySelector('main,[class*="chat-scroll"],[class*="hatch-chat-scroll"]')||document.body;
            var bubbleCount=scope?scope.querySelectorAll('div[class*="hatch-chat-groupable-bubble"]').length:0;
            var hasAtts=document.querySelectorAll('[data-testid^="hatch-chat-attachment-presentation-"]').length>0;
            var hasStop=!!(document.querySelector('[data-testid="hatch-composer-stop-button"]')
                ||document.querySelector('button[aria-label*="Stop" i]')
                ||document.querySelector('button[aria-label*="停止"]'));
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
     */
    suspend fun attachFile(uri: Uri): Boolean {
        pendingAttachment = uri
        chooserFired = false
        val js = """(function(){
            var btns=document.querySelectorAll('button,[role="button"]');
            for(var i=0;i<btns.length;i++){
                var b=btns[i];
                var label=((b.getAttribute('aria-label')||'')+' '+(b.getAttribute('title')||'')+' '+(b.innerText||'')).toLowerCase();
                if(label.indexOf('attach')>=0||label.indexOf('upload')>=0||label.indexOf('lampirkan')>=0||label.indexOf('file')>=0){b.click();return 'clicked';}
            }
            var inp=document.querySelector('input[type=file]');
            if(inp){inp.click();return 'input';}
            return 'none';
        })()"""
        evalString(js)
        repeat(50) {
            if (chooserFired) return true
            delay(100)
        }
        pendingAttachment = null
        return chooserFired
    }

    /**
     * Chat streaming: kirim prompt, lalu polling bubble terakhir tiap 60ms.
     * Emit hanya delta teks baru. Selesai kalau tombol Stop hilang + teks
     * stabil 3x polling (~0.18 dtk), atau timeout.
     */
    fun streamChat(prompt: String, timeoutSec: Int = 300): Flow<String> = flow {
        if (!waitReady()) throw MuseEngineException("Halaman muse.ai tidak siap (textarea tidak muncul) — cek login / jaringan.")
        if (resetThreadIfNeeded()) {
            loadThreadNew()
            if (!waitReady(12_000)) throw MuseEngineException("Gagal membuka thread baru.")
        }
        val (baseCount, baseText, _) = pollChat()
        if (!sendPrompt(prompt)) throw MuseEngineException("Pesan tidak terkirim (tombol Send tidak merespons).")
        val sentAt = System.currentTimeMillis()
        val deadline = sentAt + timeoutSec * 1000L
        var sent = ""
        var last: String? = null
        var stable = 0
        var gotFirst = false
        while (System.currentTimeMillis() < deadline) {
            delay(60)
            val (cnt, cur, hasStop) = pollChat()
            if (cur.isEmpty() || (cnt <= baseCount && cur == baseText)) {
                if (System.currentTimeMillis() - sentAt > 14_000) {
                    val tail = evalString("document.body.innerText.slice(-500)") ?: ""
                    if ("Still sending" in tail || "Connecting..." in tail) {
                        throw MuseEngineException("Cloud VM muse.ai timeout (Still sending).")
                    }
                }
                continue
            }
            val delta = if (cur.startsWith(sent)) cur.substring(sent.length) else cur
            if (delta.isNotEmpty()) {
                sent = cur
                last = cur
                stable = 0
                gotFirst = true
                emit(delta)
            } else if (cur == last) {
                stable++
                if (!hasStop && stable >= 3) return@flow
                if (hasStop && stable >= 80) return@flow
            }
        }
        if (!gotFirst) throw MuseEngineException("Timeout menunggu jawaban pertama Muse (40 dtk).")
    }.flowOn(Dispatchers.Main)

    fun destroy() {
        runCatching {
            webView.stopLoading()
            webView.destroy()
        }
    }
}
