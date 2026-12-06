package com.devcoderama.museapp.data.muse

import android.net.Uri
import kotlinx.coroutines.delay

/**
 * Tempel satu lampiran ke composer web muse.ai (v0.4).
 * Klik tombol lampiran (paperclip / "Attach") di composer; begitu halaman
 * membuka file picker, onShowFileChooser di [MuseWebEngine] menyerahkan
 * Uri file user. Mengembalikan true kalau picker web terpanggil (= file
 * diterima halaman). False kalau composer web tidak punya tombol lampiran
 * / input file — pemanggil lalu mengirim teks saja dan lampiran tetap
 * tampil lokal di bubble (lihat AttachmentView). Selector web bisa berubah
 * sewaktu-waktu (lihat `MuseWebEngine.Dom`).
 *
 * Thread-safety & timeout (P1-2):
 * - Pending disimpan di AtomicReference di engine; kalau sudah ada
 *   lampiran lain yang menunggu, panggilan ini ditolak (false) supaya
 *   tidak menimpa.
 * - Kalau picker tidak terpanggil dalam 5 detik (50 x 100ms), pending
 *   dibersihkan di finally — lampiran basi tidak akan diserahkan ke
 *   picker berikutnya.
 * - Kalau coroutine dibatalkan saat menunggu (mis. user tekan Stop),
 *   finally yang sama membersihkan pending, dan CancellationException
 *   diteruskan apa adanya (tidak ditelan jadi false).
 *
 * P2-6: dipindah dari MuseWebEngine.kt tanpa perubahan logika — kelas ini
 * hanya memakai state internal engine (pendingAttachment / chooserFired)
 * dan [MuseWebEngine.evalString]. [MuseWebEngine.attachFile] tetap
 * menjadi satu-satunya titik panggil dari luar.
 */
internal class MuseWebAttachments(private val engine: MuseWebEngine) {

    private val attachButtonJs = """(function(){
            var btns=document.querySelectorAll('${MuseWebEngine.Dom.BUTTONS}');
            for(var i=0;i<btns.length;i++){
                var b=btns[i];
                var label=((b.getAttribute('aria-label')||'')+' '+(b.getAttribute('title')||'')+' '+(b.innerText||'')).toLowerCase();
                if(label.indexOf('attach')>=0||label.indexOf('upload')>=0||label.indexOf('lampirkan')>=0||label.indexOf('file')>=0){b.click();return 'clicked';}
            }
            var inp=document.querySelector('${MuseWebEngine.Dom.FILE_INPUT}');
            if(inp){inp.click();return 'input';}
            return 'none';
        })()"""

    suspend fun attachFile(uri: Uri): Boolean {
        if (!engine.pendingAttachment.compareAndSet(null, uri)) return false
        engine.chooserFired = false
        try {
            engine.evalString(attachButtonJs)
            repeat(50) {
                if (engine.chooserFired) return true
                delay(100)
            }
            return false
        } finally {
            // Hanya bersihkan kalau masih Uri kita sendiri: kalau chooser
            // sudah mengambilnya (getAndSet(null)), compareAndSet gagal
            // dan tidak mengubah apa-apa — lampiran berikutnya aman.
            engine.pendingAttachment.compareAndSet(uri, null)
        }
    }
}
