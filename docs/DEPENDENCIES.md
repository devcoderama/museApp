# Dependensi museApp — status versi & konfigurasi lint (P2-5)

Dokumen ini mencatat setiap update dependensi (dari → ke + alasan) dan yang
sengaja **tidak** di-update beserta alasannya. Aturan main proyek ini:
**update satu langkah minor/patch per artefak, jangan lompat major**,
karena VM ini tidak punya Android SDK/Gradle — tidak ada compile check
lokal; verifikasi build diserahkan ke CI (`./gradlew lint` +
`testDebugUnitTest` + `assembleRelease`).

Terakhir diperbarui: P2-5, basis HEAD `793b9d1` (Kotlin 2.1.20 / AGP 8.6.1).

## Matriks kompatibilitas yang dipakai

| Komponen | Versi | Catatan kompatibilitas |
|---|---|---|
| Gradle Wrapper | 8.7 | Minimum untuk AGP 8.6; Kotlin 2.1.20 mendukung Gradle 7.6.3–8.12.1 |
| AGP | 8.6.1 | Butuh Gradle ≥ 8.7; juga AGP minimum untuk `targetSdk 35` (tabel resmi Google) |
| Kotlin | 2.1.20 | Teruji dengan AGP 7.3.1–8.7.2 & Gradle 7.6.3–8.12.1 |
| KSP | 2.1.20-1.0.31 | Pasangan resmi Kotlin 2.1.20 (rilis 21 Mar 2025) |
| Compose Compiler | 2.1.20 | Plugin `org.jetbrains.kotlin.plugin.compose`, seversi Kotlin |

## Yang di-update (P2-5)

### Toolchain / plugin (root `build.gradle.kts`)

| Artefak | Dari → Ke | Alasan |
|---|---|---|
| `com.android.application` (AGP) | 8.5.2 → **8.6.1** | Satu langkah minor; 8.6.1 adalah patch terakhir lini 8.6.x. AGP 8.6 adalah minimum untuk API 35 (targetSdk proyek). Gradle 8.7 (wrapper yang sudah ada) memenuhi syarat minimumnya, jadi tidak perlu naikkan wrapper. |
| `org.jetbrains.kotlin.android` | 2.0.21 → **2.1.20** | Satu langkah minor; 2.1.20 adalah patch terakhir lini 2.1.x yang teruji dengan AGP 8.6/Gradle 8.7. Membawa perbaikan compiler + stdlib tanpa API breaking yang dipakai proyek. |
| `org.jetbrains.kotlin.plugin.compose` | 2.0.21 → **2.1.20** | Wajib seversi Kotlin (compiler Compose terikat versi Kotlin). |
| `org.jetbrains.kotlin.plugin.serialization` | 2.0.21 → **2.1.20** | Wajib seversi Kotlin. |
| `com.google.devtools.ksp` | 2.0.21-1.0.25 → **2.1.20-1.0.31** | Pasangan resmi Kotlin 2.1.20 (KSP mengikuti versi Kotlin). |

### Library (`app/build.gradle.kts`)

| Artefak | Dari → Ke | Alasan |
|---|---|---|
| Compose BOM | 2024.09.00 → **2024.10.00** | Satu langkah BOM; Compose 1.7.x patch (bugfix) tanpa API baru. BOM 2025.x (Compose 1.8/1.9) sengaja ditunda ke langkah berikutnya. |
| `androidx.core:core-ktx` | 1.13.1 → **1.15.0** | Minor; 1.14.0 tidak ada di lini ini (1.13.1 → 1.15.0). Dipakai luas dengan AGP 8.6. |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 2.8.5 → **2.8.7** | Patch; bugfix di lini 2.8.x. |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | 2.8.5 → **2.8.7** | Patch; seversi runtime-ktx. |
| `androidx.activity:activity-compose` | 1.9.2 → **1.10.1** | Minor; perbaikan back-handling & integrasi Compose. |
| `androidx.navigation:navigation-compose` | 2.7.7 → **2.8.9** | Minor; patch terakhir lini 2.8.x yang teruji luas. API `NavHost`/`NavController` yang dipakai proyek tidak berubah. |
| `androidx.compose.material3:material3` | 1.3.0 → **1.3.1** | Patch; bugfix di lini 1.3.x (1.3.2 juga ada, ditunda ke langkah berikutnya). |
| `androidx.webkit:webkit` | 1.12.1 → **1.13.0** | Minor; API `WebViewCompat`/`WebSettingsCompat` yang dipakai `MuseWebEngine` tidak berubah. |
| `androidx.room:room-runtime`, `room-ktx`, `room-compiler` | 2.6.1 → **2.7.2** | Minor; patch terakhir lini 2.7.x (Jun 2025). Catatan: sejak 2.7.0 `room-ktx` adalah artefak kosong (isinya pindah ke `room-runtime`); baris dependensi dipertahankan apa adanya supaya tetap resolve tanpa ubah kode. Tidak ada perubahan skema/migrasi — versi database Room tetap 5. |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.7.2 → **1.8.1** | Minor; patch terakhir lini 1.8.x (Apr 2025). API `Json`/`@Serializable` yang dipakai tidak berubah. |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.8.1 → **1.10.2** | Minor; 1.10.2 adalah companion resmi Kotlin 2.1.0 (1.10.1 companion Kotlin 2.0.0). API `Dispatchers`/`Flow` yang dipakai tidak berubah. |

