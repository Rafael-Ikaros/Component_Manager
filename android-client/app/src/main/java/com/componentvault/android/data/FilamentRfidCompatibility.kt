package com.componentvault.android.data

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject

/** Local aliases are the durable retry source, independently of the stock sync queue. */
internal object FilamentRfidCompatibility {
    const val FIELD = "rfid_tag_uids_json"
    fun supported(probe: JSONObject) = probe.optInt("filament_rfid_protocol", 0) == 1

    fun localBindings(db: SQLiteDatabase): Map<String, String> =
        db.rawQuery("SELECT id,$FIELD FROM filament_inventory WHERE deleted=0 AND $FIELD IS NOT NULL", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
        }

    fun preserveLocal(
        incoming: JSONObject,
        saved: String?,
        allowRemoteConflictOverride: Boolean = false,
    ): JSONObject {
        if (saved == null) return incoming
        val local = JSONArray(saved)
        val remote = incoming.optString(FIELD).takeUnless { it.isBlank() || it == "null" }?.let(::JSONArray)
        if (remote == null) incoming.put(FIELD, saved)
        else {
            val localTags = (0 until local.length()).map { local.getString(it).uppercase() }
            val remoteTags = (0 until remote.length()).map { remote.getString(it).uppercase() }
            if (localTags.size == 2 && !remoteTags.containsAll(localTags)) {
                if (localTags.containsAll(remoteTags)) {
                    incoming.put(FIELD, saved)
                } else if (!allowRemoteConflictOverride) {
                    error("RFID A/B 面绑定与服务端冲突，本地信息已保留。")
                }
            }
        }
        return incoming
    }

    /** Stock transport uses only legacy A-side SKU/note; aliases use the additive endpoint. */
    fun stripUpload(payload: JSONObject) {
        val rows = payload.optJSONArray("filament_inventory") ?: return
        repeat(rows.length()) { rows.getJSONObject(it).remove(FIELD) }
    }

    fun deliver(db: SQLiteDatabase, probe: JSONObject, scope: String,
                acknowledge: (Map<String, String>, Set<String>) -> Unit = { _, _ -> }, send: (JSONObject) -> JSONObject) {
        deliverBindings(localBindings(db), probe, scope, acknowledge, send)
    }

    fun deliverBindings(bindings: Map<String, String>, probe: JSONObject, scope: String,
                        acknowledge: (Map<String, String>, Set<String>) -> Unit = { _, _ -> }, send: (JSONObject) -> JSONObject) {
        if (!supported(probe)) return
        // Idempotent reconciliation also recovers after reinstall, server restore or downgrade.
        // A failed/missing acknowledgement never erases the local retry source.
        bindings.entries.chunked(200).forEach { batch ->
            val items = JSONArray()
            batch.forEach { (id, tags) -> items.put(JSONObject().put("id", id).put(FIELD, tags)) }
            val response = send(JSONObject().put("inventory_scope", scope).put("items", items))
            val accepted = checkNotNull(response.optJSONArray("accepted_ids")) { "RFID 绑定补传未获服务端确认，本地信息已保留。" }
            val ids = List(accepted.length()) { accepted.getString(it) }.toSet()
            check(ids.all { id -> batch.any { it.key == id } }) { "Invalid RFID delivery receipt" }
            acknowledge(batch.filter { it.key in ids }.associate { it.key to it.value }, batch.map { it.key }.toSet())
        }
    }
}
