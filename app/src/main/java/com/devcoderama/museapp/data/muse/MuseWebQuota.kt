package com.devcoderama.museapp.data.muse

import kotlinx.coroutines.delay

/** Kata kunci penanda dialog Usage, per bahasa UI web muse.ai. */
internal val USAGE_DIALOG_KEYWORDS = listOf("Usage", "Penggunaan", "用量", "使用量")

/** True kalau teks dialog mengandung bagian Usage (bahasa apa pun di atas). */
internal fun isUsageDialogText(txt: String): Boolean =
    USAGE_DIALOG_KEYWORDS.any { txt.contains(it, ignoreCase = true) }

/**
 * Baca kuota akun dari panel Settings web muse.ai (port engine.py quota()).
 * Panel: tombol dock "more" (Settings) -> menu Settings -> dialog General
 * -> Usage. Mengembalikan teks mentah dialog, atau null kalau panel tidak
 * muncul. Selector ada di `MuseWebEngine.Dom` (P2-1).
 *
 * P2-6: dipindah dari MuseWebEngine.kt tanpa perubahan logika — kelas ini
 * hanya memanggil API publik/internal engine ([MuseWebEngine.waitReady]
 * dan [MuseWebEngine.evalString]). [MuseWebEngine.readQuotaText] tetap
 * menjadi satu-satunya titik panggil dari luar.
 */
internal class MuseWebQuota(private val engine: MuseWebEngine) {

    private val quotaSettingsJs = """(function(){
        function visible(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';}
        var labels=[${MuseWebEngine.Dom.SETTINGS_LABELS_JS}];
        var b=[...document.querySelectorAll('${MuseWebEngine.Dom.DOCK_MORE}')].find(visible)
            ||[...document.querySelectorAll('${MuseWebEngine.Dom.BUTTONS}')].find(function(e){
                return visible(e)&&labels.includes((e.getAttribute('aria-label')||'').trim());});
        if(!b)return 'not-found';
        b.click();return 'clicked';
    })()"""

    private val quotaMenuJs = """(function(){
        function visible(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';}
        var labels=[${MuseWebEngine.Dom.SETTINGS_LABELS_JS}];
        function exact(e){return labels.includes((e.textContent||'').trim());}
        var b=[...document.querySelectorAll('${MuseWebEngine.Dom.MENU_ITEM}')].find(function(e){
                return visible(e)&&(exact(e)||[...e.querySelectorAll('${MuseWebEngine.Dom.MENU_ITEM_CHILD}')].some(exact));})
            ||[...document.querySelectorAll('${MuseWebEngine.Dom.MENU_BUTTONS}')]
                .find(function(e){return visible(e)&&exact(e);});
        if(!b)return 'not-found';
        b.click();return 'clicked';
    })()"""

    private val quotaDialogJs = """(function(){
        var d=[...${MuseWebEngine.Dom.DIALOG_QUERY_ALL}]
            .find(function(e){return e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';});
        return d?(d.innerText||''):'';
    })()"""

    private val quotaCloseJs = """(function(){
        var d=[...${MuseWebEngine.Dom.DIALOG_QUERY_ALL}]
            .find(function(e){return e.getClientRects().length>0;});
        if(!d)return 'no-dialog';
        var b=d.querySelector('${MuseWebEngine.Dom.DIALOG_CLOSE_BUTTON}');
        if(b){b.click();return 'closed';}
        return 'no-button';
    })()"""

    /** Baca teks panel Usage untuk akun yang sedang aktif di WebView. */
    suspend fun readQuotaText(): String? {
        if (!engine.waitReady()) return null
        val deadline = System.currentTimeMillis() + 8_000
        var clicked = false
        while (System.currentTimeMillis() < deadline) {
            if (engine.evalString(quotaSettingsJs) == "clicked") { clicked = true; break }
            delay(200)
        }
        if (!clicked) return null
        delay(600)
        val deadline2 = System.currentTimeMillis() + 8_000
        clicked = false
        while (System.currentTimeMillis() < deadline2) {
            if (engine.evalString(quotaMenuJs) == "clicked") { clicked = true; break }
            delay(200)
        }
        if (!clicked) return null
        val deadline3 = System.currentTimeMillis() + 12_000
        while (System.currentTimeMillis() < deadline3) {
            val txt = engine.evalString(quotaDialogJs).orEmpty()
            if (isUsageDialogText(txt)) {
                engine.evalString(quotaCloseJs)
                return txt
            }
            delay(300)
        }
        engine.evalString(quotaCloseJs)
        return null
    }
}