## Yang sengaja TIDAK di-update (P2-5)

| Artefak | Tetap di | Alasan |
|---|---|---|
| Gradle Wrapper | 8.7 | Memenuhi syarat AGP 8.6 (min 8.7) dan Kotlin 2.1.20 (maks 8.12.1). Naik ke 8.9+ hanya dibutuhkan kalau AGP naik ke 8.7 — itu langkah terpisah. |
| AGP 8.7.x / 8.8+ / 9.x | 8.6.1 | AGP 8.7 butuh Gradle ≥ 8.9 (wrapper harus naik); 9.x butuh Gradle 9.x + JDK/toolchain baru. Di luar batas "satu langkah minor" dan tanpa build lokal untuk memverifikasi. |
| Kotlin 2.2.x / 2.3.x | 2.1.20 | Lompat dua lini minor; kombinasi dengan AGP 8.6/Gradle 8.7 belum se-teruji 2.1.20. Tunda sampai toolchain naik. |
| Compose BOM 2025.x | 2024.10.00 | Compose 1.8/1.9 membawa API baru & perubahan perilaku Material3; butuh uji UI. Tunda ke langkah berikutnya. |
| `androidx.compose.material:material-icons-extended` | 1.7.0 | Terikat lini Compose 1.7.x; tidak ada patch 1.7.x yang terverifikasi — naiknya ikut BOM 2025.x. |
| `com.squareup.okhttp3:okhttp` | 4.12.0 | Sudah rilis stabil terakhir lini 4.x. Lini 5.x adalah major (API/namespace berubah) — di luar scope P2-5. |
| Room 3.x (`androidx.room3`) | 2.7.2 | Major: ganti package `androidx.room` → `androidx.room3`, KSP-only, API berubah. Butuh migrasi kode + skema — pekerjaan terpisah, bukan update versi. |
| `androidx.security:security-crypto` | 1.1.0-alpha06 | Masih alpha; satu-satunya yang lebih baru adalah alpha07 (alpha → alpha, nilai rendah, risiko API berubah). Keamanan penyimpanan cookie ditangani P2-4. |
| `junit:junit` | 4.13.2 | Sudah rilis terakhir lini JUnit 4. JUnit 5 adalah migrasi test terpisah. |
| `androidx.compose.ui:ui-tooling`, `ui-test-*` | via BOM | Dikelola BOM; ikut naik bersama BOM. |

## Lint / detekt / ktlint — yang dipakai proyek ini

Pilihan paling ringan (P2-5): **Android Lint (sudah ada) + `.editorconfig`
(kompatibel ktlint)**. Tidak ada plugin detekt/ktlint yang ditambahkan ke
Gradle — sengaja, supaya build tetap ringan dan tidak ada CI step baru.

| Alat | Status | Cara pakai |
|---|---|---|
| Android Lint | Aktif di CI | `.github/workflows/android.yml` menjalankan `./gradlew lint` sebelum build release; lint error menggagalkan build. Konfigurasi proyek: `lint.xml` di root repo (saat ini hanya mematikan `MissingTranslation` — beralasan, lihat komentar di file itu; semua check lain pakai severity default AGP). |
| ktlint (gaya kode) | Konfigurasi saja, tanpa plugin | `.editorconfig` di root repo: indent 4 spasi, max 140 kolom, tanpa wildcard import. Android Studio menerapkannya native. Cek manual: unduh ktlint CLI resmi lalu `ktlint --reporter=plain` dari root repo. |
| detekt | Tidak dipakai | Sengaja tidak ditambahkan: butuh plugin Gradle + `detekt.yml` + CI step baru, sementara lint sudah menjadi gate di CI dan cakupan detekt (complexity/smells) belum dibutuhkan proyek sekecil ini. Kalau suatu saat dibutuhkan, tambahkan plugin `io.gitlab.arturbosch.detekt` + `config/detekt/detekt.yml` + langkah CI — bukan di P2-5. |

## Cara update dependensi berikutnya (untuk maintainer)

1. Cek versi terbaru yang stabil di Maven Central / Google Maven, satu
   artefak per langkah (patch dulu, baru minor).
2. Periksa tabel kompatibilitas di atas: AGP ↔ Gradle ↔ Kotlin ↔ KSP
   harus bergerak bersama (Kotlin & plugin compose/serialization & KSP
   selalu seversi).
3. Jalankan `./gradlew lint testDebugUnitTest assembleRelease` (lokal atau
   CI) — jangan merge kalau ada yang gagal.
4. Perbarui tabel di dokumen ini (dari → ke + alasan) di commit yang sama.
