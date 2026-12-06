package com.devcoderama.museapp.data.muse

/**
 * Logika snapshot streaming (P1-8, diekstrak dari MuseWebEngine.streamChat).
 *
 * Fungsi murni, tanpa WebView / Android / coroutine — supaya bisa diuji
 * dengan unit test JVM biasa. Kontrak aliran (P0-3):
 *
 * - Tiap emit adalah TEKS LENGKAP jawaban sejauh ini (snapshot), BUKAN
 *   delta. Konsumen harus MENGGANTI teks streaming dengan nilai emit
 *   terbaru, bukan menempelkannya — Muse bisa merevisi bagian awal
 *   jawabannya, dan delta berbasis prefix akan menduplikasi teks di UI.
 * - Bubble lama sebelum kirim diabaikan lewat [baseCount]/[baseText]
 *   dari pollChat() sebelum sendPrompt(): teks kosong, atau jumlah
 *   bubble tidak bertambah dan teksnya sama dengan sebelum kirim.
 * - Selesai kalau teks tidak berubah selama >= 15 polling berturut-turut
 *   DAN >= 1 dtk sejak token terakhir, dengan tombol Stop sudah hilang;
 *   atau teks diam 80 polling walau tombol Stop masih tampil (macet).
 * - Dua timeout terpisah (P0-3): jawaban pertama 40 dtk, total
 *   [timeoutSec] default 300 dtk — helper [isFirstAnswerTimedOut] dan
 *   [isTotalTimedOut] di bawah, supaya pemisahannya ikut teruji.
 */
sealed interface SnapshotDecision {
    /** Poll ini bukan jawaban baru — bubble lama / belum ada token. */
    data object Ignore : SnapshotDecision

    /** Jawaban berubah (termasuk revisi): ganti teks dengan [text]. */
    data class Emit(val text: String) : SnapshotDecision

    /** Teks tidak berubah lagi — streaming selesai, jangan emit ulang. */
    data object Finish : SnapshotDecision

    /** Teks sama seperti emit terakhir, tapi belum memenuhi syarat selesai. */
    data object Continue : SnapshotDecision
}

class StreamSnapshotTracker(
    private val baseCount: Int,
    private val baseText: String,
) {
    var lastEmitted: String? = null
        private set
    var gotFirst: Boolean = false
        private set
    var stable: Int = 0
        private set
    var lastChangeAt: Long = 0L
        private set

    /**
     * Satu hasil polling bubble terakhir.
     *
     * @param count jumlah bubble yang terlihat saat poll (dari pollChat).
     * @param cur teks bubble terakhir saat ini.
     * @param hasStop tombol Stop muse.ai masih tampil atau tidak.
     * @param nowMs jam saat poll, milidetik (System.currentTimeMillis()).
     */
    fun step(count: Int, cur: String, hasStop: Boolean, nowMs: Long): SnapshotDecision {
        if (cur.isEmpty() || (count <= baseCount && cur == baseText)) return SnapshotDecision.Ignore
        if (cur != lastEmitted) {
            lastEmitted = cur
            stable = 0
            lastChangeAt = nowMs
            gotFirst = true
            return SnapshotDecision.Emit(cur)
        }
        stable++
        val idleMs = nowMs - lastChangeAt
        val stopGoneFinished = !hasStop && stable >= STABLE_POLLS_TO_FINISH && idleMs >= STABLE_MS_TO_FINISH
        val stopStuckFinished = hasStop && stable >= STABLE_POLLS_WITH_STOP
        return if (stopGoneFinished || stopStuckFinished) SnapshotDecision.Finish else SnapshotDecision.Continue
    }

    companion object {
        /** Timeout jawaban pertama (P0-3): 40 dtk sejak prompt terkirim. */
        const val FIRST_ANSWER_TIMEOUT_MS = 40_000L

        /** Minimal polling stabil berturut-turut sebelum dianggap selesai. */
        const val STABLE_POLLS_TO_FINISH = 15

        /** Minimal jeda tanpa token baru sebelum dianggap selesai. */
        const val STABLE_MS_TO_FINISH = 1_000L

        /** Stabil selama ini dengan tombol Stop masih tampil = macet, selesaikan. */
        const val STABLE_POLLS_WITH_STOP = 80

        /** true kalau sejak [sentAtMs] sudah lewat 40 dtk tanpa jawaban pertama. */
        fun isFirstAnswerTimedOut(nowMs: Long, sentAtMs: Long): Boolean =
            nowMs - sentAtMs >= FIRST_ANSWER_TIMEOUT_MS

        /** true kalau sejak [sentAtMs] sudah lewat [timeoutSec] detik (total). */
        fun isTotalTimedOut(nowMs: Long, sentAtMs: Long, timeoutSec: Int = 300): Boolean =
            nowMs - sentAtMs >= timeoutSec * 1_000L
    }
}
