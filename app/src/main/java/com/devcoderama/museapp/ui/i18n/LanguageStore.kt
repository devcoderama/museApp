package com.devcoderama.museapp.ui.i18n

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bahasa aplikasi yang dipilih user, tersimpan di SharedPreferences
 * (bukan EncryptedSharedPreferences — ini bukan data sensitif).
 *
 * Bahasa yang didukung sekarang: "id" (Bahasa Indonesia) dan "en" (English).
 * Bahasa lain ditandai "Segera hadir" di Pengaturan dan belum bisa dipilih.
 */
class LanguageStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("museapp_prefs", Context.MODE_PRIVATE)

    private val _language = MutableStateFlow(prefs.getString(KEY_LANGUAGE, "id") ?: "id")
    val language: StateFlow<String> = _language.asStateFlow()

    fun setLanguage(code: String) {
        val normalized = if (code in SUPPORTED) code else "id"
        prefs.edit().putString(KEY_LANGUAGE, normalized).apply()
        _language.value = normalized
    }

    companion object {
        const val KEY_LANGUAGE = "language"
        val SUPPORTED = listOf("id", "en")
        val LANGUAGE_NAMES = mapOf(
            "id" to "Bahasa Indonesia",
            "en" to "English",
        )
    }
}
