package com.devcoderama.museapp.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test parseCookieText() — semantik sama seperti parse_cookie_text()
 * di muse2api/app.py, sesuai implementasi saat ini: JSON utuh diutamakan,
 * kalau bukan JSON dipecah di ';' dan newline, kunci/nilai di-trim.
 */
class ParseCookieTextTest {

    @Test
    fun emptyText_returnsEmptyMap() {
        assertEquals(emptyMap<String, String>(), parseCookieText(""))
        assertEquals(emptyMap<String, String>(), parseCookieText("   \n "))
    }

    @Test
    fun semicolonSeparatedText_isParsed() {
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText("hatch_sess=abc; hatch_vml=def"),
        )
    }

    @Test
    fun multilineText_isParsed() {
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText("hatch_sess=abc\nhatch_vml=def\n"),
        )
    }

    @Test
    fun mixedSeparators_areParsed() {
        assertEquals(
            mapOf("a" to "1", "b" to "2", "c" to "3"),
            parseCookieText("a=1;\nb=2; c=3"),
        )
    }

    @Test
    fun jsonObject_isParsed() {
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText("""{"hatch_sess":"abc","hatch_vml":"def"}"""),
        )
    }

    @Test
    fun jsonValueContainingSemicolonAndEquals_staysIntact() {
        // Di format teks, ';' dan '=' di dalam value akan memecah value —
        // format JSON adalah jalan yang benar untuk value seperti ini.
        assertEquals(
            mapOf("hatch_sess" to "a;b=c", "hatch_vml" to "d"),
            parseCookieText("""{"hatch_sess":"a;b=c","hatch_vml":"d"}"""),
        )
    }

    @Test
    fun textValueContainingEquals_keepsRestAsValue() {
        assertEquals(
            mapOf("token" to "abc==", "other" to "x=y"),
            parseCookieText("token=abc==; other=x=y"),
        )
    }

    @Test
    fun whitespaceAroundKeysAndValues_isTrimmed() {
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText("  hatch_sess = abc  ;  hatch_vml = def "),
        )
    }

    @Test
    fun partsWithoutEquals_areSkipped() {
        assertEquals(
            mapOf("a" to "1", "b" to "2"),
            parseCookieText("a=1; junk; b=2"),
        )
    }

    @Test
    fun emptyKey_isSkipped() {
        assertEquals(mapOf("a" to "1"), parseCookieText("=v; a=1"))
    }

    @Test
    fun duplicateKey_lastValueWins() {
        assertEquals(mapOf("a" to "2"), parseCookieText("a=1; a=2"))
    }

    @Test
    fun invalidJson_fallsBackToTextParsing() {
        // JSON rusak tidak melempar — diurai sebagai teks, dan karena
        // tidak ada '=' yang valid hasilnya map kosong.
        assertTrue(parseCookieText("""{"hatch_sess":}""").isEmpty())
    }

    @Test
    fun jsonWithNonStringValue_fallsBackToEmptyMap() {
        assertTrue(parseCookieText("""{"a":1}""").isEmpty())
    }

    @Test
    fun textWithoutEquals_returnsEmptyMap() {
        assertTrue(parseCookieText("hello world").isEmpty())
    }
}
