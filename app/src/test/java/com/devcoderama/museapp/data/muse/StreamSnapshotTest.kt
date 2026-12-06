package com.devcoderama.museapp.data.muse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test StreamSnapshotTracker — logika snapshot murni yang diekstrak
 * dari MuseWebEngine.streamChat() (P1-8). Tanpa WebView, tanpa coroutine.
 *
 * Kontrak yang diuji (P0-3): tiap emit adalah snapshot LENGKAP jawaban,
 * konsumen MENGGANTI teks (replace), bukan menempel delta. Revisi jawaban
 * Muse tidak boleh menduplikasi teks di UI.
 */
class StreamSnapshotTest {

    private fun tracker() = StreamSnapshotTracker(baseCount = 2, baseText = "Halo lama")

    @Test
    fun oldBubble_isIgnored() {
        val t = tracker()
        // Bubble lama: jumlah tidak bertambah dan teks sama dengan sebelum kirim.
        assertEquals(SnapshotDecision.Ignore, t.step(count = 2, cur = "Halo lama", hasStop = false, nowMs = 1000))
        assertEquals(SnapshotDecision.Ignore, t.step(count = 1, cur = "Halo lama", hasStop = false, nowMs = 1000))
        assertFalse(t.gotFirst)
        assertNull(t.lastEmitted)
    }

    @Test
    fun emptyText_isIgnored() {
        val t = tracker()
        assertEquals(SnapshotDecision.Ignore, t.step(count = 5, cur = "", hasStop = false, nowMs = 1000))
        assertFalse(t.gotFirst)
    }

    @Test
    fun firstSnapshot_emitsFullText() {
        val t = tracker()
        assertEquals(SnapshotDecision.Emit("Halo"), t.step(count = 3, cur = "Halo", hasStop = true, nowMs = 0))
        assertTrue(t.gotFirst)
        assertEquals("Halo", t.lastEmitted)
    }

    @Test
    fun growingAnswer_emitsEachSnapshot() {
        val t = tracker()
        assertEquals(SnapshotDecision.Emit("Halo"), t.step(3, "Halo", true, 0))
        assertEquals(SnapshotDecision.Emit("Halo dunia"), t.step(3, "Halo dunia", true, 120))
        assertEquals(SnapshotDecision.Emit("Halo dunia!"), t.step(3, "Halo dunia!", true, 240))
        assertEquals("Halo dunia!", t.lastEmitted)
    }

    @Test
    fun consumerReplacesText_neverDuplicates() {
        // Simulasi konsumen (ChatViewModel): _streamingText = emit terbaru.
        val t = tracker()
        var shown = ""
        for ((count, text, now) in listOf(
            Triple(3, "Jawaban", 0L),
            Triple(3, "Jawaban lengkap", 120L),
            Triple(3, "Jawaban lengkap sekali", 240L),
        )) {
            val decision = t.step(count, text, true, now)
            assertTrue(decision is SnapshotDecision.Emit)
            shown = (decision as SnapshotDecision.Emit).text // REPLACE, bukan +=
        }
        assertEquals("Jawaban lengkap sekali", shown)
        // Kalau ditempel (append) bukannya diganti, teks lama akan
        // muncul berulang di dalam hasil akhir — itu tidak boleh terjadi.
        assertFalse(shown.contains("JawabanJawaban"))
        assertFalse(shown.contains("Jawaban lengkapJawaban"))
    }

    @Test
    fun revisedAnswer_emitsFullRevisedText() {
        val t = tracker()
        var shown = ""
        val first = t.step(3, "Jawaban A", true, 0)
        shown = (first as SnapshotDecision.Emit).text
        // Muse merevisi awal jawaban: snapshot baru menggantikan yang lama.
        val revised = t.step(3, "Jawaban B direvisi", true, 120)
        assertEquals(SnapshotDecision.Emit("Jawaban B direvisi"), revised)
        shown = (revised as SnapshotDecision.Emit).text
        assertEquals("Jawaban B direvisi", shown)
        assertFalse(shown.startsWith("Jawaban A"))
    }

    @Test
    fun stableCounter_resetsOnNewToken() {
        val t = tracker()
        t.step(3, "A", true, 0)
        repeat(5) { i -> assertEquals(SnapshotDecision.Continue, t.step(3, "A", false, 120L * (i + 1))) }
        assertEquals(5, t.stable)
        assertEquals(SnapshotDecision.Emit("AB"), t.step(3, "AB", true, 720))
        assertEquals(0, t.stable)
    }

    @Test
    fun finishesAfter15StablePollsAndOneSecondIdle_stopGone() {
        val t = tracker()
        t.step(3, "Done", true, 0)
        // 14 polling stabil, tombol Stop sudah hilang: belum selesai.
        for (i in 1..14) {
            assertEquals(SnapshotDecision.Continue, t.step(3, "Done", false, 120L * i))
        }
        // Polling stabil ke-15, jeda 1800 ms sejak token terakhir: selesai.
        assertEquals(SnapshotDecision.Finish, t.step(3, "Done", false, 1800))
    }

    @Test
    fun fifteenStablePollsButLessThanOneSecondIdle_doesNotFinish() {
        val t = tracker()
        t.step(3, "Done", true, 0)
        // 15 polling stabil tapi semuanya dalam 500 ms: syarat 1 dtk belum terpenuhi.
        for (i in 1..15) {
            assertEquals(SnapshotDecision.Continue, t.step(3, "Done", false, 500))
        }
        // Setelah 1,5 dtk tanpa token baru: selesai.
        assertEquals(SnapshotDecision.Finish, t.step(3, "Done", false, 1500))
    }

    @Test
    fun finishesAfter80StablePolls_stopStillVisible() {
        val t = tracker()
        t.step(3, "Macet", true, 0)
        for (i in 1..79) {
            assertEquals(SnapshotDecision.Continue, t.step(3, "Macet", true, 120L * i))
        }
        assertEquals(SnapshotDecision.Finish, t.step(3, "Macet", true, 120L * 80))
    }

    @Test
    fun firstAnswerTimeout_is40Seconds() {
        assertFalse(StreamSnapshotTracker.isFirstAnswerTimedOut(nowMs = 39_999, sentAtMs = 0))
        assertTrue(StreamSnapshotTracker.isFirstAnswerTimedOut(nowMs = 40_000, sentAtMs = 0))
        assertTrue(StreamSnapshotTracker.isFirstAnswerTimedOut(nowMs = 41_000, sentAtMs = 0))
    }

    @Test
    fun totalTimeout_isSeparateFromFirstAnswerTimeout() {
        // Total 300 dtk: belum timeout di 299 dtk walau jawaban pertama sudah lewat.
        assertFalse(StreamSnapshotTracker.isTotalTimedOut(nowMs = 299_999, sentAtMs = 0, timeoutSec = 300))
        assertTrue(StreamSnapshotTracker.isTotalTimedOut(nowMs = 300_000, sentAtMs = 0, timeoutSec = 300))
        // Timeout total mengikuti nilai timeoutSec yang dipakai, bukan 40 dtk.
        assertFalse(StreamSnapshotTracker.isTotalTimedOut(nowMs = 59_999, sentAtMs = 0, timeoutSec = 60))
        assertTrue(StreamSnapshotTracker.isTotalTimedOut(nowMs = 60_000, sentAtMs = 0, timeoutSec = 60))
    }
}
