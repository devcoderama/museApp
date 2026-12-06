package com.devcoderama.museapp

import android.app.Application
import com.devcoderama.museapp.data.local.AppDatabase
import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.muse.MuseChatRepository

/**
 * Container manual (tanpa Hilt) — semuanya lokal, tanpa server.
 * Cookie akun tersimpan terenkripsi di LocalAccountStore; chat jalan lewat
 * WebView (MuseWebEngine) yang dipasang dari ChatScreen.
 */
class MuseApp : Application() {
    lateinit var accountStore: LocalAccountStore
        private set
    lateinit var chatRepository: MuseChatRepository
        private set
    lateinit var db: AppDatabase
        private set

    override fun onCreate() {
        super.onCreate()
        accountStore = LocalAccountStore(applicationContext)
        chatRepository = MuseChatRepository(accountStore)
        db = AppDatabase.get(applicationContext)
    }
}
