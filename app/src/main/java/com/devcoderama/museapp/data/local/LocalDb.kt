package com.devcoderama.museapp.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "threads")
data class ChatThreadEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val accountId: String? = null, // akun yang dipakai saat thread dibuat (info saja)
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * Grup chat antar akun Muse — ala grup Telegram.
 * memberIds disimpan sebagai JSON array id akun (LocalMuseAccount.id),
 * urutan = urutan anggota ditambahkan satu per satu di CreateGroupScreen.
 * Pesan grup tinggal di GroupMessageEntity, BUKAN di thread 1:1.
 */
@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val memberIdsJson: String = "[]", // ["abc123","def456"]
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val memberIds: List<String>
        get() = runCatching {
            kotlinx.serialization.json.Json.decodeFromString<List<String>>(memberIdsJson)
        }.getOrDefault(emptyList())
}

@Entity(
    tableName = "group_messages",
    foreignKeys = [ForeignKey(
        entity = GroupEntity::class,
        parentColumns = ["id"],
        childColumns = ["groupId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("groupId")],
)
data class GroupMessageEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val groupId: String,
    /** id akun Muse pengirim; "user" untuk pesan pengguna sendiri. */
    val senderId: String,
    /** Nama yang tampil di atas bubble — label akun Muse, atau "Kamu". */
    val senderLabel: String,
    val role: String, // "user" | "assistant"
    val content: String,
    /** Lampiran (v0.4): Uri konten file di cache aplikasi, atau null. */
    val attachmentUri: String? = null,
    /** "image" | "video" | "file" — lihat Attachment.kt */
    val attachmentType: String? = null,
    val attachmentName: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(
        entity = ChatThreadEntity::class,
        parentColumns = ["id"],
        childColumns = ["threadId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("threadId")],
)
data class ChatMessageEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val threadId: String,
    val role: String, // "user" | "assistant"
    val content: String,
    val imageUrl: String? = null, // hasil /v1/images/generations, kalau ada
    /** Lampiran (v0.4): Uri konten file di cache aplikasi, atau null. */
    val attachmentUri: String? = null,
    /** "image" | "video" | "file" — lihat Attachment.kt */
    val attachmentType: String? = null,
    val attachmentName: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM threads ORDER BY updatedAt DESC")
    fun threads(): Flow<List<ChatThreadEntity>>

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY createdAt ASC")
    fun messages(threadId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY createdAt ASC LIMIT :limit")
    suspend fun lastMessages(threadId: String, limit: Int): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertThread(thread: ChatThreadEntity)

    @Insert
    suspend fun insertMessage(message: ChatMessageEntity)

    @Update
    suspend fun updateThread(thread: ChatThreadEntity)

    @Query("UPDATE threads SET updatedAt = :now WHERE id = :threadId")
    suspend fun touchThread(threadId: String, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM threads WHERE id = :threadId")
    suspend fun deleteThread(threadId: String)

    // ---------- Grup ----------

    @Query("SELECT * FROM groups ORDER BY updatedAt DESC")
    fun groups(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups WHERE id = :groupId")
    suspend fun groupById(groupId: String): GroupEntity?

    @Query("SELECT * FROM group_messages WHERE groupId = :groupId ORDER BY createdAt ASC")
    fun groupMessages(groupId: String): Flow<List<GroupMessageEntity>>

    @Query("SELECT * FROM group_messages WHERE groupId = :groupId ORDER BY createdAt DESC LIMIT 1")
    suspend fun lastGroupMessage(groupId: String): GroupMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGroup(group: GroupEntity)

    @Insert
    suspend fun insertGroupMessage(message: GroupMessageEntity)

    @Update
    suspend fun updateGroup(group: GroupEntity)

    @Query("UPDATE groups SET updatedAt = :now WHERE id = :groupId")
    suspend fun touchGroup(groupId: String, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM groups WHERE id = :groupId")
    suspend fun deleteGroup(groupId: String)
}

@Database(
    entities = [ChatThreadEntity::class, ChatMessageEntity::class, GroupEntity::class, GroupMessageEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun get(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context, AppDatabase::class.java, "museapp.db")
                .fallbackToDestructiveMigration()
                .build().also { INSTANCE = it }
        }
    }
}
