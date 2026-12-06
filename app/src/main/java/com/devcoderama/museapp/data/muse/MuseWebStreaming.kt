package com.devcoderama.museapp.data.muse

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Hasil satu polling bubble jawaban: jumlah bubble, teks terakhir, ada tombol Stop. */
data class PollResult(val count: Int, val text: String, val hasStop: Boolean)

private const val TAG = "MuseWebEngine"
/** Timeout jawaban pertama (P0-3): 40 dtk sejak prompt terkirim. */
private const val FIRST_ANSWER_TIMEOUT_MS = StreamSnapshotTracker.FIRST_ANSWER_TIMEOUT_MS
// Ambang stabil/selesai tinggal di StreamSnapshotTracker (P1-8)
// — satu sumber kebenaran, supaya engine dan test tidak menyimpang.

/**
 * Kirim prompt + polling/streaming jawaban dari halaman web muse.ai —
 * porting langsung dari engine.py (muse2api).
 *
 * P2-6: dipindah dari MuseWebEngine.kt tanpa perubahan logika — kelas ini
 * hanya memanggil API engine ([MuseWebEngine.eval], [MuseWebEngine.evalString],
 * [MuseWebEngine.waitReady], [MuseWebEngine.loadThreadNew]) dan state
 * internal-nya (fase streaming, suppressNextThreadReset). [MuseWebEngine]
 * tetap menjadi satu-satunya titik panggil dari luar: [MuseWebEngine.pollChat],
 * [MuseWebEngine.sendPrompt], [MuseWebEngine.stopChat], dan
 * [MuseWebEngine.streamChat] hanya meneruskan ke sini.
 */
internal class MuseWebStreaming(private val engine: MuseWebEngine) {

    private val pollJs = """(function(){
        var scope=${MuseWebEngine.Dom.CHAT_SCOPE_QUERY};
        var candidates=[scope].concat([].slice.call(document.querySelectorAll('${MuseWebEngine.Dom.SCROLL_CANDIDATE}')));
        for(var i=0;i<candidates.length;i++){
            var e=candidates[i];
            if(e&&e.scrollHeight>e.clientHeight+100){e.scrollTop=e.scrollHeight;break;}
        }
        var bs=[].slice.call(scope.querySelectorAll('${MuseWebEngine.Dom.BUBBLE}'))
            .filter(function(b){return /${MuseWebEngine.Dom.AGENT_BUBBLE_CLASS}/.test(b.className||'');});
        var nonEmpty=bs.filter(function(b){return ((b.innerText||'').trim().length)>0;});
        var txt=nonEmpty.length?(nonEmpty[nonEmpty.length-1].innerText||'').trim():'';
        var stop=!!(${MuseWebEngine.Dom.STOP_BUTTON_QUERY});
        return JSON.stringify({cnt:nonEmpty.length,txt:txt,stop:stop});
    })()"""

    suspend fun pollChat(): PollResult {
        val raw = engine.evalString(pollJs) ?: return PollResult(0, "", false)
        return runCatching {
            val o = JSONObject(raw)
            PollResult(o.optInt("cnt"), o.optString("txt"), o.optBoolean("stop"))
        }.getOrDefault(PollResult(0, "", false))
    }

    private val sendButtonJs = """(function(){
        function visible(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';}
        var ta=document.activeElement;
        if(!ta||!ta.matches('${MuseWebEngine.Dom.TEXTAREA}')||!visible(ta)){ta=Array.from(${MuseWebEngine.Dom.TEXTAREA_ALL_QUERY}).find(visible);}
        if(!ta)return null;
        var label=/${MuseWebEngine.Dom.SEND_LABEL_PATTERN}/i;
        var testId=/${MuseWebEngine.Dom.SEND_TESTID_PATTERN}/i;
        function isSend(b){
            if(!visible(b)||b.closest('${MuseWebEngine.Dom.SEND_EXCLUSION}'))return false;
            return label.test((b.getAttribute('aria-label')||'').trim())
                ||testId.test((b.getAttribute('data-testid')||'').trim())
                ||label.test((b.innerText||'').trim());
        }
        for(var r=ta.parentElement;r&&r!==document.body;r=r.parentElement){
            var b=Array.from(r.querySelectorAll('${MuseWebEngine.Dom.BUTTONS}')).find(isSend);
            if(b)return b;
            if(r.matches('${MuseWebEngine.Dom.SEND_BOUNDARY}'))break;
        }
        return null;
    })()"""

