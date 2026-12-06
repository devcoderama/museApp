# Screenshot UI — museApp v0.4 (tema kaca)

Tampilan aplikasi museApp v0.4 (Kotlin + Jetpack Compose, Material 3,
**tema kaca / glassmorphism**): latar gelap bersemburat biru/ungu/teal,
panel semi-transparan berbingkai tipis di bar atas, kolom input, dan kartu,
plus animasi modern (transisi layar, pesan muncul fade + scale). Layar utama
tetap **daftar obrolan** seperti Telegram.

> **Catatan:** gambar di bawah ini adalah *preview* yang digambar dari kode
> UI (`ChatListScreen.kt`, `ChatScreen.kt`, `GroupChatScreen.kt`,
> `CreateGroupScreen.kt`, `Glass.kt`) — bukan tangkapan layar perangkat.
> Aplikasi belum pernah dijalankan di HP/emulator saat gambar ini dibuat,
> jadi warna dan susunan bisa sedikit berbeda dari hasil akhir. Kalau sudah
> ada tangkapan layar asli, ganti file PNG di `docs/screnshot/` dengan nama
> yang sama dan README ini langsung menampilkan yang baru. Gambar digambar
> ulang dengan `docs/render_v04.py`.

## 1. Daftar obrolan — akun Muse + grup

Satu baris per akun Muse: avatar lingkaran berisi huruf awal nama (warna
deterministik per akun), nama di atas, dan **di bawah nama: sisa token +
kedaluwarsa cookie** (`Sisa token: 99% • Exp 08 Des 21:40`). Di bawah daftar
akun ada bagian **Grup Muse**. Ketuk baris/profil -> halaman chat akun itu.
Tombol `+` di kanan bawah -> buat grup baru.

![Daftar obrolan](screnshot/01-chat-list.png)

## 2. Chat 1:1 — ketuk profil akun

Bar atas kaca menampilkan avatar + nama akun + sisa token / kedaluwarsa
cookie. Bubble pengguna (biru kaca, kanan) dan jawaban Muse (kaca abu-abu),
lalu kolom input kaca di bawah — tombol klip di samping kolom input untuk
**melampirkan foto, video, atau file** (baru di v0.4).

![Chat 1:1](screnshot/02-chat.png)

## 3. Chat grup — balasan ber-avatar + nama

Tiap balasan Muse di grup menampilkan **avatar + nama akun pengirimnya** di
atas bubble, persis seperti anggota grup di Telegram. Pesan sendiri rata
kanan tanpa avatar. Saat satu anggota sedang menjawab, tampil
`"<nama> sedang mengetik…"`. Kolom input kaca juga punya tombol klip untuk
lampiran — lampiran ditempel ke tiap jawaban anggota grup.
![Chat grup](screnshot/03-group-chat.png)

## 4. Buat grup — tambah anggota satu per satu

Beri nama grup, lalu centang akun Muse yang mau ikut (minimal 2). Pesan yang
dikirim ke grup dijawab **bergiliran** oleh tiap anggota — karena
`CookieManager` Android hanya bisa satu akun aktif dalam satu waktu, jawaban
muncul berurutan, bukan bersamaan.

![Buat grup](screnshot/04-create-group.png)

## Sisa token — dari mana?

Sisa token dibaca dari panel Settings web muse.ai (General -> Usage, port
dari `quota()` di muse2api/engine.py): persentase mingguan yang terpakai,
sisa token tambahan, dan tanggal reset mingguan. Tombol **Token** di kartu
akun (layar Kelola Akun) memperbarui angka itu lewat WebView. Kalau belum
pernah dicek, tampil `Sisa token: —`.

## File gambar

| File | Layar |
| --- | --- |
| `screnshot/01-chat-list.png` | Daftar obrolan (akun + grup) |
| `screnshot/02-chat.png` | Chat 1:1 dengan satu akun Muse |
| `screnshot/03-group-chat.png` | Chat grup antar Muse |
| `screnshot/04-create-group.png` | Buat grup, tambah anggota |

Semua gambar berukuran 1080×1920 (PNG). Untuk menambah layar baru, simpan
dengan nama `05-nama-layar.png` di folder yang sama dan tambahkan bagiannya
di README ini. Untuk menggambar ulang keempat gambar di atas, jalankan
`python3 docs/render_v04.py` dari root repo.
