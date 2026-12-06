package com.devcoderama.museapp.data.muse

import com.devcoderama.museapp.data.local.AccountQuota
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.HttpCookie
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Hasil panggilan kuota API: kuota + cookie hasil rotasi (Set-Cookie).
 * Cookie WAJIB disimpan kembali pemanggil, sama seperti [SessionResult].
 */
data class QuotaApiResult(
    val quota: AccountQuota,
    val cookies: Map<String, String>,
    val expires: Map<String, Long>,
)

/**
 * Parse respons Flight (RSC) dari Server Action kuota muse.ai.
 *
 * Responsnya baris-baris `N:{json}`, mis. (ditemukan di DevTools 2026-12-07):
 * ```
 * 0:{"a":"$@1","q":"","i":false}
 * 1:{"success":true,"subscription":{"subscriptionType":"FREE",
 *   "tier":{"tierId":"hatch_free","name":"Muse Free",...},
 *   "usage":{"state":"METERED","percentUsed":81,"resetsAt":1796711401,
 *   "quotaStatus":"SUFFICIENT"},
 *   "statusSubtitle":"Weekly limit resets on Dec 8",
 *   "usageRowLabel":"Free plan","usageRowValueLabel":"81% used",
 *   "topupBalance":40000000,"topupTotal":40000000,
 *   "topupRowLabel":"Additional tokens",
 *   "topupRowValueLabel":"0% used (1B tokens left)",...}}
 * ```
 * Mengembalikan null kalau tidak ada baris yang berisi objek "subscription".
 * Fungsi murni (tanpa jaringan) supaya bisa diuji unit tanpa HP/server.
 */
fun parseQuotaFlight(body: String): AccountQuota? {
    if (body.isBlank()) return null
    for (rawLine in body.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        // Buang prefix nomor baris Flight ("0:", "1:", ...).
        val jsonText = line.substringAfter(':', missingDelimiterValue = "").trim()
            .ifEmpty { line }
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
        val sub = obj.optJSONObject("subscription") ?: continue
        return quotaFromSubscription(sub)
    }
    return null
}

/** Petakan satu objek `subscription` Flight ke [AccountQuota]. */
private fun quotaFromSubscription(sub: JSONObject): AccountQuota {
    val usage = sub.optJSONObject("usage")
    val percentUsed = if (usage != null && usage.has("percentUsed")) {
        usage.optDouble("percentUsed").takeIf { it in 0.0..100.0 }
    } else null
    val reset = sub.optString("statusSubtitle", "").let { subtitle ->
        Regex("""Weekly limit resets? on (.+)""", RegexOption.IGNORE_CASE)
            .find(subtitle)?.groupValues?.getOrNull(1)?.trim()
    } ?: usage?.let { u ->
        if (u.has("resetsAt")) {
            // Fallback kalau statusSubtitle tidak ada: format epoch (detik)
            // ke "Dec 8" (UTC, supaya deterministik — sama dengan yang
            // ditampilkan situs untuk tanggal ini).
            val epochMs = u.optLong("resetsAt") * 1000L
            SimpleDateFormat("MMM d", Locale.ENGLISH).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(epochMs))
        } else null
    }
    val plan = sub.optString("usageRowLabel", "").ifBlank { null }
        ?: sub.optJSONObject("tier")?.optString("name", "")?.ifBlank { null }
    val extraLeft = sub.optString("topupRowValueLabel", "").let { label ->
        Regex("""\(([^)]+)\)""").find(label)?.groupValues?.getOrNull(1)?.trim()
    }
    return AccountQuota(
        weeklyUsedPct = percentUsed,
        extraTokensLeft = extraLeft,
        weeklyReset = reset,
        plan = plan,
        raw = sub.toString().take(1000),
    )
}

