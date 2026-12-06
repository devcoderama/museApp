// Top-level build file.
// Versi plugin (AGP/Kotlin/KSP) dan dependensi: lihat docs/DEPENDENCIES.md
// (P2-5 — update konservatif, satu langkah minor per artefak).
plugins {
    id("com.android.application") version "8.6.1" apply false
    id("org.jetbrains.kotlin.android") version "2.1.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20" apply false
    id("com.google.devtools.ksp") version "2.1.20-1.0.31" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.20" apply false
}
