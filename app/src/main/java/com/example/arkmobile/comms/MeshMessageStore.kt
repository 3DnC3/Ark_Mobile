package com.example.arkmobile.comms

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Recent mesh text kept on the phone. The radio's own node database is separate. */
class MeshMessageStore(context: Context) : SQLiteOpenHelper(context, "ark_comms.db", null, 1) {

    fun insert(message: MeshMessage): Long = synchronized(this) {
        val values = ContentValues().apply {
            put("packet_id", message.packetId)
            put("conversation_id", message.conversationId)
            put("from_node", message.fromNode)
            put("to_node", message.toNode)
            put("sender_long_name", message.senderLongName)
            put("sender_short_name", message.senderShortName)
            put("body", message.body)
            put("sent_at", message.sentAt)
            put("outgoing", if (message.outgoing) 1 else 0)
            put("status", message.status)
        }
        val id = writableDatabase.insert("messages", null, values)
        writableDatabase.execSQL(
            "DELETE FROM messages WHERE local_id NOT IN (" +
                "SELECT local_id FROM messages ORDER BY local_id DESC LIMIT $MAX_ROWS)",
        )
        id
    }

    fun updateStatus(localId: Long, status: String) = synchronized(this) {
        val values = ContentValues().apply { put("status", status) }
        writableDatabase.update("messages", values, "local_id = ?", arrayOf(localId.toString()))
    }

    fun hasPacket(packetId: Int, fromNode: Int): Boolean = synchronized(this) {
        if (packetId == 0) return false
        readableDatabase.rawQuery(
            "SELECT local_id FROM messages WHERE packet_id = ? AND from_node = ? LIMIT 1",
            arrayOf(packetId.toString(), fromNode.toString()),
        ).use { it.moveToFirst() }
    }

    fun messages(conversationId: String): List<MeshMessage> = synchronized(this) {
        readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE conversation_id = ? ORDER BY sent_at ASC, local_id ASC",
            arrayOf(conversationId),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.readMessage())
            }
        }
    }

    fun latestPerConversation(): Map<String, MeshMessage> = synchronized(this) {
        readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE local_id IN (" +
                "SELECT MAX(local_id) FROM messages GROUP BY conversation_id)",
            emptyArray(),
        ).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    val message = cursor.readMessage()
                    put(message.conversationId, message)
                }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE messages (
                local_id INTEGER PRIMARY KEY AUTOINCREMENT,
                packet_id INTEGER NOT NULL,
                conversation_id TEXT NOT NULL,
                from_node INTEGER NOT NULL,
                to_node INTEGER NOT NULL,
                sender_long_name TEXT NOT NULL,
                sender_short_name TEXT NOT NULL,
                body TEXT NOT NULL,
                sent_at INTEGER NOT NULL,
                outgoing INTEGER NOT NULL,
                status TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_msg_conv ON messages(conversation_id, sent_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun android.database.Cursor.readMessage(): MeshMessage {
        return MeshMessage(
            localId = getLong(getColumnIndexOrThrow("local_id")),
            packetId = getInt(getColumnIndexOrThrow("packet_id")),
            conversationId = getString(getColumnIndexOrThrow("conversation_id")),
            fromNode = getInt(getColumnIndexOrThrow("from_node")),
            toNode = getInt(getColumnIndexOrThrow("to_node")),
            senderLongName = getString(getColumnIndexOrThrow("sender_long_name")),
            senderShortName = getString(getColumnIndexOrThrow("sender_short_name")),
            body = getString(getColumnIndexOrThrow("body")),
            sentAt = getLong(getColumnIndexOrThrow("sent_at")),
            outgoing = getInt(getColumnIndexOrThrow("outgoing")) == 1,
            status = getString(getColumnIndexOrThrow("status")),
        )
    }

    private companion object {
        const val MAX_ROWS = 400
    }
}