/**
 * Baca kuota akun lewat Next.js Server Action muse.ai — TANPA WebView.
 *
 * Request yang direplikasi (dari DevTools Network 2026-12-07, request yang
 * mengembalikan data kuota di browser):
 * ```
 * POST https://muse.ai/
 * Accept: text/x-component
 * Content-Type: text/plain;charset=UTF-8
 * Next-Action: 406cd44441421b58cea8309747129141947de9f499
 * Next-Router-State-Tree: <state tree route "/" saat itu>
 * Origin: https://muse.ai
 * Referer: https://muse.ai/
 * body: [{"includeAgreement":true}]
 * ```
 * Ini Server Action, BUKAN fetch RSC biasa — tanpa header `Next-Action`
 * server menolak dengan 403 (terbukti di curl: minimal → 403, lengkap
 * tanpa state-tree → 403, lengkap + state-tree → 403 di curl, tapi 200
 * di browser). Penyebab 403 di curl kemungkinan fingerprint TLS/HTTP
 * curl vs browser, bukan header — jadi OkHttp di aplikasi tetap patut
 * dicoba. Kalau panggilan ini gagal (403 / jaringan / parse), pemanggil
 * ([MuseChatRepository.refreshQuota]) JATUH ke pembacaan DOM panel
 * Settings seperti dulu — API ini jalur utama, bukan satu-satunya.
 *
 * RAPUH: `NEXT_ACTION_ID` dan `X_DEPLOYMENT_ID` spesifik build/deploy
 * muse.ai saat ini. Kalau muse.ai redeploy dengan action ID baru,
 * panggilan ini akan 403 dan otomatis jatuh ke DOM — perbarui konstanta
 * ini dari DevTools Network saat itu terjadi.
 */
class MuseQuotaApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build(),
) {
    companion object {
        /** ID Server Action kuota (dari DevTools 2026-12-07). */
        private const val NEXT_ACTION_ID = "406cd44441421b58cea8309747129141947de9f499"
        /** ID deployment muse.ai saat itu (dari DevTools 2026-12-07). */
        private const val DEPLOYMENT_ID = "dpl_531yeZ8bd3fAdRPjDndy5RJKcKSd"
        /**
         * State tree router untuk route "/" (URL-encoded, persis seperti
         * yang dikirim browser). Isinya: (authenticated)/(shell)/__PAGE__.
         */
        private const val ROUTER_STATE_TREE =
            "%5B%22%22%2C%7B%22children%22%3A%5B%22(authenticated)%22%2C%7B%22children%22%3A%5B%22(shell)%22%2C%7B%22children%22%3A%5B%5B%22path%22%2C%22%22%2C%22oc%22%2Cnull%5D%2C%7B%22children%22%3A%5B%22__PAGE__%22%2C%7B%7D%2Cnull%2Cnull%2C0%5D%7D%2Cnull%2Cnull%2C0%5D%7D%2Cnull%2Cnull%2C0%5D%7D%2Cnull%2Cnull%2C0%5D%7D%2Cnull%2Cnull%2C16%5D"
        private val QUOTA_BODY = """[{"includeAgreement":true}]"""
    }

    private val ua =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36"

    /**
     * Panggil Server Action kuota. Mengembalikan null untuk SEMUA kegagalan
     * (HTTP non-200, jaringan, respons tanpa subscription) — pemanggil
     * memakai null itu sebagai sinyal jatuh ke pembacaan DOM. Hanya
     * [CancellationException] yang diteruskan (pembatalan harus menjalar).
     */
    suspend fun fetchQuota(cookies: Map<String, String>): QuotaApiResult? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://muse.ai/")
                .header("User-Agent", ua)
                .header("Accept", "text/x-component")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Content-Type", "text/plain;charset=UTF-8")
                .header("Next-Action", NEXT_ACTION_ID)
                .header("Next-Router-State-Tree", ROUTER_STATE_TREE)
                .header("Origin", "https://muse.ai")
                .header("Referer", "https://muse.ai/")
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Gpc", "1")
                .header("X-Deployment-Id", DEPLOYMENT_ID)
                .header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                .post(QUOTA_BODY.toRequestBody("text/plain;charset=UTF-8".toMediaType()))
                .build()
            val curCookies = cookies.toMutableMap()
            val curExpires = mutableMapOf<String, Long>()
            client.newCall(req).execute().use { resp ->
                resp.headers("Set-Cookie").forEach { raw ->
                    runCatching {
                        HttpCookie.parse(raw).forEach { c ->
                            if (c.value.isNotBlank()) curCookies[c.name] = c.value
                            if (c.maxAge > 0) curExpires[c.name] =
                                System.currentTimeMillis() / 1000 + c.maxAge
                        }
                    }
                }
                if (resp.code != 200) return@withContext null
                val body = resp.body?.string().orEmpty()
                val quota = parseQuotaFlight(body) ?: return@withContext null
                return@withContext QuotaApiResult(quota, curCookies, curExpires)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            null
        }
    }
}
