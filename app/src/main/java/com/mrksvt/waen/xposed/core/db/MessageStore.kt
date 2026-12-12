package com.mrksvt.waen.xposed.core.db

import android.annotation.SuppressLint
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.text.TextUtils
import androidx.core.database.sqlite.transaction
import com.mrksvt.waen.xposed.utils.Utils
import de.robv.android.xposed.XposedBridge
import java.io.File
import java.util.stream.Collectors

class MessageStore private constructor() {

    private var sqLiteDatabase: SQLiteDatabase? = null

    /**
     * Lazily opened read-write msgstore connection used exclusively by deleted-message restore.
     * Kept separate from [sqLiteDatabase] so the read-only/default usage of getInstance() is not
     * perturbed.
     */
    private var writableDatabase: SQLiteDatabase? = null

    init {
        val dbFile = File(Utils.application.filesDir.parentFile, "/databases/msgstore.db")
        if (dbFile.exists()) {
            sqLiteDatabase = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            )
        }
    }

    companion object {
        @Volatile
        private var mInstance: MessageStore? = null

        // Bounded LRU cache for rowId -> original key_id (immutable mapping).
        // Avoids a message_add_on rawQuery per conversation item bind.
        private const val ORIGINAL_KEY_CACHE_SIZE = 2048
        private val originalKeyCache =
            java.util.Collections.synchronizedMap(
                object : java.util.LinkedHashMap<Long, String>(64, 0.75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>) =
                        size > ORIGINAL_KEY_CACHE_SIZE
                }
            )

        @JvmStatic
        fun getInstance(): MessageStore {
            return mInstance?.takeIf { it.sqLiteDatabase?.isOpen == true }
                ?: synchronized(this) {
                    mInstance?.takeIf { it.sqLiteDatabase?.isOpen == true }
                        ?: MessageStore().also { mInstance = it }
                }
        }
    }

    fun getMessageById(id: Long): String {
        val db = sqLiteDatabase ?: return ""
        var message = ""
        try {
            val columns = arrayOf("c0content")
            val selection = "docid=?"
            val selectionArgs = arrayOf(id.toString())

            db.query("message_ftsv2_content", columns, selection, selectionArgs, null, null, null)
                .use { cursor ->
                    if (cursor.moveToFirst()) {
                        message = cursor.getString(cursor.getColumnIndexOrThrow("c0content"))
                    }
                }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
        return message
    }

    fun getCurrentMessageByKey(message_key: String): String {
        val db = sqLiteDatabase ?: return ""
        val columns = arrayOf("text_data")
        val selection = "key_id=?"
        val selectionArgs = arrayOf(message_key)
        try {
            db.query("message", columns, selection, selectionArgs, null, null, null).use { cursor ->
                if (cursor.moveToFirst()) {
                    return cursor.getString(0)
                }
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
        return ""
    }

    fun getIdfromKey(message_key: String): Long {
        val db = sqLiteDatabase ?: return -1
        val columns = arrayOf("_id")
        val selection = "key_id=?"
        val selectionArgs = arrayOf(message_key)
        try {
            db.query("message", columns, selection, selectionArgs, null, null, null).use { cursor ->
                if (cursor.moveToFirst()) {
                    return cursor.getLong(0)
                }
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
        return -1
    }

    fun getMediaFromID(id: Long): String? {
        val db = sqLiteDatabase ?: return null
        val columns = arrayOf("file_path")
        val selection = "message_row_id=?"
        val selectionArgs = arrayOf(id.toString())
        try {
            db.query("message_media", columns, selection, selectionArgs, null, null, null)
                .use { cursor ->
                    if (cursor.moveToFirst()) {
                        return cursor.getString(0)
                    }
                }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
        return null
    }

    /**
     * Resolves the local file of a status from WhatsApp's status.db.
     * 2.26.49+ keeps status media linked there while the FMessage carries no File.
     */
    fun getStatusMediaFile(messageKey: String): File? {
        val dbFile = File(Utils.application.filesDir.parentFile, "/databases/status.db")
        if (!dbFile.exists()) return null
        return try {
            SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                .use { db ->
                    var rowId = -1L
                    db.query("status", arrayOf("row_id"), "uuid=?", arrayOf(messageKey), null, null, null)
                        .use { c -> if (c.moveToFirst()) rowId = c.getLong(0) }
                    if (rowId < 0) return null
                    var path: String? = null
                    db.rawQuery(
                        "SELECT mc.file_path FROM status_media_link sml " +
                                "JOIN media_content mc ON sml.media_content_row_id = mc.row_id " +
                                "WHERE sml.status_row_id = ? LIMIT 1",
                        arrayOf(rowId.toString())
                    ).use { c -> if (c.moveToFirst() && !c.isNull(0)) path = c.getString(0) }
                    if (path.isNullOrEmpty()) {
                        db.rawQuery(
                            "SELECT st.thumbnail_path FROM status_thumbnail st " +
                                    "JOIN media_content mc ON st.media_content_row_id = mc.row_id " +
                                    "WHERE st.status_row_id = ? AND mc.file_path IS NOT NULL LIMIT 1",
                            arrayOf(rowId.toString())
                        ).use { c ->
                            if (c.moveToFirst() && !c.isNull(0)) path = c.getString(0)
                        }
                    }
                    path?.let { resolveMediaPath(it) }?.takeIf { it.isFile && it.length() > 0 }
                }
        } catch (e: Exception) {
            XposedBridge.log(e)
            null
        }
    }

    private fun resolveMediaPath(path: String): File? {
        val app = Utils.application
        val appName = app.applicationInfo.loadLabel(app.packageManager).toString()
        val candidates = ArrayList<File>()
        if (path.startsWith("/")) candidates.add(File(path))
        app.externalMediaDirs.firstOrNull()?.let { candidates.add(File(it, "$appName/$path")) }
        return candidates.firstOrNull { it.exists() && it.isFile }
    }

    fun getCurrentMessageByID(row_id: Long): String {
        val db = sqLiteDatabase ?: return ""
        val columns = arrayOf("text_data")
        val selection = "_id=?"
        val selectionArgs = arrayOf(row_id.toString())
        try {
            db.query("message", columns, selection, selectionArgs, null, null, null).use { cursor ->
                if (cursor.moveToFirst()) {
                    return cursor.getString(0)
                }
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
        return ""
    }

    fun getOriginalMessageKey(id: Long): String {
        originalKeyCache[id]?.let { return it }
        val db = sqLiteDatabase ?: return ""
        var message = ""
        val sql =
            "SELECT parent_message_row_id, key_id FROM message_add_on WHERE parent_message_row_id=\"$id\""
        try {
            db.rawQuery(sql, null).use { cursor ->
                if (cursor.moveToFirst()) {
                    message = cursor.getString(1)
                }
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
        // rowId -> key_id mapping is immutable; cache to avoid a rawQuery per
        // conversation item bind (getView hot path)
        if (message.isNotEmpty()) {
            synchronized(originalKeyCache) {
                originalKeyCache[id] = message
            }
        }
        return message
    }

    fun getAudioListByMessageList(messageList: List<String>?): List<String> {
        val db = sqLiteDatabase
        if (db == null || messageList.isNullOrEmpty()) {
            return ArrayList()
        }

        val list = ArrayList<String>()
        val placeholders = messageList.stream().map { "?" }.collect(Collectors.joining(","))
        val sql = "SELECT message_type FROM message WHERE key_id IN ($placeholders)"
        try {
            db.rawQuery(sql, messageList.toTypedArray()).use { cursor ->
                if (cursor.moveToFirst()) {
                    do {
                        if (cursor.getInt(0) == 2) {
                            list.add(cursor.getString(0))
                        }
                    } while (cursor.moveToNext())
                }
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }

        return list
    }

    @Synchronized
    fun executeSQL(sql: String) {
        try {
            sqLiteDatabase?.execSQL(sql)
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
    }

    fun storeMessageRead(messageId: String) {
        val db = sqLiteDatabase ?: return
        XposedBridge.log("storeMessageRead: $messageId")
        try {
            db.execSQL("UPDATE message SET status = 1 WHERE key_id = \"$messageId\"")
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
    }

    fun isReadMessageStatus(messageId: String): Boolean {
        val db = sqLiteDatabase ?: return false
        var result = false
        var cursor: Cursor? = null
        try {
            val columns = arrayOf("status")
            val selection = "key_id=?"
            val selectionArgs = arrayOf(messageId)

            cursor = db.query("message", columns, selection, selectionArgs, null, null, null)
            if (cursor.moveToFirst()) {
                result = cursor.getInt(cursor.getColumnIndexOrThrow("status")) == 1
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        } finally {
            cursor?.close()
        }
        return result
    }

    /**
     * Separate read-write connection, only meant for restoring deleted messages. The default
     * connection is left untouched so the other features keep their existing behaviour.
     */
    @Synchronized
    fun getWritableDatabase(): SQLiteDatabase? {
        writableDatabase?.takeIf { it.isOpen }?.let { return it }
        val dbFile = File(Utils.application.filesDir.parentFile, "/databases/msgstore.db")
        if (!dbFile.exists()) return null
        return try {
            SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
                .also { writableDatabase = it }
        } catch (e: Exception) {
            XposedBridge.log(e)
            null
        }
    }

    fun getDatabase(): SQLiteDatabase? {
        return sqLiteDatabase
    }

    // --- restore helpers (WP-03, FR-13) ---

    /**
     * Opens a fresh read-write connection to msgstore.db, separate from the
     * shared [sqLiteDatabase] instance. Caller is responsible for closing it.
     * Used by the deleted-backup restore path so a restore failure cannot
     * poison the long-lived read-only default connection.
     */
    fun openRestoreConnection(): SQLiteDatabase? {
        return try {
            val dbFile = File(Utils.application.filesDir.parentFile, "/databases/msgstore.db")
            if (!dbFile.exists()) return null
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            )
        } catch (e: Exception) {
            XposedBridge.log(e)
            null
        }
    }

    /** True when a message row with this key_id already exists in msgstore. */
    fun isMessageKeyPresent(keyId: String, db: SQLiteDatabase? = sqLiteDatabase): Boolean {
        val target = db ?: return false
        if (keyId.isEmpty()) return false
        return try {
            target.query(
                "message",
                arrayOf("_id"),
                "key_id=?",
                arrayOf(keyId),
                null,
                null,
                null,
                "1"
            ).use { cursor -> cursor.moveToFirst() }
        } catch (e: Exception) {
            XposedBridge.log(e)
            false
        }
    }

    /**
     * Looks up the message row id for a key_id. Returns -1 when absent.
     */
    fun getMessageRowIdByKey(keyId: String, db: SQLiteDatabase? = sqLiteDatabase): Long {
        val target = db ?: return -1
        if (keyId.isEmpty()) return -1
        return try {
            target.query(
                "message",
                arrayOf("_id"),
                "key_id=?",
                arrayOf(keyId),
                null,
                null,
                null,
                "1"
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else -1L }
        } catch (e: Exception) {
            XposedBridge.log(e)
            -1L
        }
    }

    @SuppressLint("Recycle")
    @Synchronized
    fun getReceiptsByRowId(rowId: Long): List<ReceiptInfo> {
        val db = getDatabase() ?: return emptyList()
        val receipts = ArrayList<ReceiptInfo>()
        try {
            db.rawQuery(
                "SELECT receipt_timestamp, read_timestamp, played_timestamp " +
                        "FROM receipt_user WHERE message_row_id=?",
                arrayOf(rowId.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    receipts += ReceiptInfo(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2))
                }
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
        return receipts
    }

    data class ReceiptInfo(val delivered: Long, val read: Long, val played: Long)

    @SuppressLint("Recycle")
    @Synchronized
    fun getFirstMessageInfosByChatRawJid(rawJid: String, limit: Int): List<MessageInfo> {
        val db = getDatabase()
        if (db == null || TextUtils.isEmpty(rawJid)) {
            return emptyList()
        }

        val sql = """
            WITH resolved(jid_row_id) AS (
                SELECT _id FROM jid WHERE raw_string=?
                UNION
                SELECT jm.jid_row_id FROM jid_map jm
                INNER JOIN jid j ON j._id = jm.lid_row_id
                WHERE j.raw_string=?
                UNION
                SELECT jm.lid_row_id FROM jid_map jm
                INNER JOIN jid j ON j._id = jm.jid_row_id
                WHERE j.raw_string=?
            ), chat_target AS (
                SELECT _id FROM chat WHERE jid_row_id IN (SELECT jid_row_id FROM resolved)
            )
            SELECT m._id, m.sort_id, m.chat_row_id
            FROM message m
            INNER JOIN chat_target c ON c._id = m.chat_row_id
            ORDER BY m.sort_id ASC, m._id ASC
            LIMIT ?
        """.trimIndent()

        val result = ArrayList<MessageInfo>()
        try {
            db.rawQuery(sql, arrayOf(rawJid, rawJid, rawJid, limit.toString())).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(MessageInfo(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2)))
                }
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }
        return result
    }

    fun deleteStatusByMessageKey(messageKey: String?, callback: ((Boolean) -> Unit)? = null) {
        Utils.databaseExecutor.execute {
            val result = deleteStatusByMessageKeySync(messageKey)
            callback?.invoke(result)
        }
    }

    @Synchronized
    private fun deleteStatusByMessageKeySync(messageKey: String?): Boolean {
        if (messageKey.isNullOrEmpty()) {
            return false
        }
        val dbFile = File(Utils.application.filesDir.parentFile, "/databases/status.db")
        val statusDbInstance: SQLiteDatabase? = if (dbFile.exists()) {
            try {
                SQLiteDatabase.openDatabase(
                    dbFile.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READWRITE
                )
            } catch (e: Exception) {
                XposedBridge.log(e)
                null
            }
        } else {
            null
        }

        if (statusDbInstance != null && statusDbInstance.isOpen) {
            try {
                var statusRowId: Long? = null
                var mediaFilePath: String? = null

                try {
                    statusDbInstance.query(
                        "status",
                        arrayOf("row_id"),
                        "uuid=?",
                        arrayOf(messageKey),
                        null,
                        null,
                        null
                    ).use { cursor ->
                        if (cursor.moveToFirst()) {
                            statusRowId = cursor.getLong(0)
                        }
                    }
                } catch (e: Exception) {
                    XposedBridge.log(e)
                }

                if (statusRowId != null) {
                    try {
                        statusDbInstance.rawQuery(
                            "SELECT st.thumbnail_path, mc.file_path " +
                                    "FROM status_thumbnail st " +
                                    "LEFT JOIN media_content mc ON st.media_content_row_id = mc.row_id " +
                                    "WHERE st.status_row_id = ? LIMIT 1",
                            arrayOf(statusRowId.toString())
                        ).use { cursor ->
                            if (cursor.moveToFirst()) {
                                val thumbPath = if (cursor.isNull(0)) null else cursor.getString(0)
                                val mcPath = if (cursor.isNull(1)) null else cursor.getString(1)
                                mediaFilePath = when {
                                    !thumbPath.isNullOrEmpty() -> thumbPath
                                    !mcPath.isNullOrEmpty() -> mcPath
                                    else -> null
                                }
                            }
                        }
                    } catch (e: Exception) {
                        XposedBridge.log(e)
                    }

                    if (mediaFilePath.isNullOrEmpty()) {
                        try {
                            statusDbInstance.rawQuery(
                                "SELECT mc.file_path " +
                                        "FROM status_media_link sml " +
                                        "JOIN media_content mc ON sml.media_content_row_id = mc.row_id " +
                                        "WHERE sml.status_row_id = ? LIMIT 1",
                                arrayOf(statusRowId.toString())
                            ).use { cursor ->
                                if (cursor.moveToFirst()) {
                                    mediaFilePath = if (cursor.isNull(0)) null else cursor.getString(0)
                                }
                            }
                        } catch (e: Exception) {
                            XposedBridge.log(e)
                        }
                    }

                    var deleted = false
                    try {
                        statusDbInstance.beginTransaction()
                        try {
                            deleted = statusDbInstance.delete("status", "row_id=?", arrayOf(statusRowId.toString())) > 0
                            if (deleted) {
                                statusDbInstance.setTransactionSuccessful()
                            }
                        } finally {
                            statusDbInstance.endTransaction()
                        }
                    } catch (e: Exception) {
                        XposedBridge.log(e)
                    }

                    if (deleted) {
                        deleteStatusMediaFile(mediaFilePath)
                        return true
                    }
                }
            } finally {
                try {
                    statusDbInstance.close()
                } catch (e: Exception) {
                    XposedBridge.log(e)
                }
            }
        }

        val db = sqLiteDatabase ?: return false

        var messageRowId: Long? = null
        var senderJidRowId: Long? = null
        var chatRowId: Long? = null
        var mediaFilePath: String? = null
        var deleted = false

        db.transaction {
            try {
                try {
                    rawQuery(
                        "SELECT _id, sender_jid_row_id, chat_row_id " +
                                "FROM message " +
                                "WHERE key_id=? AND from_me=0 " +
                                "ORDER BY _id DESC LIMIT 1",
                        arrayOf(messageKey)
                    ).use { cursor ->
                        if (cursor.moveToFirst()) {
                            messageRowId = if (cursor.isNull(0)) null else cursor.getLong(0)
                            senderJidRowId = if (cursor.isNull(1)) null else cursor.getLong(1)
                            chatRowId = if (cursor.isNull(2)) null else cursor.getLong(2)
                        }
                    }
                } catch (e: Exception) {
                    XposedBridge.log(e)
                }

                if (messageRowId == null || senderJidRowId == null || chatRowId == null) {
                    return false
                }

                try {
                    rawQuery(
                        "SELECT file_path FROM message_media WHERE message_row_id=? LIMIT 1",
                        arrayOf(messageRowId.toString())
                    ).use { mediaCursor ->
                        if (mediaCursor.moveToFirst()) {
                            mediaFilePath = mediaCursor.getString(0)
                        }
                    }
                } catch (e: Exception) {
                    XposedBridge.log(e)
                }

                deleted = delete("message", "_id=?", arrayOf(messageRowId.toString())) > 0
                if (!deleted) {
                    return false
                }

                refreshStatusRow(senderJidRowId!!, chatRowId!!)
            } catch (e: Exception) {
                XposedBridge.log(e)
                deleted = false
            } finally {
            }
        }

        if (deleted) {
            deleteStatusMediaFile(mediaFilePath)
        }

        return deleted
    }

    private fun refreshStatusRow(senderJidRowId: Long, chatRowId: Long) {
        val db = sqLiteDatabase ?: return
        var latestMessageId: Long = -1
        var latestTimestamp: Long = 0
        var totalCount = 0
        var unseenCount = 0
        var firstUnreadMessageId: Long? = null

        try {
            db.rawQuery(
                "SELECT _id, timestamp, status " +
                        "FROM message " +
                        "WHERE sender_jid_row_id=? AND chat_row_id=? " +
                        "ORDER BY timestamp DESC, _id DESC",
                arrayOf(senderJidRowId.toString(), chatRowId.toString())
            ).use { cursor ->
                var first = true
                while (cursor.moveToNext()) {
                    val rowId = cursor.getLong(0)
                    val ts = cursor.getLong(1)
                    val status = cursor.getInt(2)

                    if (first) {
                        latestMessageId = rowId
                        latestTimestamp = ts
                        first = false
                    }

                    totalCount++
                    if (status == 0) {
                        unseenCount++
                        firstUnreadMessageId = rowId
                    }
                }
            }
        } catch (e: Exception) {
            XposedBridge.log(e)
        }

        if (totalCount == 0) {
            db.delete("status", "jid_row_id=?", arrayOf(senderJidRowId.toString()))
            return
        }

        db.execSQL(
            "UPDATE status " +
                    "SET message_table_id=?, " +
                    "timestamp=?, " +
                    "total_count=?, " +
                    "unseen_count=?, " +
                    "unseen_count_close_friends=CASE " +
                    "WHEN unseen_count_close_friends IS NULL THEN NULL " +
                    "WHEN unseen_count_close_friends > ? THEN ? " +
                    "ELSE unseen_count_close_friends END, " +
                    "first_unread_message_table_id=? " +
                    "WHERE jid_row_id=?",
            arrayOf<Any?>(
                latestMessageId,
                latestTimestamp,
                totalCount,
                unseenCount,
                unseenCount,
                unseenCount,
                firstUnreadMessageId,
                senderJidRowId
            )
        )

        db.execSQL(
            "UPDATE status " +
                    "SET last_read_message_table_id = CASE " +
                    "WHEN last_read_message_table_id IN (" +
                    "SELECT _id FROM message WHERE sender_jid_row_id=? AND chat_row_id=?" +
                    ") THEN last_read_message_table_id ELSE NULL END, " +
                    "last_read_receipt_sent_message_table_id = CASE " +
                    "WHEN last_read_receipt_sent_message_table_id IN (" +
                    "SELECT _id FROM message WHERE sender_jid_row_id=? AND chat_row_id=?" +
                    ") THEN last_read_receipt_sent_message_table_id ELSE NULL END, " +
                    "autodownload_limit_message_table_id = CASE " +
                    "WHEN autodownload_limit_message_table_id IN (" +
                    "SELECT _id FROM message WHERE sender_jid_row_id=? AND chat_row_id=?" +
                    ") THEN autodownload_limit_message_table_id ELSE NULL END " +
                    "WHERE jid_row_id=?",
            arrayOf<Any>(
                senderJidRowId, chatRowId,
                senderJidRowId, chatRowId,
                senderJidRowId, chatRowId,
                senderJidRowId
            )
        )
    }

    private fun deleteStatusMediaFile(relativePath: String?) {
        if (relativePath.isNullOrEmpty()) {
            return
        }

        val candidates = ArrayList<File>()
        val app = Utils.application
        val appName = app.applicationInfo.loadLabel(app.packageManager).toString()
        val mediaDirs = app.externalMediaDirs

        if (relativePath.startsWith("/")) {
            candidates.add(File(relativePath))
        }

        if (mediaDirs.isNotEmpty()) {
            candidates.add(File(mediaDirs[0], "$appName/$relativePath"))
        }

        for (candidate in candidates) {
            try {
                if (candidate.exists() && candidate.isFile && candidate.delete()) {
                    break
                }
            } catch (ignored: Throwable) {
            }
        }
    }

    data class MessageInfo(val rowId: Long, val sortId: Long, val chatRowId: Long)
}