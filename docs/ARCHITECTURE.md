# Arsitektur museApp — mode lokal (tanpa server)

## Ringkasan satu kalimat

Semua jalan di HP: cookie akun tersimpan terenkripsi di HP, sesi dicek
lewat `GET /api/session`, dan chat dijalankan oleh WebView tersembunyi yang
mengotomasi halaman `muse.ai` — porting `muse2api/engine.py` ke Android.

```
HP (museApp, Kotlin/Compose) ──▶ https://muse.ai
  ├─ OkHttp:  GET  /api/session, POST /api/hatch/vm/wake
  └─ WebView: https://muse.ai/thread/new  (isi textarea, klik Send, polling bubble)
```

Tidak ada server, tidak ada `MUSE2API_KEY`, tidak ada Retrofit/SSE ke
muse2api. Repo `muse2api` di sini hanya dipakai sebagai **referensi cara
kerja** (selector DOM + alur sesi), bukan sebagai dependensi runtime.

## Kenapa WebView, bukan REST?

`muse2api` tidak menemukan endpoint chat REST. Yang ia lakukan di
`engine.py`:

1. `renew_session_http()` — `GET /api/session` + `POST /api/hatch/vm/wake`
   (ini satu-satunya bagian yang berupa HTTP biasa — dan ini yang dipakai
   `MuseSessionApi.kt`).
2. `ensure_page()` — suntik cookie → buka `https://muse.ai/thread/new` →
   tunggu `textarea` + hydration + hilang `Connecting...`.
3. `_send()` — isi textarea lewat React prototype setter + event
   `input`/`change`, lalu klik tombol Send.
4. `chat_stream()` — polling 60ms bubble terakhir
   (`div[class*="hatch-chat-groupable-bubble"]` +
   `hatch-agent-bubble-bg`), emit delta teks.

`MuseWebEngine.kt` memindahkan langkah 2–4 ke WebView Android, dengan
selector dan logika yang sama. Kalau muse.ai mengubah UI-nya, yang perlu
diubah hanya konstanta selector di `MuseWebEngine.Dom` (P2-1) — semua
snippet JS memakai interpolasi `${MuseWebEngine.Dom.X}`, tidak ada string
selector yang ditulis langsung di JS. Sejak P2-6 engine dipecah jadi
beberapa file fokus di `data/muse/` (fasad `MuseWebEngine.kt` + Cookies,
Quota, Attachments, Streaming); API publiknya tetap di fasad.

## Multi-akun lokal

1. **Penyimpanan:** `LocalAccountStore` — daftar akun sebagai JSON di
   `EncryptedSharedPreferences` (AES256-GCM). Satu akun = `{id, label,
   cookies, expires, enabled, ok, note}`. Cookie tidak pernah ditulis ke
   Room, log, atau file biasa.
2. **Login akun baru:**
   - *Utama:* WebView login di tab Akun → `CookieManager.getCookie()`
     mengembalikan cookie HttpOnly juga (beda dengan `document.cookie`) →
     simpan lewat `addFromCookies()`. Sebelum login, cookie lama dihapus
     supaya bisa login akun lain. Link `target=_blank` / `window.open()`
     dimuat di WebView utama yang sama (injeksi JS, tanpa WebView popup —
     popup dulu bocor karena tidak pernah di-`destroy()`).
   - *Cadangan:* tempel teks `hatch_sess=...; hatch_vml=...` / JSON,
     atau batch satu akun per baris (`label | cookie...`).
3. **Ganti akun:** `MuseChatRepository.switchTo()` — renew sesi dulu
   (max 1x/10 menit per akun), lalu `MuseWebEngine.setAccountCookies()`
   (hapus cookie muse.ai → set cookie akun baru → `CookieManager.flush()`),
   load `/thread/new`, tunggu ready. Hanya satu akun aktif karena
   `CookieManager` global per aplikasi.
   **ID & pilihan akun (P1-3):** ID akun adalah UUID penuh (36 karakter);
   ID lama yang pendek (12 karakter) atau duplikat dimigrasi ke UUID baru
   saat daftar dimuat. `selectedAccount` hanya mengembalikan akun yang
   dipilih DAN masih aktif — tanpa fallback diam-diam ke akun lain. Kalau
   akun yang dipilih di-disable/dihapus, aplikasi menampilkan state
   "pilih akun", bukan tiba-tiba memakai akun lain; `select()` menolak ID
   yang tidak ada di daftar atau milik akun nonaktif.
4. **Tes akun:** `MuseChatRepository.testAccount()` → `MuseSessionApi`
   (`/api/session` + wake VM). Cookie hasil rotasi (`Set-Cookie`) selalu
   disimpan kembali — nilai lama bisa dicabut upstream.
5. **Masa hidup:** mengikuti `hatch_vml` (±2 hari). `expiresAtMillis`
   memakai expiry `hatch_vml` bila ada, kalau tidak perkirakan import + 2 hari.

