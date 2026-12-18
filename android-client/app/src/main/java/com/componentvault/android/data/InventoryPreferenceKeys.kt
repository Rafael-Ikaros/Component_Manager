package com.componentvault.android.data

import android.content.SharedPreferences

internal object InventoryPreferenceKeys {
    const val PREFS_NAME = "component_vault_sync"
    const val DEVICE_ID = "device_id"
    const val SERVER_BASE_URL = "server_base_url"
    const val EXTERNAL_SERVER_BASE_URL = "external_server_base_url"
    const val API_TOKEN = "api_token"
    const val AUTO_SYNC_ENABLED = "auto_sync_enabled"
    const val LAST_SYNCED_AT = "last_synced_at"
    const val LAST_SYNC_MESSAGE = "last_sync_message"
    const val SYNC_CURSOR = "sync_cursor"
    const val BOUND_SERVER_ID = "bound_server_id"
    const val BOUND_ACCOUNT_ID = "bound_account_id"
    const val BOUND_INVENTORY_SCOPE = "bound_inventory_scope"
    const val AUTOMATIC_MERGE_POLICY_VERSION = "inventory_automatic_merge_policy_version"
    const val CURRENT_AUTOMATIC_MERGE_POLICY_VERSION = 1

    fun hasAcknowledgedAutomaticMerge(
        preferences: SharedPreferences,
        serverId: String,
        accountId: String,
        inventoryScope: String,
    ): Boolean =
        serverId.isNotBlank() && accountId.isNotBlank() &&
            preferences.getInt(AUTOMATIC_MERGE_POLICY_VERSION, 0) == CURRENT_AUTOMATIC_MERGE_POLICY_VERSION &&
            preferences.getString(BOUND_SERVER_ID, "") == serverId &&
            preferences.getString(BOUND_ACCOUNT_ID, "") == accountId &&
            preferences.getString(BOUND_INVENTORY_SCOPE, "") == inventoryScope
    const val INVENTORY_PROTOCOL_MIGRATED = "inventory_protocol_migrated_v1"
    const val SYNC_RUN_STATE = "sync_run_state"
    const val SYNC_RUN_PHASE = "sync_run_phase"
    const val SYNC_CONFIG_GENERATION = "sync_config_generation"
    const val SYNC_RUN_GENERATION = "sync_run_generation"
    const val SYNC_INVENTORY_CONFLICT = "sync_inventory_conflict"
    const val INVENTORY_SUCCESS_GENERATION = "inventory_success_generation"
    const val BOM_SUCCESS_GENERATION = "bom_success_generation"
    const val BOM_LAST_SYNCED_AT = "bom_last_synced_at"
    const val BOM_ACK_VERSIONS = "bom_ack_versions"
    // An existing binding from before warehouse scopes is private at generation zero.
    fun needsWarehouseReview(preferences: SharedPreferences, scope: String): Boolean {
        if (preferences.getString(BOUND_ACCOUNT_ID, "").isNullOrBlank()) return false
        val previous = preferences.getString(BOUND_INVENTORY_SCOPE, "").orEmpty()
        if (previous.isNotEmpty()) return scope != previous
        return scope.isNotEmpty() && scope != "${preferences.getString(BOUND_ACCOUNT_ID, "")}:0"
    }

    const val APP_LANGUAGE = "app_language"
}
