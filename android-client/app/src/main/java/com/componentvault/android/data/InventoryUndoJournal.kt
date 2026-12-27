package com.componentvault.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject

/** Stores the latest undo receipt for each feature. The caller owns the mutation transaction. */
internal object InventoryUndoJournal {
    data class Receipt(val id: String, val summary: JSONObject)

    private fun createTable(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS inventory_undo (
               feature TEXT PRIMARY KEY, id TEXT NOT NULL, summary TEXT NOT NULL, payload TEXT NOT NULL
            )""",
        )
    }

    fun latest(db: SQLiteDatabase, feature: String): Receipt? {
        val exists = db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='inventory_undo'", null,
        ).use { it.moveToFirst() }
        if (!exists) return null
        return db.rawQuery("SELECT id, summary FROM inventory_undo WHERE feature = ?", arrayOf(feature)).use {
            if (it.moveToFirst()) Receipt(it.getString(0), JSONObject(it.getString(1))) else null
        }
    }

    fun record(db: SQLiteDatabase, feature: String, summary: JSONObject, payload: JSONObject) {
        check(db.inTransaction())
        createTable(db)
        check(db.insertWithOnConflict("inventory_undo", null, ContentValues().apply {
            put("feature", feature)
            put("id", randomId())
            put("summary", summary.toString())
            put("payload", payload.toString())
        }, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    fun <T> consume(
        db: SQLiteDatabase,
        feature: String,
        expectedId: String,
        conflictMessage: String,
        restore: (Receipt, JSONObject) -> T,
    ): T {
        check(db.inTransaction())
        val receipt = latest(db, feature)
        check(receipt != null && receipt.id == expectedId) { conflictMessage }
        val result = restore(receipt, readPayload(db, feature))
        check(db.delete("inventory_undo", "feature = ? AND id = ?", arrayOf(feature, expectedId)) == 1)
        return result
    }

    private fun readPayload(db: SQLiteDatabase, feature: String): JSONObject {
        // A full warehouse batch can exceed the size of a single Android CursorWindow row.
        val chunkSize = 64 * 1024
        val text = buildString {
            var offset = 1
            do {
                val chunk = db.rawQuery(
                    "SELECT substr(payload, ?, ?) FROM inventory_undo WHERE feature = ?",
                    arrayOf(offset.toString(), chunkSize.toString(), feature),
                ).use { check(it.moveToFirst()); it.getString(0) }
                append(chunk)
                offset += chunkSize
            } while (chunk.codePointCount(0, chunk.length) == chunkSize)
        }
        return JSONObject(text)
    }
}
