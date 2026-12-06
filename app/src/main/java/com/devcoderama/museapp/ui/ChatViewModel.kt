package com.devcoderama.museapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devcoderama.museapp.data.local.AppDatabase
import com.devcoderama.museapp.data.local.ChatMessageEntity
import com.devcoderama.museapp.data.local.ChatThreadEntity
import com.devcoderama.museapp.data.local.GroupEntity
import com.devcoderama.museapp.data.local.GroupMessageEntity
import com.devcoderama.museapp.data.local.LocalAccountStore
import com.devcoderama.museapp.data.muse.MuseChatRepository
import com.devcoderama.museapp.data.muse.MuseStreamTimeoutException
import com.devcoderama.museapp.data.muse.StreamPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ChatViewModel(
    private val repo: MuseChatRepository,
    private val store: LocalAccountStore,
    private val db: AppDatabase,
) : ViewModel() {

    val threads = db.chatDao().threads()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val groups = db.chatDao().groups()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Pesan terakhir tiap akun / grup untuk daftar chat (P2-2).
     * Baris akun menampilkan isi pesan terakhir yang sebenarnya dari
     * thread-thread akun itu (bukan judul thread = pesan pertama yang
     * dipotong 40 karakter), baris grup menampilkan pesan grup terakhir.
     * Dimuat ulang setiap kali daftar thread/grup berubah — pesan baru
     * memanggil touchThread()/touchGroup() (atau insert thread/grup),
     * daftar berubah, query LIMIT 1 jalan lagi. Key yang tidak ada di
     * map = akun/grup itu belum punya pesan sama sekali.
     */
    val lastMessageByAccount: StateFlow<Map<String, ChatMessageEntity>> =
        threads.mapLatest { list ->
            list.mapNotNull { it.accountId }.distinct().mapNotNull { id ->
                db.chatDao().lastMessageForAccount(id)?.let { id to it }
            }.toMap()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val lastGroupMessageByGroup: StateFlow<Map<String, GroupMessageEntity>> =
        groups.mapLatest { list ->
            list.mapNotNull { group ->
                db.chatDao().lastGroupMessage(group.id)?.let { group.id to it }
            }.toMap()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _currentGroupId = MutableStateFlow<String?>(null)
    val currentGroupId: StateFlow<String?> = _currentGroupId.asStateFlow()

    private val _groupReplying = MutableStateFlow<String?>(null) // label akun yang sedang menjawab di grup
    val groupReplying: StateFlow<String?> = _groupReplying.asStateFlow()

    /** Buka chat 1:1 dengan akun tertentu (dari daftar chat ala Telegram). */
    fun openAccountChat(accountId: String) {
        store.select(accountId)
        _currentGroupId.value = null
        val threadId = threads.value.firstOrNull { it.accountId == accountId }?.id
        _currentThreadId.value = threadId
        // P0-4: buka juga thread WEB-nya (bukan cuma salinan Room) supaya
        // Muse menjawab dengan konteks percakapan lama.
        if (threadId != null) openWebThreadFor(threadId)
    }

    /** Load URL thread web untuk satu thread lokal; gagalnya tampil sebagai error, bukan diam-diam. */
    private fun openWebThreadFor(threadId: String) {
        viewModelScope.launch {
            runCatching {
                val thread = db.chatDao().threadById(threadId) ?: return@launch
                repo.openThread(thread.webThreadId)
            }.onFailure { _error.value = it.message }
        }
    }

    fun openGroup(groupId: String) {
        _currentGroupId.value = groupId
        _currentThreadId.value = null
    }

    fun groupMessages(groupId: String) = db.chatDao().groupMessages(groupId)

    /**
     * Pagination (P1-5): akses halaman pesan tanpa load seluruh thread.
     * PAGE_SIZE = 100 — cukup besar supaya scroll awal tidak bolak-balik
     * query, cukup kecil supaya thread 500+ pesan tidak OOM. Pola pakai:
     * muat latestMessages(PAGE_SIZE) dulu, lalu halaman lama dengan
     * messagesPaged(threadId, PAGE_SIZE, offset) saat user scroll ke atas.
     * messages()/groupMessages() (Flow penuh) dipertahankan untuk
     * kompatibilitas — layar yang sudah memakainya tidak diubah di sini.
     */
    companion object {
        const val MESSAGE_PAGE_SIZE = 100
    }

    suspend fun messagesPaged(threadId: String, limit: Int = MESSAGE_PAGE_SIZE, offset: Int = 0): List<ChatMessageEntity> =
        db.chatDao().messagesPaged(threadId, limit, offset)

    /** N pesan terbaru thread, sudah dalam urutan tampil (ASC). */
    suspend fun latestMessages(threadId: String, limit: Int = MESSAGE_PAGE_SIZE): List<ChatMessageEntity> =
        db.chatDao().latestMessages(threadId, limit).reversed()

    suspend fun messageCount(threadId: String): Int = db.chatDao().messageCount(threadId)

    suspend fun groupMessagesPaged(groupId: String, limit: Int = MESSAGE_PAGE_SIZE, offset: Int = 0): List<GroupMessageEntity> =
        db.chatDao().groupMessagesPaged(groupId, limit, offset)

    /** N pesan terbaru grup, sudah dalam urutan tampil (ASC). */
    suspend fun latestGroupMessages(groupId: String, limit: Int = MESSAGE_PAGE_SIZE): List<GroupMessageEntity> =
        db.chatDao().latestGroupMessages(groupId, limit).reversed()

    suspend fun groupMessageCount(groupId: String): Int = db.chatDao().groupMessageCount(groupId)

    /**
     * P2-3: validasi pembuatan grup di ViewModel (bukan cuma di UI — tombol
     * di CreateGroupScreen memang sudah nonaktif kalau < 2 anggota, tapi
     * ViewModel tidak boleh percaya begitu saja pada pemanggilnya).
     * Grup butuh minimal 2 anggota yang valid (ada di daftar akun, tanpa
     * duplikat). Gagal -> _error berisi pesan yang jelas, grup tidak dibuat,
     * dan kembalikan false supaya pemanggil (MainActivity) tidak navigasi
     * pergi sebelum user sempat membaca pesannya.
     */
    fun createGroup(title: String, memberIds: List<String>): Boolean {
        val validIds = memberIds.distinct().filter { id ->
            store.accounts.value.any { it.id == id }
        }
        if (validIds.size < 2) {
            _error.value = "Grup butuh minimal 2 anggota — pilih minimal 2 akun Muse."
            return false
        }
        _error.value = null
        viewModelScope.launch {
            val group = GroupEntity(
                title = title.ifBlank { validIds.mapNotNull { id -> store.accounts.value.firstOrNull { it.id == id }?.label }.joinToString(", ") },
                memberIdsJson = Json.encodeToString(validIds),
            )
            db.chatDao().insertGroup(group)
            _currentGroupId.value = group.id
        }
        return true
    }

    /**
     * P2-3: tambah anggota — dipakai dialog "Kelola anggota" di
     * GroupChatScreen (sebelumnya fungsi ini mati: tidak ada pemanggil).
     * Akun harus ada dan aktif; kalau sudah jadi anggota, tidak diapa-apakan.
     */
    fun addMember(group: GroupEntity, accountId: String) {
        val account = store.accounts.value.firstOrNull { it.id == accountId }
        if (account == null || !account.enabled) {
            _error.value = "Akun tidak ditemukan atau nonaktif — tidak bisa ditambahkan ke grup."
            return
        }
        if (accountId in group.memberIds) return
        viewModelScope.launch {
            val ids = (group.memberIds + accountId).distinct()
            db.chatDao().updateGroup(group.copy(memberIdsJson = Json.encodeToString(ids)))
        }
    }

    /**
     * P2-3: hapus anggota — dipakai dialog "Kelola anggota" di
     * GroupChatScreen (sebelumnya fungsi ini mati). Grup harus menyisakan
     * minimal 2 anggota; penghapusan yang melanggar itu ditolak dengan
     * pesan yang jelas dan grup tidak diubah.
     */
    fun removeMember(group: GroupEntity, accountId: String) {
        if (accountId !in group.memberIds) return
        val ids = group.memberIds - accountId
        if (ids.size < 2) {
            _error.value = "Grup harus punya minimal 2 anggota — anggota ini tidak bisa dihapus."
            return
        }
        viewModelScope.launch {
            db.chatDao().updateGroup(group.copy(memberIdsJson = Json.encodeToString(ids)))
        }
    }

    fun deleteGroup(id: String) {
        viewModelScope.launch {
            db.chatDao().deleteGroup(id)
            if (_currentGroupId.value == id) _currentGroupId.value = null
        }
    }

    /** Kirim ke grup: pesan user sekali, lalu tiap anggota Muse menjawab bergiliran. */
    fun sendGroup(prompt: String, attachment: Attachment? = null) {
        val text = prompt.trim()
        val groupId = _currentGroupId.value ?: return
        if ((text.isEmpty() && attachment == null) || _isGenerating.value) return
        generationJob = viewModelScope.launch {
            // Mutex: tolak kirim kedua yang bersamaan. tryLock di dalam
            // launch (bukan di luar) supaya dua ketukan cepat yang lolos
            // cek _isGenerating tetap hanya satu yang jalan.
            if (!sendMutex.tryLock()) return@launch
            _isGenerating.value = true
            _error.value = null
            try {
                val group = db.chatDao().groupById(groupId) ?: return@launch
                db.chatDao().insertGroupMessage(
                    GroupMessageEntity(
                        groupId = groupId, senderId = "user", senderLabel = "Kamu", role = "user", content = text,
                        attachmentUri = attachment?.uri?.toString(),
                        attachmentType = attachment?.type,
                        attachmentName = attachment?.name,
                    ),
                )
                repo.sendToGroup(group, text, attachment) { member, answer ->
                    _groupReplying.value = member.label
                    db.chatDao().insertGroupMessage(
                        GroupMessageEntity(groupId = groupId, senderId = member.id, senderLabel = member.label, role = "assistant", content = answer),
                    )
                }
                db.chatDao().touchGroup(groupId)
            } catch (e: CancellationException) {
                // Stop ditekan: snapshot parsial anggota yang sedang
                // menjawab sudah disimpan oleh repo.sendToGroup. Jangan
                // tampilkan error palsu — teruskan pembatalan supaya
                // Job berakhir batal.
                throw e
            } catch (e: Exception) {
                _error.value = e.message ?: "Chat grup gagal"
            } finally {
                sendMutex.unlock()
                _isGenerating.value = false
                _groupReplying.value = null
            }
        }
    }

    private val _currentThreadId = MutableStateFlow<String?>(null)
    val currentThreadId: StateFlow<String?> = _currentThreadId.asStateFlow()

    /** Thread lokal yang sedang dibuka (untuk banner thread lama di ChatScreen). */
    val currentThread: StateFlow<ChatThreadEntity?> =
        combine(threads, _currentThreadId) { list, id ->
            id?.let { list.firstOrNull { t -> t.id == id } }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    /** Fase streaming engine (P0-3) — dibaca layar untuk status/log. */
    val streamPhase: StateFlow<StreamPhase> get() = repo.streamPhase

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /**
     * P0-2: pelindung kirim ganda + pegangan Job generasi aktif.
     * send()/sendGroup() memegang sendMutex selama satu generasi penuh
     * (tryLock: kirim kedua yang bersamaan ditolak). stopChat() TIDAK
     * butuh mutex — ia hanya membatalkan generationJob, jadi tetap bisa
     * dipanggil saat generating.
     */
    private val sendMutex = Mutex()
    private var generationJob: Job? = null

    /**
     * Hentikan jawaban yang sedang berjalan (P0-2, tombol Stop di
     * ChatScreen / GroupChatScreen).
     * 1) Batalkan Job pengumpul streaming — finally di send()/sendGroup()
     *    menyimpan snapshot parsial terakhir ke Room dan mengembalikan
     *    input (_isGenerating=false, _streamingText="",
     *    _groupReplying=null).
     * 2) Klik tombol Stop di halaman web supaya Muse juga berhenti
     *    menghasilkan di sisi web (best effort, tidak boleh error).
     * Tidak menampilkan pesan error apa pun. No-op kalau tidak generating.
     */
    fun stopChat() {
        if (!_isGenerating.value) return
        viewModelScope.launch {
            generationJob?.cancel()
            runCatching { repo.stopChat() }
        }
    }

    fun selectThread(id: String?) {
        _currentThreadId.value = id
        // P0-4: buka thread WEB-nya, jangan cuma ganti threadId lokal.
        if (id != null) openWebThreadFor(id)
    }

    fun newThread() {
        _currentThreadId.value = null
        _error.value = null
        viewModelScope.launch {
            runCatching { repo.newThread() }.onFailure { _error.value = it.message }
        }
    }

    fun messages(threadId: String?): Flow<List<ChatMessageEntity>> =
        // threadId null (belum ada thread dipilih) -> flow kosong yang stabil,
        // supaya pemanggil bisa collectAsState tanpa if/else (P0-5).
        threadId?.let { db.chatDao().messages(it) } ?: flowOf(emptyList())

    fun clearError() { _error.value = null }

    fun send(prompt: String, attachment: Attachment? = null) {
        val text = prompt.trim()
        if ((text.isEmpty() && attachment == null) || _isGenerating.value) return
        generationJob = viewModelScope.launch {
            // Mutex: tolak kirim kedua yang bersamaan (lihat sendGroup).
            if (!sendMutex.tryLock()) return@launch
            _isGenerating.value = true
            _error.value = null
            _streamingText.value = ""
            // Dideklarasikan di luar try supaya catch CancellationException
            // bisa menyimpan snapshot parsial terakhir yang sudah terkumpul.
            // sb menampung snapshot lengkap terbaru (P0-3: replace, bukan
            // append); savedThreadId diisi begitu threadId diketahui di
            // dalam try (cabang baru / lama P0-4).
            val sb = StringBuilder()
            var savedThreadId: String? = null
            try {
                val existingThread = _currentThreadId.value?.let { db.chatDao().threadById(it) }
                // Thread milik akun lain: pilih akun itu dulu, supaya switch
                // akun di repo terjadi sebelum thread web dibuka (bukan sesudah).
                existingThread?.accountId?.let { ownerId ->
                    if (ownerId != store.selectedAccount?.id) store.select(ownerId)
                }
                val threadId: String
                val webThreadId: String?
                if (existingThread == null) {
                    // P0-4: buat thread WEB dulu — kalau repo.newThread()
                    // gagal, JANGAN sisakan thread lokal kosong di database.
                    // Thread lokal + pesan pertama lalu dibuat dalam SATU
                    // transaksi Room (insertThreadWithMessage).
                    repo.newThread()
                    val thread = ChatThreadEntity(
                        title = text.ifBlank { attachment?.name ?: "Lampiran" }.take(40),
                        accountId = store.selectedAccount?.id,
                    )
                    db.chatDao().insertThreadWithMessage(
                        thread,
                        ChatMessageEntity(
                            threadId = thread.id, role = "user", content = text,
                            attachmentUri = attachment?.uri?.toString(),
                            attachmentType = attachment?.type,
                            attachmentName = attachment?.name,
                        ),
                    )
                    _currentThreadId.value = thread.id
                    threadId = thread.id
                    webThreadId = null
                } else {
                    threadId = existingThread.id
                    webThreadId = existingThread.webThreadId
                    db.chatDao().insertMessage(
                        ChatMessageEntity(
                            threadId = threadId, role = "user", content = text,
                            attachmentUri = attachment?.uri?.toString(),
                            attachmentType = attachment?.type,
                            attachmentName = attachment?.name,
                        ),
                    )
                }
                savedThreadId = threadId
                // Riwayat multi-turn sudah ada di thread web muse.ai — kirim
                // hanya prompt baru, dan simpan salinannya ke Room untuk dibaca offline.
                // webThreadId diteruskan supaya repo membuka thread web yang
                // benar sebelum kirim (bukan /thread/new yang kosong).
                // streamChat meng-emit snapshot lengkap jawaban (P0-3):
                // ganti teks streaming, jangan ditempel — kalau tidak,
                // revisi jawaban Muse akan tampil dua kali di bubble.
                repo.streamChat(text, attachment, webThreadId).collect { fullText ->
                    sb.setLength(0)
                    sb.append(fullText)
                    _streamingText.value = fullText
                }
                val answer = sb.toString()
                if (answer.isNotBlank()) {
                    db.chatDao().insertMessage(
                        ChatMessageEntity(threadId = threadId, role = "assistant", content = answer),
                    )
                }
                // P0-4: tangkap ID thread web yang dibuat muse.ai saat pesan
                // pertama terkirim (/thread/new -> /thread/<id>), simpan ke
                // Room supaya thread ini bisa dibuka lagi dengan konteksnya.
                if (webThreadId == null) {
                    val captured = runCatching { repo.currentWebThreadId() }.getOrNull()
                    if (!captured.isNullOrBlank()) {
                        db.chatDao().setWebThreadId(threadId, captured)
                    }
                }
                db.chatDao().touchThread(threadId)
            } catch (e: CancellationException) {
                // Stop ditekan: sb berisi snapshot lengkap terakhir (P0-3),
                // bukan delta — simpan sebagai pesan assistant (jangan
                // dibuang), jangan tampilkan error, lalu teruskan
                // pembatalan supaya Job berakhir batal. Penyimpanan
                // dibungkus NonCancellable karena coroutine ini sedang
                // dibatalkan — suspend fun biasa akan langsung melempar
                // CancellationException lagi dan snapshot hilang.
                val partial = sb.toString()
                val tid = savedThreadId
                if (partial.isNotBlank() && tid != null) {
                    withContext(NonCancellable) {
                        runCatching {
                            db.chatDao().insertMessage(
                                ChatMessageEntity(threadId = tid, role = "assistant", content = partial),
                            )
                            db.chatDao().touchThread(tid)
                        }
                    }
                }
                throw e
            } catch (e: Exception) {
                // Timeout total (P0-3): jawaban parsial tetap disimpan ke
                // Room, jangan dibuang — user tetap bisa membacanya.
                val partial = (e as? MuseStreamTimeoutException)?.partialText.orEmpty()
                val tid = _currentThreadId.value
                if (partial.isNotBlank() && tid != null) {
                    db.chatDao().insertMessage(
                        ChatMessageEntity(threadId = tid, role = "assistant", content = partial),
                    )
                    db.chatDao().touchThread(tid)
                }
                _error.value = e.message ?: "Chat gagal"
            } finally {
                sendMutex.unlock()
                _isGenerating.value = false
                _streamingText.value = ""
            }
        }
    }

    fun deleteThread(id: String) {
        viewModelScope.launch {
            db.chatDao().deleteThread(id)
            if (_currentThreadId.value == id) _currentThreadId.value = null
        }
    }
}
