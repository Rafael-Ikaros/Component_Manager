package com.componentvault.android.data

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.componentvault.android.R
import com.componentvault.android.model.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Explicit one-way inventory transport; never runs a hidden reverse sync. */
internal class InventoryDirectionalTransfer(
    private val context: Context,
    private val database: InventoryDatabaseHelper,
    private val preferences: SharedPreferences,
    private val configurationLock: Any,
    private val configuration: () -> SyncConfiguration,
    private val callJson: (SyncConfiguration, String, String, JSONObject?, String?) -> JSONObject,
) {
    @Volatile private var connection: HttpURLConnection? = null
    fun cancel() { connection?.disconnect() }

    private fun endpoint(): Pair<ResolvedSyncEndpoint<JSONObject>, JSONObject> {
        val generation = preferences.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0)
        val endpoint = SyncEndpointResolver.resolve(configuration()) { settings, _ ->
            callJson(settings, "POST", "/auth/ping", null, null)
        }
        val identity = callJson(endpoint.configuration, "GET", "/auth/me", null, null)
        check(identity.optString("server_id").isNotBlank() && identity.optString("account_id").isNotBlank())
        val boundServer = preferences.getString(InventoryPreferenceKeys.BOUND_SERVER_ID, "").orEmpty()
        val boundAccount = preferences.getString(InventoryPreferenceKeys.BOUND_ACCOUNT_ID, "").orEmpty()
        check(boundServer.isBlank() && boundAccount.isBlank() ||
            boundServer == identity.getString("server_id") && boundAccount == identity.getString("account_id")) {
            context.getString(R.string.sync_account_mismatch)
        }
        synchronized(configurationLock) {
            check(preferences.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0) == generation)
            FilamentRfidDeliveryState.observe(preferences, identity, endpoint.probe)
        }
        return endpoint to identity
    }

    suspend fun prepare(direction: InventoryTransferDirection): InventoryTransferReview {
        val generation = preferences.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0)
        val (endpoint, identity) = endpoint()
        val local = database.readableDatabase.use(::localState)
        val target = if (direction == InventoryTransferDirection.Push) {
            callJson(endpoint.configuration, "GET", "/sync/inventory/state", null, identity.getString("account_id"))
        } else local
        check(preferences.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0) == generation)
        currentCoroutineContext().ensureActive()
        val counts = target.getJSONObject("counts")
        val scope = identity.optString("inventory_scope")
        val warehouseChanged = InventoryPreferenceKeys.needsWarehouseReview(preferences, scope)
        return InventoryTransferReview(direction, counts.keys().asSequence().associateWith { counts.getInt(it) },
            target.getString("revision"), local.getString("revision"), identity.getString("server_id"),
            identity.getString("account_id"), generation, scope, warehouseChanged,
            automaticMergeAcknowledged = InventoryPreferenceKeys.hasAcknowledgedAutomaticMerge(
                preferences, identity.getString("server_id"), identity.getString("account_id"), scope,
            ))
    }

    suspend fun execute(review: InventoryTransferReview, mode: InventoryTransferMode): OperationResult {
        val (endpoint, identity) = endpoint()
        check(identity.getString("server_id") == review.serverId && identity.getString("account_id") == review.accountId) {
            context.getString(R.string.sync_account_mismatch)
        }
        checkCurrent(review)
        check(identity.optString("inventory_scope") == review.inventoryScope) {
            context.getString(R.string.transfer_changed)
        }
        val pack = InventoryPackLocalOperations(context, database)
        val file = File.createTempFile("inventory-transfer-", ".pack", context.cacheDir)
        try {
            if (review.direction == InventoryTransferDirection.Push) {
                // Source snapshot and its queue versions are captured together.
                val queued = mutableListOf<Triple<String, String, String>>()
                synchronized(configurationLock) {
                    checkCurrent(review)
                    database.readableDatabase.use { db ->
                        db.beginTransaction()
                        try {
                            check(localState(db).getString("revision") == review.localRevision) { context.getString(R.string.transfer_changed) }
                            pack.export(Uri.fromFile(file), inventoryOnly = true, legacyRfidTransport = true)
                            db.rawQuery("SELECT entity_type,entity_id,entity_updated_at FROM sync_queue", null).use { cursor ->
                                while (cursor.moveToNext()) queued += Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2))
                            }
                            db.setTransactionSuccessful()
                        } finally { db.endTransaction() }
                    }
                }
                currentCoroutineContext().ensureActive()
                val response = JSONObject(exchange(endpoint.configuration,
                    "/sync/inventory/snapshot?mode=${mode.name.lowercase()}&expected_revision=${review.destinationRevision}",
                    review.accountId, file.readBytes()).toString(Charsets.UTF_8))
                currentCoroutineContext().ensureActive()
                checkCurrent(review)
                val localRfidBindings = InventoryDatabaseHelper(context).let { helper ->
                    try { FilamentRfidCompatibility.localBindings(helper.readableDatabase) }
                    finally { helper.close() }
                }
                FilamentRfidCompatibility.deliverBindings(localRfidBindings, endpoint.probe, review.inventoryScope, acknowledge = { accepted, attempted ->
                    synchronized(configurationLock) {
                        checkCurrent(review)
                        FilamentRfidDeliveryState.acknowledge(preferences, accepted, attempted)
                    }
                }) { payload ->
                    callJson(endpoint.configuration, "POST", "/sync/inventory/rfid-bindings", payload, review.accountId)
                }
                synchronized(configurationLock) {
                    checkCurrent(review)
                    database.writableDatabase.use { db ->
                        db.beginTransaction()
                        try {
                            val versions = response.optJSONObject("component_versions") ?: JSONObject()
                            val entityTables = mapOf("component" to "components", "stock_movement" to "stock_movements",
                                "storage_location" to "storage_locations", "inventory_group" to "inventory_groups",
                                "inventory_group_rule" to "inventory_group_rules", "component_group_assignment" to "component_group_assignments",
                                "filament" to "filament_inventory", "misc_item" to "misc_inventory", "typed_inventory_movement" to "typed_inventory_movements")
                            queued.forEach { (type, id, version) ->
                                val remoteVersion = response.optJSONObject("entity_versions")?.optJSONObject(entityTables[type].orEmpty())?.optString(id).orEmpty()
                                if (mode == InventoryTransferMode.Merge && (remoteVersion.isBlank() || !SyncProtocol.timestampsEqual(version, remoteVersion))) return@forEach
                                if (type == "component" && versions.has(id)) {
                                    db.execSQL("UPDATE components SET base_updated_at=? WHERE id=? AND updated_at=?",
                                        arrayOf(versions.getString(id), id, version))
                                }
                                db.delete("sync_queue", "entity_type=? AND entity_id=? AND entity_updated_at=?", arrayOf(type, id, version))
                            }
                            db.setTransactionSuccessful()
                        } finally { db.endTransaction() }
                    }
                }
            } else {
                val scopeQuery = if (review.inventoryScope.isBlank()) "" else
                    "?expected_scope=" + java.net.URLEncoder.encode(review.inventoryScope, "UTF-8")
                file.writeBytes(exchange(endpoint.configuration, "/sync/inventory/snapshot$scopeQuery", review.accountId))
                currentCoroutineContext().ensureActive()
                synchronized(configurationLock) {
                    checkCurrent(review)
                    database.writableDatabase.use { db ->
                        // Lock destination writes until the reviewed snapshot is applied.
                        check(localState(db).getString("revision") == review.localRevision) { context.getString(R.string.transfer_changed) }
                    }
                    pack.restore(Uri.fromFile(file), mode.name.lowercase(), inventoryOnly = true, expectedLocalRevision = review.localRevision)
                }
            }
            val message = context.getString(if (review.direction == InventoryTransferDirection.Push) R.string.transfer_push_complete else R.string.transfer_pull_complete)
            synchronized(configurationLock) {
                checkCurrent(review)
                if (preferences.getString(InventoryPreferenceKeys.BOUND_INVENTORY_SCOPE, "") != review.inventoryScope) {
                    preferences.edit().remove(InventoryPreferenceKeys.BOM_ACK_VERSIONS)
                        .remove(InventoryPreferenceKeys.BOM_SUCCESS_GENERATION).commit()
                }
                preferences.edit().putString(InventoryPreferenceKeys.BOUND_SERVER_ID, review.serverId)
                    .putString(InventoryPreferenceKeys.BOUND_ACCOUNT_ID, review.accountId)
                    .putString(InventoryPreferenceKeys.BOUND_INVENTORY_SCOPE, review.inventoryScope)
                    .putInt(InventoryPreferenceKeys.AUTOMATIC_MERGE_POLICY_VERSION,
                        InventoryPreferenceKeys.CURRENT_AUTOMATIC_MERGE_POLICY_VERSION)
                    .remove(InventoryPreferenceKeys.SYNC_CURSOR)
                    .putInt(InventoryPreferenceKeys.INVENTORY_SUCCESS_GENERATION, review.configurationGeneration)
                    .putInt(InventoryPreferenceKeys.SYNC_RUN_GENERATION, review.configurationGeneration)
                    .putString(InventoryPreferenceKeys.SYNC_RUN_PHASE, "")
                    .putString(InventoryPreferenceKeys.LAST_SYNCED_AT, utcNow())
                    .putString(InventoryPreferenceKeys.LAST_SYNC_MESSAGE, message)
                    .putString(InventoryPreferenceKeys.SYNC_RUN_STATE, if (review.direction == InventoryTransferDirection.Push) "PushComplete" else "PullComplete").commit()
            }
            return OperationResult(true, message)
        } finally { file.delete() }
    }

    private fun checkCurrent(review: InventoryTransferReview) {
        check(preferences.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0) == review.configurationGeneration) {
            context.getString(R.string.transfer_changed)
        }
    }

    private fun exchange(settings: SyncConfiguration, path: String, accountId: String, bytes: ByteArray? = null): ByteArray {
        val request = URL(settings.serverBaseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        connection = request
        request.connectTimeout = 15_000
        request.readTimeout = 120_000
        request.requestMethod = if (bytes == null) "GET" else "POST"
        request.setRequestProperty("Authorization", "Bearer ${settings.apiToken}")
        request.setRequestProperty("X-Component-Vault-Account-Id", accountId)
        try {
            if (bytes != null) {
                val boundary = "ComponentVaultInventoryTransfer"
                request.doOutput = true
                request.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                request.outputStream.use { out ->
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"inventory.pack\"\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray())
                    out.write(bytes)
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
            }
            val status = request.responseCode
            if (status !in 200..299) {
                if (status == 409) error(context.getString(R.string.transfer_changed))
                error(context.getString(R.string.transfer_http_error, status))
            }
            return request.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    check(output.size().toLong() + read <= 128L * 1024 * 1024) { context.getString(R.string.transfer_too_large) }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } finally { connection = null; request.disconnect() }
    }

    companion object {
        internal fun localState(db: SQLiteDatabase): JSONObject {
            val digest = MessageDigest.getInstance("SHA-256")
            val counts = JSONObject()
            val counted = setOf("components", "filament_inventory", "misc_inventory", "stock_movements", "typed_inventory_movements")
            val tables = listOf("components", "storage_locations", "component_allocations", "stock_movements",
                "inventory_groups", "inventory_group_rules", "component_group_assignments", "filament_inventory", "misc_inventory", "typed_inventory_movements", "sync_queue")
            tables.forEach { table ->
                digest.update(table.toByteArray())
                db.rawQuery("SELECT * FROM $table ORDER BY rowid", null).use { cursor ->
                    var active = 0
                    while (cursor.moveToNext()) {
                        val row = JSONObject()
                        cursor.columnNames.forEachIndexed { index, name -> row.put(name, if (cursor.isNull(index)) JSONObject.NULL else cursor.getString(index)) }
                        digest.update(row.toString().toByteArray())
                        val deleted = cursor.getColumnIndex("deleted")
                        if (deleted < 0 || cursor.getInt(deleted) == 0) active++
                    }
                    if (table in counted) counts.put(table, active)
                }
            }
            return JSONObject().put("revision", digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }).put("counts", counts)
        }
    }
}