## Chat

- Satu giliran = satu prompt baru ke thread web yang sedang terbuka.
  Riwayat multi-turn **tidak** dikirim ulang sebagai JSON — thread web
  muse.ai sendiri yang menyimpan riwayat. Aplikasi hanya menyimpan salinan
  pesan ke Room (untuk dibaca offline / daftar thread).
- Thread baru (tombol `+`): `repo.newThread()` → navigasi ke `/thread/new`.
  Thread lokal menyimpan `webThreadId` (kolom Room, migrasi 3→4) — ID dari
  URL `https://muse.ai/thread/<id>` yang ditangkap setelah pesan pertama
  terkirim. Membuka thread lama me-load URL web itu (`repo.openThread()`),
  jadi Muse menjawab dengan konteks percakapan lama; `streamChat()` tidak
  me-reset thread yang baru dibuka ke `/thread/new`. Thread yang dibuat
  sebelum fitur ini (`webThreadId` null) tetap bisa dibuka, tapi konteks
  web-nya dimulai baru — ChatScreen menampilkan banner jujur soal itu.
  Membuat thread baru bersifat atomik: thread web dibuat dulu, baru thread
  lokal + pesan pertama disisipkan dalam satu transaksi Room — kalau
  `newThread()` gagal, tidak ada thread lokal kosong yang tersisa.
- Riwayat lokal (Room v5): `messages` dan `group_messages` punya indeks
  komposit `(threadId/groupId, createdAt)` (migrasi 4→5, hanya tambah
  indeks — tidak ada data yang dihapus; `fallbackToDestructiveMigration`
  tidak dipakai). Pesan dibaca per halaman lewat
  `messagesPaged(threadId, limit, offset)` / `latestMessages()` dan
  padanannya untuk grup (`ChatViewModel.MESSAGE_PAGE_SIZE = 100`), supaya
  thread 500+ pesan tidak di-load sekaligus. `messages()` Flow penuh
  masih ada untuk kompatibilitas. ChatViewModel tidak memegang DAO /
  AppDatabase (P2-6) — semua baca-tulis Room lewat MuseChatRepository,
  satu-satunya jalur ViewModel ke database.
- Daftar chat (P2-2): baris akun menampilkan isi pesan terakhir yang
  sebenarnya — `ChatDao.lastMessageForAccount()` (join messages+threads
  per akun, LIMIT 1) dan `lastGroupMessage()` untuk grup, diekspos
  ViewModel sebagai `lastMessageByAccount` / `lastGroupMessageByGroup`
  (bukan judul thread = pesan pertama yang dipotong 40 karakter).
  Kedaluwarsa selalu lengkap "dd MMM yyyy HH:mm" lewat
  `LocalMuseAccount.expiryText` (satu sumber untuk subtitle daftar chat,
  sudut baris akun, dan kartu akun).
- Streaming: `MuseWebEngine.streamChat()` — polling 120ms, emit snapshot
  lengkap jawaban (konsumen mengganti teks, bukan menempel delta, supaya
  revisi jawaban Muse tidak tampil dua kali). Selesai kalau teks stabil
  >= 15 polling DAN >= 1 dtk tanpa token baru dengan tombol Stop sudah
  hilang (atau stabil 80 polling walau Stop masih tampil = macet).
  Dua timeout terpisah: jawaban pertama 40 dtk, total 300 dtk — timeout
  total membawa teks parsial supaya tetap tersimpan di Room. Fase
  streaming (IDLE / WAITING_FIRST / STREAMING / DONE / TIMEOUT) tersedia
  di `MuseWebEngine.streamPhase` dan dicatat ke log. Error `Still sending` /
  `Connecting...` >14 dtk dilaporkan sebagai timeout VM.
- Grup (P2-3): `ChatViewModel.createGroup()` memvalidasi di ViewModel —
  minimal 2 anggota yang valid (ada di daftar akun, tanpa duplikat);
  kalau kurang, `_error` berisi pesan yang jelas dan grup tidak dibuat
  (MainActivity tidak navigasi pergi, pesannya tampil sebagai Toast).
  Anggota grup bisa dikelola setelah grup dibuat lewat dialog "Kelola
  anggota" di `GroupChatScreen` (`addMember`/`removeMember` di
  ChatViewModel + `updateGroup` di DAO) — hapus anggota ditolak kalau
  grup akan tersisa kurang dari 2 anggota, dan hanya akun aktif yang
  bisa ditambahkan.

## Komponen aplikasi

