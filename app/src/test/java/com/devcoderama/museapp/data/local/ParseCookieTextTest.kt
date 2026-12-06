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

    // --- Format header jaringan (tab Network / cURL) ---

    @Test
    fun cookieHeaderLine_isParsed() {
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText("Cookie: hatch_sess=abc; hatch_vml=def"),
        )
    }

    @Test
    fun lowercaseCookieHeaderLine_isParsed() {
        // Gaya header HTTP/2 (huruf kecil) dari tab Network.
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText("cookie: hatch_sess=abc; hatch_vml=def"),
        )
    }

    @Test
    fun setCookieHeaderLines_onlyFirstPairIsParsed() {
        // Atribut setelah ';' (Path, Secure, ...) diabaikan.
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText(
                "Set-Cookie: hatch_sess=abc; Path=/; Secure; HttpOnly\n" +
                    "Set-Cookie: hatch_vml=def; Path=/; Max-Age=172800",
            ),
        )
    }

    @Test
    fun curlHeaderLines_areParsed() {
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText("-H 'Cookie: hatch_sess=abc; hatch_vml=def'"),
        )
        assertEquals(
            mapOf("hatch_sess" to "abc"),
            parseCookieText("--header \"Cookie: hatch_sess=abc\""),
        )
    }

    @Test
    fun singleLineCurlCommand_cookieHeaderIsExtracted() {
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText(
                "curl 'https://muse.ai/api/session' -H 'Cookie: hatch_sess=abc; hatch_vml=def' -H 'User-Agent: x'",
            ),
        )
    }

    @Test
    fun fullHeadersBlock_onlyCookieLinesAreUsed() {
        // Blok header utuh dari tab Network: baris lain diabaikan — tanpa
        // ini, `Sec-CH-UA: "Chromium";v="135"` akan menghasilkan cookie
        // palsu `v=135`.
        val block = "GET /api/session HTTP/1.1\n" +
            "Host: muse.ai\n" +
            "User-Agent: Mozilla/5.0\n" +
            "Sec-CH-UA: \"Chromium\";v=\"135\", \"Not-A.Brand\";v=\"8\"\n" +
            "Cookie: hatch_sess=abc; hatch_vml=def\n" +
            "Accept: application/json"
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def"),
            parseCookieText(block),
        )
    }

    @Test
    fun multipleCookieHeaderLines_areJoined() {
        assertEquals(
            mapOf("hatch_sess" to "abc", "hatch_vml" to "def", "datr" to "x"),
            parseCookieText("Cookie: hatch_sess=abc\nCookie: hatch_vml=def; datr=x"),
        )
    }
}
