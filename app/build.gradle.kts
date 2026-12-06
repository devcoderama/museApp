plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.devcoderama.museapp"
    compileSdk = 35

    // BuildConfig dipakai Pengaturan untuk menampilkan versi aplikasi.
    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.devcoderama.museapp"
        minSdk = 26
        targetSdk = 35
        // Versi otomatis dari CI: gradle -PversionCode=.. -PversionName=..
        // (CI menghitungnya dari jumlah commit). Build lokal tanpa
        // properti itu memakai nilai default di bawah.
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 3
        versionName = (project.findProperty("versionName") as String?) ?: "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Tanda tangan tetap (release keystore): supaya update APK bisa
    // diinstal menimpa versi lama tanpa hapus dulu. Keystore disimpan
    // sebagai GitHub Secret (base64) dan didekode CI ke release.keystore;
    // password/alias dibaca dari environment. Tanpa env ini (mis. build
    // lokal), build release tetap jalan tapi tidak ditandatangani.
    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        release {
            // R8 (P1-7): minify + shrink resources untuk APK release.
            // Aturan keep di proguard-rules.pro melindungi Room,
            // kotlinx-serialization, dan WebView/JS interface.
            isMinifyEnabled = true
            isShrinkResources = true
            if (System.getenv("KEYSTORE_PASSWORD") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Versi dependensi (P2-5): lihat docs/DEPENDENCIES.md untuk daftar
    // lengkap update (dari -> ke + alasan) dan yang sengaja tidak di-update.
    val composeBom = platform("androidx.compose:compose-bom:2024.10.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.navigation:navigation-compose:2.8.9")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.3.1")
    implementation("androidx.compose.material:material-icons-extended:1.7.0")
    implementation("androidx.webkit:webkit:1.13.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Room — riwayat chat lokal (thread + pesan). Cookie akun disimpan
    // terenkripsi di EncryptedSharedPreferences (LocalAccountStore), bukan di Room.
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    // Network lokal: OkHttp hanya untuk GET/POST https://muse.ai/api/session
    // dan /api/hatch/vm/wake. Chat-nya lewat WebView, bukan REST.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    // Unit test JVM (P1-8): parser kuota/cookie, ringkasan akun, logika
    // snapshot streaming, dan memberIds grup — tanpa WebView / emulator.
    testImplementation("junit:junit:4.13.2")
}
