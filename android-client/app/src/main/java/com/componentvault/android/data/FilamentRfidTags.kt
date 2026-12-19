package com.componentvault.android.data

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import java.util.Locale

internal object FilamentRfidTags {
    fun normalize(uid: String): String = uid.trim().uppercase(Locale.ROOT).also {
        require(it.matches(Regex("(?:[0-9A-F]{2}){4,16}"))) { "Invalid RFID UID" }
    }

    fun read(json: String?, sku: String?, note: String?): Set<String> = buildSet {
        if (!json.isNullOrBlank()) {
            val values = JSONArray(json)
            require(values.length() <= 2) { "A spool supports two RFID tags" }
            repeat(values.length()) { add(normalize(values.getString(it))) }
        }
        sku?.takeIf { it.startsWith("RFID:", true) }?.substringAfter(':')
            ?.takeIf { it.isNotBlank() }?.let { add(it.uppercase(Locale.ROOT)) }
        Regex("RFID UID:\\s*([0-9A-Fa-f]+)", RegexOption.IGNORE_CASE).findAll(note.orEmpty())
            .forEach { add(it.groupValues[1].uppercase(Locale.ROOT)) }
    }

    fun ensureAvailable(db: SQLiteDatabase, tags: List<String>) {
        val normalized = tags.map(::normalize)
        require(normalized.size in 1..2 && normalized.distinct().size == normalized.size) { "RFID tags must be different" }
        db.rawQuery("SELECT rfid_tag_uids_json,sku,note FROM filament_inventory WHERE deleted=0", null).use { rows ->
            while (rows.moveToNext()) {
                check(read(rows.getString(0), rows.getString(1), rows.getString(2)).intersect(normalized.toSet()).isEmpty()) {
                    "RFID 标签已绑定到其他耗材 / RFID tag already belongs to another spool"
                }
            }
        }
    }
}
