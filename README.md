# museApp — Chat Muse AI di Android, multi-akun, 100% lokal

Aplikasi Android (Kotlin + Jetpack Compose) untuk chat langsung ke Muse AI.
**Tidak butuh server, tidak butuh API muse2api.** Semua jalan di HP:
cookie akun disimpan terenkripsi di HP, chat dijalankan lewat WebView ke
`muse.ai` — cara yang sama seperti `muse2api/engine.py`, hanya saja mesinnya
pindah dari server ke HP.

## Fitur (v0.4 — UI kaca + lampiran)

- **UI kaca (glassmorphism) ala UI OS**: latar gelap bersemburat + panel
  semi-transparan berbingkai tipis di bar atas, kolom input, dan kartu.
  Tema selalu gelap supaya pasangan background/teks konsisten — ini juga
  memperbaiki bug v0.3: judul/tombol tertutup jam status bar dan teks
  sulit dibaca (tiap layar kini memakai `statusBarsPadding()` dan
  background tema sendiri).
- **Animasi modern**: transisi antar layar (geser + fade), pesan muncul
  dengan fade + scale, daftar beranimasi saat berubah, tombol/FAB
  mengecil saat ditekan.
- **Kirim foto, video, dan file** di chat 1:1 dan grup (tombol klip di
  kolom input): foto/video tampil langsung di bubble, file tampil sebagai
  kartu nama — ketuk untuk dibuka. File disalin ke cache lalu ditempel ke
  composer web muse.ai lewat `WebChromeClient.onShowFileChooser`; kalau
  composer web tidak menerima lampiran, teks tetap terkirim dengan catatan
  dan lampiran tetap terlihat lokal di bubble.
- **Daftar obrolan ala Telegram**: layar utama menampilkan satu baris per
  akun Muse — avatar lingkaran (huruf awal nama), nama di atas, dan di
  bawah nama: **sisa token + kedaluwarsa cookie**. Ketuk profil/baris untuk
  membuka chat akun itu.
- **Grup chat antar Muse**: buat grup, tambah anggota satu per satu
  (minimal 2 akun — divalidasi di ViewModel, bukan cuma di tombol).
  Pesan ke grup dijawab bergiliran oleh tiap anggota;
  tiap balasan menampilkan **avatar + nama akun** pengirimnya di atas
  bubble, seperti anggota grup di Telegram. Anggota grup bisa
  ditambah/dihapus dari layar chat grup (ikon orang di bar atas), grup
  selalu menyisakan minimal 2 anggota.
- **Sisa token dari panel Settings**: kuota mingguan dibaca dari panel
  Settings web muse.ai (General -> Usage, port `quota()` di
  muse2api/engine.py) — tombol **Token** di kartu akun memperbaruinya.
- **Multi-akun lokal**: tambah beberapa akun Muse, masing-masing cookie-nya
  (`hatch_sess`, `hatch_vml`, …) tersimpan terenkripsi di HP ini saja.
- **Login dari HP**: login `muse.ai` di WebView dalam aplikasi — cookie sesi
  (termasuk HttpOnly) dibaca lewat `CookieManager` dan disimpan lokal.
  Atau tempel teks cookie / JSON, atau impor banyak sekaligus (satu baris per akun).
- **Chat streaming lokal**: WebView tersembunyi membuka
  `muse.ai/thread/new`, mengisi textarea lewat React setter, klik Send,
  lalu polling bubble jawaban tiap 60ms — jawaban mengalir kata demi kata.
- **Tes sesi tanpa WebView**: `GET https://muse.ai/api/session` langsung
  (OkHttp) — cek `assigned`, bangunkan VM cloud, dan simpan cookie hasil
  rotasi muse.ai.
- **Riwayat lokal**: thread + pesan tersimpan di Room, bisa dibaca offline.

## Cara kerja

```
museApp (Android, HP ini saja)
  ├─ LocalAccountStore  cookie terenkripsi (EncryptedSharedPreferences)
  ├─ MuseSessionApi     GET /api/session + POST /api/hatch/vm/wake (OkHttp)
  └─ MuseWebEngine      WebView tersembunyi → muse.ai/thread/new
        isi textarea → klik Send → polling bubble hatch-agent-bubble-bg
  ──▶ https://muse.ai
```

