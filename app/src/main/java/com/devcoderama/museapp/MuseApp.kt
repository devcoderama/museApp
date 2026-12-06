package com.devcoderama.museapp

import android.app.Application
import android.util.Log
import com.devcoderama.museapp.data.local.AppDatabase
import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.muse.MuseChatRepository
import com.devcoderama.museapp.data.muse.MuseWebEngine
import com.devcoderama.museapp.ui.cleanupAttachmentCache

/**
 * Container manual (tanpa Hilt) — semuanya lokal, tanpa server.
 * Cookie akun tersimpan terenkripsi di LocalAccountStore; chat jalan lewat
 * satu WebView (MuseWebEngine) yang dibuat sekali di sini, di onCreate,
 * dan hidup selama aplikasi — bukan per layar. Jadi grup chat dan tombol
 * Token di tab Akun bisa dipakai tanpa membuka chat 1:1 dulu, dan rotasi
 * layar tidak menghancurkan engine / me-reset sesi.
 */
class MuseApp : Application() {
    lateinit var accountStore: LocalAccountStore
        private set
    lateinit var chatRepository: MuseChatRepository
        private set
    lateinit var db: AppDatabase
        private set

    /**
     * Satu-satunya instance engine chat. Dibuat di onCreate (main thread)
     * dengan applicationContext, jadi tidak leak saat rotasi/navigasi dan
     * tidak dibuat ulang per layar. null hanya kalau pembuatan WebView gagal
     * (mis. WebView sistem rusak) — repo lalu melempar error yang menjelaskan
     * itu, bukan menyuruh buka tab Chat.
     */
    var webEngine: MuseWebEngine? = null
        private set

    override fun onCreate() {
        super.onCreate()
        accountStore = LocalAccountStore(applicationContext)
        db = AppDatabase.get(applicationContext)
        // P2-6: repository memegang AppDatabase — satu-satunya jalur
        // ViewModel ke Room (ViewModel tidak lagi memegang DAO).
        chatRepository = MuseChatRepository(accountStore, db)
        // P1-2: hapus file lampiran di cache yang sudah > 7 hari atau bikin
        // total cache > 500 MB — best effort, tidak pernah melempar.
        cleanupAttachmentCache(applicationContext)
        // onCreate jalan di main thread — syarat pembuatan WebView terpenuhi.
        // MuseWebEngine memakai context.applicationContext untuk WebView-nya.
        webEngine = try {
            MuseWebEngine(applicationContext)
        } catch (e: Exception) {
            Log.w("MuseApp", "Gagal membuat MuseWebEngine saat aplikasi dibuka", e)
            null
        }
        webEngine?.let { chatRepository.attachEngine(it) }
    }

    override fun onTerminate() {
        // onTerminate hanya dipanggil di emulator, bukan di perangkat nyata
        // (di sana proses langsung dimatikan sistem). Tetap dihancurkan di
        // sini supaya tidak ada WebView yang tertinggal saat proses dites.
        webEngine?.destroy()
        webEngine = null
        super.onTerminate()
    }
}
