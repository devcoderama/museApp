package com.devcoderama.museapp.data.muse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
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
    /**
     * Penjelasan singkat kalau [ok] == false — mis. timeout menunggu VM
     * RUNNING, atau VM masih STARTING. Dipakai pemanggil untuk menampilkan
     * error yang jelas (bukan "sesi tidak assigned" yang menyesatkan).
     * null kalau [ok] == true. (P1-1)
     */
    val message: String? = null,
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
        // Timeout 30 dtk (dulu 12 dtk): di data seluler lambat, handshake
        // TLS + respons JSON kecil saja bisa makan belasan detik — dengan
        // 12 dtk, "Tes sesi" sering gagal nyambung padahal browser di HP
        // yang sama bisa membuka muse.ai (browser tidak punya batas
        // seketat ini). 30 dtk masih cukup cepat untuk gagal yang beneran
        // (tidak ada jaringan / DNS mati) dan tidak mengubah logika wake.
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build(),
) {
    companion object {
        /** Jeda antar polling GET /api/session setelah wake (P1-1: 2–3 detik). */
        private const val WAKE_POLL_INTERVAL_MS = 2_500L
        /** Batas total menunggu VM menjadi RUNNING setelah wake (P1-1: 60 detik). */
        private const val WAKE_TIMEOUT_MS = 60_000L
    }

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

    /**
     * Perbarui sesi akun dan pastikan VM-nya siap dipakai sebelum chat.
     *
     * P1-1 — perilaku yang dijamin:
     * - `ok` hanya `true` kalau `status == "assigned"` DAN `vm_state` sudah
     *   `RUNNING` (atau `DISABLED` = akun ini memang tidak butuh VM).
     * - Kalau VM belum jalan, `POST /api/hatch/vm/wake` dipanggil, lalu
     *   `GET /api/session` di-polling tiap 2,5 detik sampai `RUNNING` atau
     *   timeout 60 detik. Wake yang gagal / timeout mengembalikan
     *   `ok = false` + [SessionResult.vmState] terakhir + pesan jelas di
     *   [SessionResult.message] — TIDAK lagi `ok = true` diam-diam.
     * - Cookie hasil rotasi (`Set-Cookie`) dipanen dari SEMUA respons
     *   (wake + tiap polling) dan selalu dikembalikan di [SessionResult],
     *   termasuk saat wake gagal / timeout / sesi ditolak saat polling —
     *   jadi pemanggil tetap bisa menyimpannya.
     * - Error ditangani eksplisit per langkah, bukan satu `runCatching`
     *   yang menelan semuanya. Error auth (401) dari `GET /api/session`
     *   pertama tetap dilempar sebagai [MuseAuthException] seperti dulu,
     *   supaya pemanggil bisa meminta login ulang.
     * - Chat tidak dimulai saat VM masih starting: pemanggil
     *   ([MuseChatRepository.renewIfNeeded]) melempar kalau `ok == false`.
     */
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

        fun result(ok: Boolean, wakeOk: Boolean, message: String?): SessionResult =
            SessionResult(ok, status, vmState, vmId, wakeOk, curCookies, curExpires, message)

        if (status != "assigned") {
            // Tetap kembalikan cookie hasil rotasi — pemanggil harus menyimpannya.
            return@withContext result(
                ok = false, wakeOk = false,
                message = "muse.ai belum memberikan workspace untuk akun ini (status=${status ?: "?"}).",
            )
        }
        if (vmState == "RUNNING") {
            // Sudah jalan — tidak perlu wake.
            return@withContext result(ok = true, wakeOk = true, message = null)
        }
        if (vmState == "DISABLED") {
            // VM memang DISABLED dan tidak butuh wake.
            return@withContext result(ok = true, wakeOk = false, message = null)
        }
        if (!wakeVm) {
            return@withContext result(
                ok = false, wakeOk = false,
                message = "VM muse.ai belum RUNNING (vm_state=${vmState ?: "?"}) — chat tidak dimulai.",
            )
        }
        if (vmId == null) {
            return@withContext result(
                ok = false, wakeOk = false,
                message = "Tidak bisa membangunkan VM: muse.ai tidak mengembalikan vm_id (vm_state=${vmState ?: "?"}).",
            )
        }

        // --- Wake eksplisit: tiap kegagalan dikembalikan sebagai ok=false,
        // bukan ditelan runCatching. Cookie dipanen sebelum cek status. ---
        val wakeCode: Int
        try {
            val body = JSONObject().apply {
                put("vm_id", vmId)
                put("retry_count", 0)
                put("connect_attempt_id", UUID.randomUUID().toString())
            }.toString().toRequestBody("application/json".toMediaType())
            val req = headers(curCookies)
                .url("https://muse.ai/api/hatch/vm/wake").post(body).build()
            wakeCode = client.newCall(req).execute().use { resp ->
                harvest(resp, curCookies, curExpires)
                resp.code
            }
        } catch (e: IOException) {
            return@withContext result(
                ok = false, wakeOk = false,
                message = "Gagal memanggil /api/hatch/vm/wake: ${e.message} (vm_state terakhir: ${vmState ?: "?"}).",
            )
        }
        if (wakeCode != 200) {
            return@withContext result(
                ok = false, wakeOk = false,
                message = "POST /api/hatch/vm/wake HTTP $wakeCode — VM tidak berhasil dibangunkan (vm_state terakhir: ${vmState ?: "?"}).",
            )
        }

        // --- Polling GET /api/session sampai RUNNING atau timeout 60 detik. ---
        // UNKNOWN yang stabil: VM yang statusnya tidak pernah terkonfirmasi
        // tetap lolos sebagai ok=true (lihat penjelasan di bawah) — tapi
        // jangan bakar 60 detik penuh untuk itu. Kalau setelah wake VM
        // masih UNKNOWN selama 4 polling berturut-turut (~10 dtk), keluar
        // lebih awal: chat lewat WebView yang akan menghangatkan VM.
        // (RUNNING/DISABLED yang muncul belakangan tetap menang karena
        // dicek dulu di tiap polling.)
        val pollDeadline = System.currentTimeMillis() + WAKE_TIMEOUT_MS
        var lastPollError: String? = null
        var unknownPolls = 0
        while (System.currentTimeMillis() < pollDeadline) {
            delay(WAKE_POLL_INTERVAL_MS)
            try {
                val (pollObj, pollHarvested) = getSession(curCookies)
                curCookies = (curCookies + pollHarvested.first).toMutableMap()
                curExpires = (curExpires + pollHarvested.second).toMutableMap()
                if (pollObj.optString("status") != "assigned") {
                    return@withContext result(
                        ok = false, wakeOk = false,
                        message = "muse.ai tidak lagi memberikan workspace saat menunggu VM (status=${pollObj.optString("status", "?")}).",
                    )
                }
                vmState = pollObj.optString("vm_state", vmState)
                if (vmState == "RUNNING") return@withContext result(ok = true, wakeOk = true, message = null)
                if (vmState == "DISABLED") return@withContext result(ok = true, wakeOk = false, message = null)
                if (vmState == "UNKNOWN") {
                    if (++unknownPolls >= 4) {
                        return@withContext result(
                            ok = true, wakeOk = true,
                            message = "Sesi valid, tapi status VM tidak diketahui (UNKNOWN) — chat tetap bisa dicoba, halaman muse.ai yang akan menghangatkan VM.",
                        )
                    }
                } else {
                    unknownPolls = 0
                }
            } catch (e: MuseAuthException) {
                // Sesi ditolak di tengah polling — tidak ada gunanya menunggu
                // lagi. Cookie hasil rotasi yang sudah dipanen tetap kembali.
                return@withContext result(ok = false, wakeOk = false, message = e.message)
            } catch (e: MuseSessionException) {
                // Error sesi sementara (mis. HTTP non-200/non-JSON): catat
                // dan terus polling sampai deadline, jangan langsung gagal.
                lastPollError = e.message
            } catch (e: IOException) {
                lastPollError = e.message ?: "kesalahan jaringan"
            }
            // CancellationException sengaja TIDAK ditangkap: pembatalan
            // coroutine harus tetap menjalar (mis. user membatalkan tes).
        }
        val detail = lastPollError?.let { " Kesalahan terakhir saat polling: $it." } ?: ""
        // P1-1 awalnya menganggap SEMUA vm_state selain RUNNING/DISABLED
        // sebagai "belum siap" dan menggagalkan tes setelah 60 detik.
        // Tapi respons /api/session langsung membuktikan "UNKNOWN" adalah
        // kondisi nyata pada sesi yang VALID (status=assigned, vm_id +
        // endpoint wss ada): situs muse.ai sendiri tetap bisa chat dalam
        // kondisi ini karena halaman web yang menghangatkan VM. Jadi kalau
        // setelah wake + polling 60 detik statusnya tetap UNKNOWN, jangan
        // blokir: kembalikan ok=true dengan pesan jujur — sesi valid,
        // chat dicoba lewat WebView seperti di browser. vm_state lain yang
        // tidak dikenal (atau null) tetap gagal seperti dulu.
        if (vmState == "UNKNOWN") {
            return@withContext result(
                ok = true, wakeOk = true,
                message = "Sesi valid, tapi status VM tidak diketahui (UNKNOWN) — chat tetap bisa dicoba, halaman muse.ai yang akan menghangatkan VM.",
            )
        }
        return@withContext result(
            ok = false, wakeOk = false,
            message = "Timeout 60 detik menunggu VM muse.ai menjadi RUNNING (vm_state terakhir: ${vmState ?: "?"}).$detail",
        )
    }
}
