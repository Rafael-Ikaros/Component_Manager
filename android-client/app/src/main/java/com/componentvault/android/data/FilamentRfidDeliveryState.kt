package com.componentvault.android.data

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Display receipts are scoped to the authenticated endpoint and configuration generation. */
internal object FilamentRfidDeliveryState {
    const val KEY = "filament_rfid_delivery_state"
    enum class Status { Unknown, LegacyServer, Pending, Confirmed }

    fun observe(preferences: SharedPreferences, identity: JSONObject, probe: JSONObject) {
        val generation = preferences.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0)
        val previous = read(preferences)
        val server = identity.optString("server_id")
        val account = identity.optString("account_id")
        val scope = identity.optString("inventory_scope")
        val supported = FilamentRfidCompatibility.supported(probe)
        val same = previous.optInt("generation", -1) == generation && previous.optString("server") == server &&
            previous.optString("account") == account && previous.optString("scope") == scope
        val receipts = if (same && supported) previous.optJSONObject("receipts") ?: JSONObject() else JSONObject()
        save(preferences, JSONObject().put("generation", generation).put("server", server).put("account", account)
            .put("scope", scope).put("supported", supported).put("receipts", receipts))
    }

    fun acknowledge(preferences: SharedPreferences, accepted: Map<String, String>, attempted: Set<String> = accepted.keys) {
        val state = read(preferences)
        if (!current(preferences, state) || !state.optBoolean("supported")) return
        val receipts = state.optJSONObject("receipts") ?: JSONObject()
        attempted.forEach(receipts::remove)
        accepted.forEach { (id, tags) -> receipts.put(id, canonical(tags)) }
        state.put("receipts", receipts)
        save(preferences, state)
    }

    fun status(preferences: SharedPreferences, id: String, tags: List<String>): Status {
        val state = read(preferences)
        if (!current(preferences, state)) return Status.Unknown
        if (!state.optBoolean("supported")) return Status.LegacyServer
        return if (state.optJSONObject("receipts")?.optString(id) == canonical(JSONArray(tags).toString()))
            Status.Confirmed else Status.Pending
    }

    private fun current(p: SharedPreferences, state: JSONObject): Boolean =
        state.optInt("generation", -1) == p.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0) &&
            state.optString("server").isNotBlank() && state.optString("account").isNotBlank() &&
            listOf("server" to InventoryPreferenceKeys.BOUND_SERVER_ID, "account" to InventoryPreferenceKeys.BOUND_ACCOUNT_ID,
                "scope" to InventoryPreferenceKeys.BOUND_INVENTORY_SCOPE).all { (field, key) ->
                p.getString(key, "").orEmpty().let { it.isBlank() || it == state.optString(field) }
            }

    private fun canonical(tags: String): String = JSONArray(tags).let { values ->
        JSONArray(List(values.length()) { values.getString(it).uppercase() }).toString()
    }
    private fun read(p: SharedPreferences) = runCatching { JSONObject(p.getString(KEY, "{}").orEmpty()) }.getOrDefault(JSONObject())
    private fun save(p: SharedPreferences, state: JSONObject) { check(p.edit().putString(KEY, state.toString()).commit()) }
}