```
app/src/main/java/com/devcoderama/museapp/
  MuseApp.kt                 Application + container manual (tanpa Hilt)
  MainActivity.kt            NavHost: Chat / Akun
  data/
    local/LocalDb.kt         Room: thread + pesan chat lokal
    local/LocalAccountStore.kt  akun + cookie terenkripsi + parseCookieText
    muse/MuseSessionApi.kt   GET /api/session + POST /api/hatch/vm/wake
    muse/MuseQuotaApi.kt     POST Server Action kuota (API) + parse Flight
    muse/MuseWebEngine.kt    WebView tersembunyi + API publik engine (fasad, P2-6)
    muse/MuseWebCookies.kt   hapus cookie muse.ai saja (clearMuseAiCookies)
    muse/MuseWebQuota.kt     baca panel kuota Settings (fallback DOM kalau API gagal)
    muse/MuseWebAttachments.kt tempel lampiran ke composer web
    muse/MuseWebStreaming.kt kirim prompt + polling + streaming snapshot
    muse/MuseChatRepository.kt  orkestrasi akun + sesi + engine + akses Room
  ui/
    ChatViewModel.kt         kirim chat, streaming (Room hanya lewat repository, P2-6)
    AccountsViewModel.kt     CRUD akun lokal + tes sesi
    screens/ChatScreen.kt    daftar thread, bubble chat, input + host WebView 1dp
    screens/AccountsScreen.kt daftar akun + login WebView + tempel cookie
```

## Keamanan

- Cookie hanya ke `https://muse.ai`, tidak ada host lain. Cleartext dimatikan
  (`usesCleartextTraffic=false`).
- Tidak ada kunci admin / API key yang perlu dijaga — tidak ada server.
- Sesi kedaluwarsa ±2 hari — itu perilaku upstream, bukan bug aplikasi.
- Backup aplikasi DIMATIKAN (`android:allowBackup="false"`, P2-4).
  Data sensitif aplikasi adalah cookie sesi di EncryptedSharedPreferences
  (`museapp_local_accounts`) dan riwayat chat di database Room
  (`museapp.db`) — keduanya akan ikut ter-backup ke Google Drive lewat
  Auto Backup kalau backup dibiarkan nyala. Restore-nya pun tidak ada
  gunanya: MasterKey EncryptedSharedPreferences tinggal di AndroidKeyStore
  dan TIDAK ikut pindah perangkat, jadi prefs terenkripsi hasil restore
  tidak bisa didekripsi di perangkat baru. Akun harus login ulang dan
  riwayat tidak bisa dipulihkan dari backup apa pun — jadi backup
  dimatikan saja (fail-closed), daripada membocorkan data tanpa manfaat.
- WebView dikeraskan (P2-4), di engine tersembunyi (`MuseWebEngine`) dan
  di WebView login (`LoginWebViewScreen`):
  - Cookie pihak ketiga diblokir (`setAcceptThirdPartyCookies(..., false)`).
  - Navigasi frame utama HANYA ke `muse.ai` / subdomainnya
    (`shouldOverrideUrlLoading` + `isForMainFrame`); link/redirect ke
    domain lain diblokir dan dicatat. Subframe (iframe) dibiarkan supaya
    halaman tidak rusak. Login muse.ai langsung di halaman itu sendiri
    (tidak ada OAuth pihak ketiga di alur ini).
  - Safe Browsing eksplisit nyala, akses `file://` dan `content://`
    dimatikan, konten campuran tidak pernah diizinkan
    (`MIXED_CONTENT_NEVER_ALLOW`), JS tidak boleh membuka window otomatis.
- SQLCipher DIEVALUASI dan TIDAK diterapkan (P2-4). Alasan:
  - Migrasi berisiko: pengguna lama punya `museapp.db` plaintext (Room
    v5). Enkripsi butuh migrasi ekspor satu kali (ATTACH + sqlcipher_export)
    yang belum teruji di codebase ini dan tidak bisa dites di VM (tanpa
    SDK/emulator/perangkat) — gagal migrasi bisa merusak/menghapus riwayat.
  - Manajemen kunci: passphrase DB harus disimpan aman (tempat alaminya
    EncryptedSharedPreferences yang sama); hilang = data hilang total
    tanpa pemulihan.
  - Biaya: library native SQLCipher menambah ukuran APK per ABI, plus
    wiring SupportFactory + proguard keeps.
  - Data paling sensitif (cookie sesi) SUDAH terenkripsi saat diam lewat
    EncryptedSharedPreferences + AndroidKeyStore. Riwayat chat di DB
    kini terlindung oleh: backup dimatikan (vektor eksfiltrasi cloud
    tertutup), sandbox aplikasi Android, dan enkripsi perangkat
    (file-based encryption) — tingkat perlindungan yang sama seperti
    kebanyakan aplikasi.
  - Jalur ke depan: kalau enkripsi DB tetap diinginkan, kerjakan sebagai
    perubahan tersendiri yang dites (SQLCipher + migrasi ekspor + tes di
    perangkat + rencana rollback), bukan dibundel dengan perbaikan lain.
