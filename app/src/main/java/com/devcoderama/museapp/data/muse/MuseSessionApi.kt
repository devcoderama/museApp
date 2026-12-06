package com.devcoderama.museapp.data.muse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.HttpCookie
import java.util.UUID
import java.util.concurrent.TimeUnit

class MuseAuthException(message: String) : RuntimeException(message)
class MuseSessionException(message: String) : RuntimeException(message)

data class SessionResult(
    val ok: Boolean,
    val status: String?,
    val vmState: String?,
    val vmId: String?,
    val wakeOk: Boolean,
    /** Cookie terbaru setelah muse.ai merotasi (Set-Cookie) — WAJIB disimpan kembali. */
    val cookies: Map<String, String>,
    val expires: Map<String, Long>,
)

/**
 * Panggilan HTTP langsung ke muse.ai — TANPA browser, TANPA server perantara.
 * Ini porting dari MuseEngine.renew_session_http() di muse2api/engine.py:
 *
 *   GET  https://muse.ai/api/session   (Cookie: hatch_sess=...; ...)
 *   → 200 {"status":"assigned","vm_id":...,"vm_state":"RUNNING"|...}
 *   → kalau VM belum RUNNING: POST /api/hatch/vm/wake, lalu GET /api/session lagi.
 *   → Set-Cookie yang kembali (hatch_sess/hatch_gw/hatch_vml bisa dirotasi)
 *      harus disimpan — nilai lama bisa dicabut upstream.
 *
 * Dipakai untuk: tes akun, keepalive/refresh sesi, dan pemanasan sebelum chat
 * (engine WebView memanggilnya sebelum load halaman, max 1x per 10 menit/akun).
 * Chat teks sendiri TIDAK lewat REST ini — tidak ada endpoint chat REST di
 * muse2api — melainkan lewat WebView (MuseWebEngine).
 */
class MuseSessionApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .build(),
) {
    private val ua =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36"

    private fun headers(cookies: Map<String, String>): Request.Builder =
        Request.Builder()
            .header("User-Agent", ua)
            .header("Origin", "https://muse.ai")
            .header("Referer", "https://muse.ai/thread/new")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Dest", "empty")
            .header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })

    /** Gabungkan Set-Cookie dari satu respons ke cookie + expiry yang disimpan. */
    private fun harvest(
        resp: okhttp3.Response,
        cookies: MutableMap<String, String>,
        expires: MutableMap<String, Long>,
    ) {
        resp.headers("Set-Cookie").forEach { raw ->
            runCatching {
                HttpCookie.parse(raw).forEach { c ->
                    if (c.value.isNotBlank()) cookies[c.name] = c.value
                    if (c.maxAge > 0) expires[c.name] = System.currentTimeMillis() / 1000 + c.maxAge
                }
            }
        }
    }

    private fun getSession(cookies: Map<String, String>): Pair<JSONObject, Pair<Map<String, String>, Map<String, Long>>> {
        val cur = cookies.toMutableMap()
        val exp = mutableMapOf<String, Long>()
        val req = headers(cur).url("https://muse.ai/api/session").get().build()
        client.newCall(req).execute().use { resp ->
            harvest(resp, cur, exp)
            when (resp.code) {
                401 -> throw MuseAuthException("Sesi ditolak muse.ai (401) — login ulang di tab Akun.")
                403 -> throw MuseSessionException("/api/session 403: akses ditolak (bukan berarti cookie kedaluwarsa — bisa region/jaringan).")
                200 -> Unit
                else -> throw MuseSessionException("/api/session HTTP ${resp.code}")
            }
            val body = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(body) }
                .getOrElse { throw MuseSessionException("/api/session mengembalikan non-JSON; status sesi tidak terkonfirmasi.") }
            return obj to (cur to exp)
        }
    }

    suspend fun renewSession(
        cookies: Map<String, String>,
        expires: Map<String, Long> = emptyMap(),
        wakeVm: Boolean = true,
    ): SessionResult = withContext(Dispatchers.IO) {
        val (obj, harvested) = getSession(cookies)
        var curCookies = harvested.first.toMutableMap()
        var curExpires = (expires + harvested.second).toMutableMap()
        val status = obj.optString("status", null)
        val vmId = obj.optString("vm_id", null)
        var vmState = obj.optString("vm_state", null)
        var wakeOk = false

        if (status != "assigned") {
            // Tetap kembalikan cookie hasil rotasi — pemanggil harus menyimpannya.
            return@withContext SessionResult(
                ok = false, status = status, vmState = vmState, vmId = vmId, wakeOk = false,
                cookies = curCookies, expires = curExpires,
            )
        }
        if (wakeVm && vmId != null && vmState != "DISABLED") {
            runCatching {
                val body = JSONObject().apply {
                    put("vm_id", vmId)
                    put("retry_count", 0)
                    put("connect_attempt_id", UUID.randomUUID().toString())
                }.toString().toRequestBody("application/json".toMediaType())
                val req = headers(curCookies)
                    .url("https://muse.ai/api/hatch/vm/wake").post(body).build()
                client.newCall(req).execute().use { resp ->
                    harvest(resp, curCookies, curExpires)
                    if (resp.code == 200) {
                        val (obj2, harvested2) = getSession(curCookies)
                        curCookies = (curCookies + harvested2.first).toMutableMap()
                        curExpires = (curExpires + harvested2.second).toMutableMap()
                        if (obj2.optString("status") == "assigned") {
                            vmState = obj2.optString("vm_state", vmState)
                            wakeOk = vmState == "RUNNING"
                        }
                    }
                }
            }
        }
        SessionResult(
            ok = true, status = status, vmState = vmState, vmId = vmId, wakeOk = wakeOk,
            cookies = curCookies, expires = curExpires,
        )
    }
}