Tidak ada endpoint chat REST di muse.ai yang dipakai `muse2api` — chat
hanya terjadi lewat halaman web. Jadi jalur lokal yang terbukti adalah
mengotomasi halaman itu, persis seperti yang dilakukan `engine.py`
(`chat_stream` / `_send` / `_poll_chat`), dipindahkan ke WebView Android.

Detail lengkap: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## Menjalankan

```bash
# Buka proyek ini di Android Studio (Hedgehog ke atas, JDK 17)
# Run di emulator / HP. Tidak ada server yang perlu dinyalakan.
# Tab Akun (ikon orang di bar atas daftar obrolan) → + Tambah akun → login muse.ai → kembali ke daftar obrolan, ketuk akun untuk chat.
# FAB "+" di daftar obrolan → buat grup, centang anggotanya satu per satu.
```

Build lewat CI: setiap push ke `main` membangun APK di GitHub Actions
(lihat `.github/workflows/android.yml`) dan menerbitkannya ke
[Releases](https://github.com/devcoderama/museApp/releases) dengan nama
`museApp-<versi>.apk` — satu file per Release, versinya naik otomatis
(0.3.`<jumlah commit>`). Unduh file paling atas (Latest), instal di HP.

## Batasan yang perlu kamu tahu

- **Satu akun aktif dalam satu waktu.** `CookieManager` Android itu global
  per aplikasi, jadi ganti akun = hapus cookie muse.ai, set cookie akun
  baru, reload WebView. Akun lain tetap tersimpan dan tidak hilang.
- **Sesi kedaluwarsa ±2 hari** (`hatch_vml`, tidak diperpanjang pemakaian).
  Kalau akun ditandai rusak, login ulang dari tab Akun.
- **Chat paralel antar akun tidak bisa** — satu WebView, satu akun.
  Giliran chat bergantian, bukan bersamaan seperti pool server.
- **Rentan terhadap perubahan UI muse.ai.** Kalau muse.ai mengubah
  selector (`textarea`, `hatch-composer-send-button`,
  `hatch-chat-groupable-bubble`, tombol lampiran), engine perlu disesuaikan —
  semua selector terpusat di `MuseWebEngine.kt`.
- Lampiran ke composer web bergantung pada tombol lampiran web muse.ai:
  kalau tombolnya tidak ditemukan, file tetap tampil lokal di bubble tapi
  Muse hanya menerima teks + catatan (lihat `MuseWebEngine.attachFile`).
  Hasil gambar/video dari jawaban Muse belum diekstrak ke galeri aplikasi.

## Keamanan

- Cookie `hatch_sess` = sesi login muse.ai. Di aplikasi ini cookie hanya
  disimpan terenkripsi di HP ini dan dipakai ke `muse.ai` saja — tidak
  dikirim ke server mana pun. Jangan pernah menempelkannya di chat,
  screenshot, atau repo.
- Tidak ada `MUSE2API_KEY` lagi, tidak ada server yang bisa membocorkan
  akunmu. Satu-satunya pihak yang menerima cookie adalah muse.ai sendiri.

## Status & rencana

- [x] Mode lokal: cookie terenkripsi, WebView engine, tes sesi /api/session
- [x] Multi-akun lokal + pilih akun per chat
- [x] UI ala Telegram: daftar obrolan, avatar, grup chat antar Muse
- [x] UI kaca + animasi modern, kirim foto/video/file di chat & grup
- [x] Release otomatis: satu APK `museApp-<versi>.apk` per versi
- [x] Sisa token dari panel Settings web (seperti `_QUOTA_*_JS` di engine.py)
- [ ] Markdown + blok kode di bubble chat
- [ ] Ekstrak hasil gambar/video dari bubble ke galeri (seperti `_ATT_JS` di engine.py)
- [ ] Notifikasi saat akun hampir kedaluwarsa + auto-renew /api/session berkala
