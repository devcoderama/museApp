# Screenshot UI — museApp

Tampilan aplikasi museApp v0.2 (Kotlin + Jetpack Compose, Material 3).
Dua tab utama: **Chat** dan **Akun**.

> **Catatan:** gambar di bawah ini adalah *preview* yang digambar dari kode
> UI (`ChatScreen.kt`, `AccountsScreen.kt`, `MainActivity.kt`) — bukan
> tangkapan layar perangkat. Aplikasi belum pernah dijalankan di HP/emulator
> saat gambar ini dibuat, jadi warna dan susunan bisa sedikit berbeda dari
> hasil akhir. Kalau sudah ada tangkapan layar asli, ganti file PNG di
> `docs/screnshot/` dengan nama yang sama dan README ini langsung menampilkan
> yang baru.

## 1. Chat — percakapan dengan Muse

Bar akun aktif di atas (label + tanggal kedaluwarsa sesi), bubble pesan
pengguna (ungu, kanan) dan jawaban Muse (abu-abu), lalu kolom input di bawah
dengan tombol `+` (chat baru), kolom teks, dan tombol kirim.

![Chat](screnshot/01-chat.png)

## 2. Chat — daftar thread

Saat belum ada thread yang dibuka: daftar thread tersimpan di Room, lengkap
dengan tombol **Buka** dan hapus (✕) per thread. Ketik langsung di bawah untuk
memulai chat baru.

![Daftar thread](screnshot/02-threads.png)

## 3. Akun — daftar akun lokal

Setiap akun tampil sebagai kartu: label + status **AKTIF**, status sesi
(Sehat / Rusak / Belum dicek), tanggal kedaluwarsa, jumlah pemakaian, dan
jumlah cookie tersimpan. Ada switch aktif/nonaktif, tombol **Pilih/Lepas**,
**Tes sesi**, dan **Hapus**. Satu akun aktif dalam satu waktu.

![Daftar akun](screnshot/03-accounts.png)

## 4. Akun — tambah akun (login di aplikasi)

Tombol **+ Tambah akun** membuka form ini: pilih **Login di aplikasi**
(WebView `muse.ai`, cookie `hatch_sess` dibaca otomatis setelah login) atau
**Tempel cookie**. Cookie hanya disimpan terenkripsi di HP dan dipakai ke
`muse.ai` saja; sesi berlaku ~2 hari (`hatch_vml`).

![Tambah akun](screnshot/04-add-account.png)

## File gambar

| File | Layar |
| --- | --- |
| `screnshot/01-chat.png` | Tab Chat — percakapan |
| `screnshot/02-threads.png` | Tab Chat — daftar thread |
| `screnshot/03-accounts.png` | Tab Akun — daftar akun |
| `screnshot/04-add-account.png` | Tab Akun — tambah akun |

Semua gambar berukuran 1080×1920 (PNG). Untuk menambah layar baru, simpan
dengan nama `05-nama-layar.png` di folder yang sama dan tambahkan bagiannya
di README ini.
