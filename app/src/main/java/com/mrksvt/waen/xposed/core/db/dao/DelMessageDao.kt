package com.mrksvt.waen.xposed.core.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.mrksvt.waen.xposed.core.db.entity.DelMessage
import com.mrksvt.waen.xposed.core.db.entity.DeletedMessageBackupEntity

@Dao
interface DelMessageDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertMessage(message: DelMessage)

    @Query("SELECT timestamp FROM delmessages WHERE jid = :jid AND msgid = :msgid LIMIT 1")
    fun getTimestampByJidAndMsgId(jid: String, msgid: String): Long?

    @Query("SELECT timestamp FROM delmessages WHERE msgid = :msgid LIMIT 1")
    fun getTimestampByMessageId(msgid: String): Long?

    @Query(
        "SELECT msgid FROM delmessages " +
                "WHERE chat_lid = :chatLid OR chat_phone = :chatPhone OR jid IN (:jids)"
    )
    fun getMessagesByChat(chatLid: String?, chatPhone: String?, jids: List<String>): List<String>

    @Query(
        "UPDATE OR IGNORE delmessages " +
                "SET jid = COALESCE(:chatLid, chat_lid, :chatPhone, jid), " +
                "chat_lid = COALESCE(:chatLid, chat_lid), " +
                "chat_phone = COALESCE(:chatPhone, chat_phone) " +
                "WHERE chat_lid = :chatLid OR chat_phone = :chatPhone OR jid IN (:jids)"
    )
    fun updateChatJids(chatLid: String?, chatPhone: String?, jids: List<String>)

    @Query("SELECT * FROM delmessages")
    fun getAllMessages(): List<DelMessage>

    @Query("SELECT * FROM delmessages WHERE _id > :lastId ORDER BY _id LIMIT :limit")
    fun getMessagesAfter(lastId: Long, limit: Int): List<DelMessage>

    @Query("SELECT * FROM delmessages WHERE jid = :jid")
    fun getFullMessagesByJid(jid: String): List<DelMessage>

    @Query("DELETE FROM delmessages WHERE jid = :jid")
    fun deleteByJid(jid: String)

    @Query("DELETE FROM delmessages")
    fun deleteAll()

    // --- backup entity queries ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertDeletedMessageBackup(backup: DeletedMessageBackupEntity)

    @Query("SELECT * FROM deleted_message_backup WHERE _id = :backupId LIMIT 1")
    fun getBackupById(backupId: Long): DeletedMessageBackupEntity?

    @Query(
        "UPDATE deleted_message_backup SET restore_status = :status, restore_error = :error, " +
            "restored_at = :restoredAt WHERE _id = :backupId"
    )
    fun updateRestoreState(backupId: Long, status: String, error: String?, restoredAt: Long)

    @Query("DELETE FROM deleted_message_backup WHERE _id = :backupId")
    fun deleteBackupById(backupId: Long): Int

    @Query("DELETE FROM deleted_message_backup WHERE _id IN (:backupIds)")
    fun deleteBackupsByIds(backupIds: LongArray): Int

    @Query(
        "DELETE FROM deleted_message_backup " +
            "WHERE chat_raw_string IN (:chatKeys) OR chat_phone_raw_string IN (:chatKeys)"
    )
    fun deleteBackupsByChatKeys(chatKeys: List<String>): Int

    @RawQuery(observedEntities = [DeletedMessageBackupEntity::class])
    fun listDeletedMessageBackups(query: SupportSQLiteQuery): List<DeletedMessageBackupEntity>

    @Query("DELETE FROM deleted_message_backup")
    fun deleteAllDeletedMessageBackups(): Int

    @Query("SELECT COUNT(*) FROM deleted_message_backup")
    fun countDeletedMessageBackups(): Int

    @Query("SELECT * FROM deleted_message_backup WHERE restore_status = :status ORDER BY deleted_at DESC")
    fun listBackupsByStatus(status: String): List<DeletedMessageBackupEntity>
}
