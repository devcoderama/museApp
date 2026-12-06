# Add project specific ProGuard rules here.
-keep class com.devcoderama.museapp.data.local.** { *; }
-keep class com.devcoderama.museapp.data.muse.** { *; }

# R8 (P1-7): jangan buang/rename yang dipakai lewat refleksi.
# Room: entity, DAO, dan database dipakai lewat anotasi + refleksi.
-keep class com.devcoderama.museapp.data.local.*Entity { *; }
-keep class com.devcoderama.museapp.data.local.*Dao { *; }
-keep class com.devcoderama.museapp.data.local.*Database { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao class *
# kotlinx-serialization: kelas @Serializable + serializer-nya.
-keep @kotlinx.serialization.Serializable class **
-keepclassmembers @kotlinx.serialization.Serializable class ** { *** Companion; }
-keepclassmembers class kotlinx.serialization.json.** { *; }
# Tink (lewat androidx.security:security-crypto, EncryptedSharedPreferences)
# mereferensikan 4 anotasi error-prone yang tidak ada di classpath
# (CanIgnoreReturnValue, CheckReturnValue, Immutable, RestrictedApi).
# Itu hanya anotasi (CLASS retention) — tidak dibutuhkan saat runtime —
# jadi cukup -dontwarn, sesuai saran R8 sendiri. Tanpa ini,
# :app:minifyReleaseWithR8 gagal dengan "Missing classes detected".
-dontwarn com.google.errorprone.annotations.**
# WebView: antarmuka JavaScript (kalau ada @JavascriptInterface) dan
# kelas yang dipanggil dari JS harus utuh.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class android.webkit.** { *; }