    private suspend fun clickSend(): String {
        val js = "(function(){var b=$sendButtonJs;" +
            "if(!b)return 'no-button';" +
            "if(b.disabled||b.matches(':disabled')||b.getAttribute('aria-disabled')==='true')return 'disabled';" +
            "b.click();return 'clicked';})()"
        return engine.evalString(js) ?: "error"
    }

    /**
     * Klik tombol Stop di composer web muse.ai (P0-2, tombol Stop).
     * Selector terpusat di MuseWebEngine.Dom.STOP_BUTTON_QUERY (sama dengan yang dipakai
     * pollJs / resetThreadIfNeeded): data-testid hatch-composer-stop-button,
     * lalu fallback aria-label Stop.
     * Mengembalikan true kalau tombol ditemukan dan diklik; false kalau
     * tombol tidak ada (mis. Muse sudah selesai menjawab sendiri).
     * Tidak melempar — pemanggil (repository) memperlakukannya best effort.
     */
    suspend fun stopChat(): Boolean {
        val js = """(function(){
            var b=${MuseWebEngine.Dom.STOP_BUTTON_QUERY};
            if(!b)return 'not-found';
            b.click();return 'clicked';
        })()"""
        return engine.evalString(js) == "clicked"
    }

    suspend fun sendPrompt(prompt: String): Boolean {
        withContext(Dispatchers.Main) {
            engine.eval("""(function(){var ta=${MuseWebEngine.Dom.TEXTAREA_QUERY};
                if(ta){ta.scrollIntoView({block:'center'});ta.focus();}})()""")
        }
        delay(100)
        // React prototype setter + event input/change — persis engine.py _send().
        val setterJs = "(function(t){var ta=${MuseWebEngine.Dom.TEXTAREA_QUERY};" +
            "if(!ta)return 0;ta.focus();" +
            "var s=Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set;" +
            "s.call(ta,t);" +
            "ta.dispatchEvent(new Event('input',{bubbles:true}));" +
            "ta.dispatchEvent(new Event('change',{bubbles:true}));" +
            "return (ta.value||'').length;})(${JSONObject.quote(prompt)})"
        val len = engine.evalString(setterJs)?.toIntOrNull() ?: 0
        if (len == 0) throw MuseEngineException("Tidak bisa mengisi kotak chat muse.ai — halaman mungkin belum siap / sesi habis.")
        val deadline = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < deadline) {
            if (clickSend() == "clicked") return true
            delay(80)
        }
        // Fallback: Enter di textarea (keyCode/which disertakan — sebagian
        // handler React memeriksa keyCode 13, bukan hanya e.key).
        withContext(Dispatchers.Main) {
            engine.eval("""(function(){var ta=${MuseWebEngine.Dom.TEXTAREA_QUERY};
                if(!ta)return;ta.focus();
                var init={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true};
                ta.dispatchEvent(new KeyboardEvent('keydown',init));
                ta.dispatchEvent(new KeyboardEvent('keyup',init));})()""")
        }
        delay(1000)
        val stillThere = engine.evalString("(${MuseWebEngine.Dom.TEXTAREA_QUERY}||{value:''}).value")?.isNotEmpty() ?: true
        return !stillThere
    }

    suspend fun resetThreadIfNeeded(): Boolean {
        val js = """(function(){
            var d=document.querySelector('${MuseWebEngine.Dom.DIALOG_ROLE_ONLY}');
            if(d){var b=d.querySelector('${MuseWebEngine.Dom.DIALOG_CLOSE_BUTTON_ANY}');if(b)b.click();}
            var scope=${MuseWebEngine.Dom.CHAT_SCOPE_QUERY};
            var bubbleCount=scope?scope.querySelectorAll('${MuseWebEngine.Dom.BUBBLE}').length:0;
            var hasAtts=document.querySelectorAll('${MuseWebEngine.Dom.ATTACHMENT_TESTID_PREFIX}').length>0;
            var hasStop=!!(${MuseWebEngine.Dom.STOP_BUTTON_QUERY});
            var bodyTxt=document.body?(document.body.innerText||''):'';
            var hasStuck=bodyTxt.indexOf('Still sending')!==-1||bodyTxt.indexOf('Connecting...')!==-1;
            if(hasStop||hasStuck||hasAtts)return true;
            return bubbleCount>=24;
        })()"""
        return engine.evalString(js) == "true"
    }

    /**
     * Pemulihan jawaban pertama (kasus 2026-12-07): pesan terkirim dan Muse
     * sudah menjawab di thread web, tapi polling streaming tidak melihat
     * bubble apa pun selama 40 dtk — WebView ini basi (socket streaming
     * stall di data lambat) atau halamannya tidak sempat me-render.
     * Jawaban itu sudah menjadi riwayat di server, jadi muat ulang thread
     * web aktual dan baca bubble terakhir dari riwayat. Mengembalikan teks
     * jawaban kalau ketemu dan BUKAN bubble lama sebelum kirim; null kalau
     * tidak ada / bukan jawaban baru / tidak sedang di thread web.
     *
     * Lenis (revisi 2026-12-07, setelah timeout tetap terjadi di v0.3.117):
     * - Reload TIDAK lagi menunggu waitReady(): di data lambat, halaman
     *   thread yang berat bisa gagal lolos cek waitReady (textarea /
     *   hydrate) sampai 60 dtk padahal riwayat bubble sudah ter-render —
     *   cek itu dulu yang membunuh pemulihan sebelum sempat polling.
     *   Pemulihan kini membaca bubble langsung lewat polling sampai 30 dtk.
     * - Kalau ID thread web belum diketahui (URL masih /thread/new karena
     *   navigasi SPA telat/stall), jangan langsung menyerah — polling
     *   halaman saat ini, siapa tahu navigasi + jawaban muncul belakangan.
     */
    private suspend fun tryRecoverFirstAnswer(baseCount: Int, baseText: String): String? {
        currentCoroutineContext().ensureActive()
        val webId = engine.currentWebThreadId()
        if (webId != null) {
            Log.d(TAG, "streamChat: coba pulihkan jawaban dari thread web $webId")
            engine.reloadCurrentThread(waitReady = false)
        } else {
            Log.d(TAG, "streamChat: coba pulihkan jawaban (thread web belum diketahui, polling halaman saat ini)")
        }
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            val (cnt, txt, _) = pollChat()
            if (txt.isNotBlank() && (cnt > baseCount || txt != baseText)) return txt
            delay(500)
        }
        return null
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
     * Pemulihan jawaban pertama: kalau 40 dtk berlalu tanpa bubble apa pun,
     * sebelum melempar timeout aplikasi mencoba sekali memulihkan jawaban
     * dari thread web ([tryRecoverFirstAnswer]) — pesan bisa saja sudah
     * terjawab di server sementara WebView ini basi (socket streaming
     * stall). Kalau ketemu, jawaban itu di-emit dan streaming selesai
     * normal (plus ID thread web ikut tersimpan oleh pemanggil).
     *
     * Fase (fase streaming) berjalan IDLE -> WAITING_FIRST -> STREAMING ->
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
        if (!engine.waitReady()) throw MuseEngineException("Halaman muse.ai tidak siap (textarea tidak muncul) — cek login / jaringan.")
        // P0-4: kalau baru saja membuka thread lama, JANGAN reset ke /thread/new.
        // Flag dikonsumsi di sini — sekali pakai, stream berikutnya normal lagi.
        val suppressReset = engine.suppressNextThreadReset
        engine.suppressNextThreadReset = false
        if (!suppressReset && resetThreadIfNeeded()) {
            // P0-6: flow ini jalan di Default, tapi loadUrl wajib Main.
            withContext(Dispatchers.Main) { engine.loadThreadNew() }
            // Tunggu siap 60 dtk (default), bukan 12 dtk: halaman baru di
            // VM dingin + data lambat butuh waktu lebih lama untuk hydrate;
            // 12 dtk terlalu cepat menyerah jadi "Gagal membuka thread baru".
            if (!engine.waitReady()) throw MuseEngineException("Gagal membuka thread baru.")
        }
        val (baseCount, baseText, _) = pollChat()
        if (!sendPrompt(prompt)) throw MuseEngineException("Pesan tidak terkirim (tombol Send tidak merespons).")
        val sentAt = System.currentTimeMillis()
        val firstAnswerDeadline = sentAt + FIRST_ANSWER_TIMEOUT_MS
        val totalDeadline = sentAt + timeoutSec * 1000L
        Log.d(TAG, "streamChat: menunggu jawaban pertama (timeout pertama 40 dtk, total ${timeoutSec} dtk)")
        engine.setStreamPhase(StreamPhase.WAITING_FIRST)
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
                    // Sebelum menyerah: coba pulihkan jawaban dari thread
                    // web (sudah jadi riwayat di server) — lihat
                    // tryRecoverFirstAnswer. Kalau ketemu, streaming
                    // dianggap selesai normal, bukan timeout.
                    val recovered = tryRecoverFirstAnswer(baseCount, baseText)
                    if (recovered != null) {
                        engine.setStreamPhase(StreamPhase.DONE)
                        Log.d(TAG, "streamChat: jawaban dipulihkan dari thread web (${recovered.length} karakter)")
                        emit(recovered)
                        return@flow
                    }
                    engine.setStreamPhase(StreamPhase.TIMEOUT)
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
                            val tail = engine.evalString("document.body.innerText.slice(-500)") ?: ""
                            if ("Still sending" in tail || "Connecting..." in tail) {
                                engine.setStreamPhase(StreamPhase.TIMEOUT)
                                Log.w(TAG, "streamChat: Cloud VM muse.ai timeout (Still sending)")
                                throw MuseEngineException("Cloud VM muse.ai timeout (Still sending).")
                            }
                        }
                        continue
                    }
                    is SnapshotDecision.Emit -> {
                        // Teks berubah (termasuk kalau Muse merevisi jawaban):
                        // emit snapshot lengkap — konsumen mengganti, bukan menempel.
                        if (engine.currentPhase == StreamPhase.WAITING_FIRST) {
                            engine.setStreamPhase(StreamPhase.STREAMING)
                            Log.d(TAG, "streamChat: streaming dimulai")
                        }
                        emit(decision.text)
                    }
                    is SnapshotDecision.Finish -> {
                        engine.setStreamPhase(StreamPhase.DONE)
                        Log.d(TAG, "streamChat: selesai (stabil ${tracker.stable} polling, ${nowMs - tracker.lastChangeAt}ms tanpa token baru, stop=$hasStop)")
                        return@flow
                    }
                    is SnapshotDecision.Continue -> {
                        // Teks sama, tapi belum stabil cukup lama — polling lagi.
                    }
                }
            }
            // Keluar loop = deadline total tercapai tanpa selesai normal.
            engine.setStreamPhase(StreamPhase.TIMEOUT)
            if (!tracker.gotFirst && System.currentTimeMillis() >= firstAnswerDeadline) {
                val recovered = tryRecoverFirstAnswer(baseCount, baseText)
                if (recovered != null) {
                    engine.setStreamPhase(StreamPhase.DONE)
                    Log.d(TAG, "streamChat: jawaban dipulihkan dari thread web (${recovered.length} karakter)")
                    emit(recovered)
                    return@flow
                }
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
                engine.setStreamPhase(StreamPhase.IDLE)
                Log.d(TAG, "streamChat: dibatalkan, fase kembali IDLE")
            }
        }
    }.flowOn(Dispatchers.Default)
}
