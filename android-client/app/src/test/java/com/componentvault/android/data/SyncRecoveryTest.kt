package com.componentvault.android.data

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.data.bom.BomParseResult
import com.componentvault.android.data.bom.BomPreset
import com.componentvault.android.data.bom.BomPresetStore
import com.componentvault.android.data.bom.BomSheet
import com.componentvault.android.model.InventoryConflictMovementEdit
import com.componentvault.android.model.SyncConfiguration
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SyncRecoveryTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences("component_vault_sync", Context.MODE_PRIVATE)
    private val inventoryTime = "2026-10-22T02:00:00Z"

    @Test fun inventorySuccessSurvivesBomFailureAndConfigurationChangeHidesOldSuccess(): Unit = runBlocking {
        withServer(cancelBom = false) { service, settings, _, _ ->
            val result = service.runSync { settings }
            assertFalse(result.isSuccess)
            assertEquals("Partial", preferences.getString(InventoryPreferenceKeys.SYNC_RUN_STATE, ""))
            assertEquals(inventoryTime, preferences.getString(InventoryPreferenceKeys.LAST_SYNCED_AT, ""))
            assertEquals("", preferences.getString(InventoryPreferenceKeys.BOM_LAST_SYNCED_AT, ""))
            val repository = InventoryRepository(context)
            assertEquals(inventoryTime, repository.loadSyncConfiguration().lastSyncedAt)
            repository.saveSyncConfiguration("http://different-server", "different-key", false)
            val changed = repository.loadSyncConfiguration()
            assertEquals("", changed.syncState)
            assertTrue(changed.lastSyncedAt != inventoryTime)
            assertEquals(inventoryTime, preferences.getString(InventoryPreferenceKeys.LAST_SYNCED_AT, ""))
        }
    }

    @Test fun cancelDuringBomKeepsInventorySuccessAndRecordsCancelledPhase(): Unit = runBlocking {
        withServer(cancelBom = true) { service, settings, bomStarted, releaseBom ->
            val run = async(Dispatchers.IO) { service.runSync { settings } }
            bomStarted.get(10, TimeUnit.SECONDS)
            assertEquals(inventoryTime, preferences.getString(InventoryPreferenceKeys.LAST_SYNCED_AT, ""))
            run.cancel()
            releaseBom.complete(Unit)
            service.cancelActiveRequests()
            run.join()
            assertTrue(run.isCancelled)
            assertEquals("Cancelled", preferences.getString(InventoryPreferenceKeys.SYNC_RUN_STATE, ""))
            assertEquals("BOM", preferences.getString(InventoryPreferenceKeys.SYNC_RUN_PHASE, ""))
            assertEquals(inventoryTime, preferences.getString(InventoryPreferenceKeys.LAST_SYNCED_AT, ""))
            assertEquals("", preferences.getString(InventoryPreferenceKeys.BOM_LAST_SYNCED_AT, ""))
        }
    }

    @Test fun bomEditDuringExchangeKeepsWholeRunPartialUntilNextSync(): Unit = runBlocking {
        val file = File(context.filesDir, "bom-presets.json")
        val store = BomPresetStore(file)
        val sheet = BomSheet("BOM", 0)
        val preset = BomPreset("preset", "Board", BomParseResult("Board", 1, listOf(sheet), sheet, emptyList(), "source"))
        var confirmedSnapshot = org.json.JSONArray()
        withServer(cancelBom = false, bomReply = {
            // The request already contains the old snapshot. Keep the newer local version pending.
            store.save(preset.copy(name = "Edited while BOM request was in flight"))
            JSONObject().put("bom_preset_protocol", 1).put("presets", confirmedSnapshot).toString()
        }) { service, settings, _, _ ->
            store.save(preset)
            confirmedSnapshot = store.syncSnapshot()
            val result = service.runSync { settings }
            assertFalse(result.isSuccess)
            assertEquals("Partial", preferences.getString(InventoryPreferenceKeys.SYNC_RUN_STATE, ""))
            assertEquals(0 to 1, service.pendingSummary())
            assertEquals("Edited while BOM request was in flight", store.list().single().name)
            assertTrue(preferences.getString(InventoryPreferenceKeys.BOM_LAST_SYNCED_AT, "").orEmpty().isNotBlank())
            assertTrue(InventoryPhotoSync(context).isCurrentSyncComplete())
        }
    }

    @Test fun readingStatusAndOpeningAnotherRepositoryNeverInterruptsAnActiveRun() {
        preferences.edit().clear().commit()
        val repository = InventoryRepository(context)
        preferences.edit().putString(InventoryPreferenceKeys.SYNC_RUN_STATE, "Running")
            .putString(InventoryPreferenceKeys.SYNC_RUN_PHASE, "Inventory").commit()
        assertEquals("Running", repository.loadSyncConfiguration().syncState)
        assertEquals("Running", InventoryRepository(context).loadSyncConfiguration().syncState)
        assertEquals("Inventory", repository.loadSyncConfiguration().syncPhase)
    }

    @Test fun bomPendingUsesConfirmedVersionsAndPreservesNewLocalEditAndTombstone() {
        preferences.edit().clear().commit()
        val file = File(context.filesDir, "bom-presets.json")
        file.delete()
        val store = BomPresetStore(file)
        val sheet = BomSheet("BOM", 0)
        val preset = BomPreset("preset", "Board", BomParseResult("Board", 1, listOf(sheet), sheet, emptyList(), "source"))
        store.save(preset)
        val snapshot = store.syncSnapshot().getJSONObject(0)
        preferences.edit().putString(InventoryPreferenceKeys.BOM_ACK_VERSIONS,
            JSONObject().put(snapshot.getString("id"), snapshot.getString("updated_at")).toString()).commit()
        val helper = InventoryDatabaseHelper(context)
        try {
            val service = InventorySyncService(context, helper, preferences, Any())
            assertEquals(0, service.pendingSummary().second)
            store.save(preset.copy(name = "Edited during request"))
            assertEquals(1, service.pendingSummary().second)
            store.delete(preset.id)
            assertEquals(1, service.pendingSummary().second)
        } finally { helper.close(); file.delete() }
    }

    @Test fun pullSkuCollisionRollsBackAndRetainsLocalStockHistoryQueueAndCursor(): Unit = runBlocking {
        withServer(cancelBom = false, requestCount = 4, pullReply = {
            withDatabase { db ->
                ensureStorageLocation(db, "A", inventoryTime)
                db.execSQL(
                    "INSERT INTO components(id, sku, name, category, package_name, location, quantity, min_stock, updated_at) " +
                        "VALUES ('local', 'C100', 'Local', 'category', '0603', 'A', 10, 0, ?)",
                    arrayOf(inventoryTime),
                )
                setAllocationQuantity(db, "local", "A", 10)
                db.execSQL(
                    "INSERT INTO stock_movements(id, component_id, movement_type, quantity, reason, happened_at, updated_at, location_id) " +
                        "VALUES ('inbound', 'local', 'inbound', 10, 'Test', ?, ?, 'A')",
                    arrayOf(inventoryTime, inventoryTime),
                )
                enqueueEntity(db, "component", "local", inventoryTime)
                enqueueEntity(db, "stock_movement", "inbound", inventoryTime)
            }
            pullSnapshot(remoteComponent("unrelated", "C200", 0), remoteComponent("remote", "C100", 2))
        }) { service, settings, _, _ ->
            preferences.edit().putLong(InventoryPreferenceKeys.SYNC_CURSOR, 7).commit()
            val result = service.runSync { settings }
            assertFalse(result.isSuccess)
            assertTrue(result.message.contains("C100"))
            assertEquals(7L, preferences.getLong(InventoryPreferenceKeys.SYNC_CURSOR, -1))
            withDatabase { db ->
                assertEquals(10, scalar(db, "SELECT quantity FROM components WHERE id = 'local' AND deleted = 0"))
                assertEquals(10, allocationQuantity(db, "local", "A"))
                assertEquals(1, scalar(db, "SELECT COUNT(*) FROM stock_movements WHERE component_id = 'local'"))
                assertEquals(2, scalar(db, "SELECT COUNT(*) FROM sync_queue"))
                assertEquals(0, scalar(db, "SELECT COUNT(*) FROM components WHERE id IN ('remote', 'unrelated')"))
            }
        }
    }

    @Test fun pullAppliesRemoteSkuReassignmentAndUpdatesExistingComponentById(): Unit = runBlocking {
        withServer(cancelBom = false, pullReply = {
            pullSnapshot(remoteComponent("replacement", "C100", 2), remoteComponent("old", "C200", 5))
        }) { service, settings, _, _ ->
            withDatabase { db ->
                ensureStorageLocation(db, "A", inventoryTime)
                db.execSQL(
                    "INSERT INTO components(id, sku, name, category, package_name, location, quantity, min_stock, updated_at) " +
                        "VALUES ('old', 'C100', 'Old', 'category', '0603', 'A', 3, 0, ?)",
                    arrayOf(inventoryTime),
                )
                setAllocationQuantity(db, "old", "A", 3)
            }
            service.runSync { settings } // Inventory succeeds before the simulated BOM failure.
            assertEquals(8L, preferences.getLong(InventoryPreferenceKeys.SYNC_CURSOR, -1))
            withDatabase { db ->
                assertEquals(5, scalar(db, "SELECT quantity FROM components WHERE id = 'old' AND sku = 'C200' AND deleted = 0"))
                assertEquals(2, scalar(db, "SELECT quantity FROM components WHERE id = 'replacement' AND sku = 'C100' AND deleted = 0"))
                assertEquals(5, allocationQuantity(db, "old", "A"))
                assertEquals(2, allocationQuantity(db, "replacement", "A"))
            }
        }
    }

    @Test fun missingQueuedEntityIsReportedWithoutAcknowledgingIt(): Unit = runBlocking {
        withServer(cancelBom = false, requestCount = 2) { service, settings, _, _ ->
            withDatabase { enqueueEntity(it, "component", "missing-item", inventoryTime) }
            val result = service.runSync { settings }
            assertFalse(result.isSuccess)
            assertTrue(result.message.contains("missing-item"))
            withDatabase { assertEquals(1, scalar(it, "SELECT COUNT(*) FROM sync_queue")) }
        }
    }

    @Test fun conflictReplayRequiresConfirmationAndPushesOnlyReviewedComponent(): Unit = runBlocking {
        var reviewedPush: JSONObject? = null
        val remoteVersion = "2026-10-22T03:00:00Z"
        val remote = remoteComponent("part", "C100", 7)
            .put("updated_at", remoteVersion).put("name", "Server name").put("inventory_unit_cost", "2")
            .put("allocations", JSONArray().put(JSONObject().put("location_id", "B").put("quantity", 7)))
        val snapshot = JSONObject(pullSnapshot(remote)).put("storage_locations", JSONArray().put(
            JSONObject().put("id", "B").put("name", "Shelf B").put("deleted", false).put("updated_at", remoteVersion),
        ))
        withServer(cancelBom = false, requestCount = 18, respond = { index, request ->
            when (index) {
                2 -> "409 Conflict" to """{"detail":"Inventory conflict for C100: the server changed."}"""
                5, 11, 14 -> "200 OK" to snapshot.toString()
                8 -> {
                    val changed = JSONObject(snapshot.toString())
                    changed.getJSONArray("components").getJSONObject(0).put("updated_at", "2026-10-22T04:00:00Z")
                    "200 OK" to changed.toString()
                }
                17 -> {
                    reviewedPush = request
                    "200 OK" to """{"accepted_components":1,"accepted_stock_movements":1}"""
                }
                else -> null
            }
        }) { service, settings, _, _ ->
            val helper = InventoryDatabaseHelper(context)
            try {
                withDatabase { db ->
                    ensureStorageLocation(db, "A", inventoryTime)
                    db.execSQL(
                        "INSERT INTO components(id, sku, name, category, package_name, location, quantity, min_stock, updated_at, base_updated_at) " +
                            "VALUES ('part', 'C100', 'Local name', 'category', '0603', 'A', 9, 0, ?, ?), " +
                            "('other', 'C200', 'Other', 'category', '0603', 'A', 0, 0, ?, NULL)",
                        arrayOf(inventoryTime, "2026-10-22T01:00:00Z", inventoryTime),
                    )
                    setAllocationQuantity(db, "part", "A", 9)
                    db.execSQL(
                        "INSERT INTO stock_movements(id, component_id, movement_type, quantity, reason, happened_at, updated_at, location_id) " +
                            "VALUES ('local-out', 'part', 'outbound', 1, 'Offline', ?, ?, 'A')",
                        arrayOf(inventoryTime, inventoryTime),
                    )
                    enqueueEntity(db, "component", "part", inventoryTime)
                    enqueueEntity(db, "component", "other", inventoryTime)
                    enqueueEntity(db, "stock_movement", "local-out", inventoryTime)
                }
                preferences.edit().putLong(InventoryPreferenceKeys.SYNC_CURSOR, 7L).commit()
                assertFalse(service.runSync { settings }.isSuccess)
                assertEquals("Conflict", preferences.getString(InventoryPreferenceKeys.SYNC_RUN_STATE, ""))
                val preview = service.loadConflictReview { settings }.components.single()
                assertEquals(7, preview.serverQuantity)
                assertEquals("Shelf B", preview.locations.single().name)
                assertEquals("A", preview.movements.single().locationId)
                withDatabase { db ->
                    assertEquals(9, allocationQuantity(db, "part", "A"))
                    assertEquals(0, scalar(db, "SELECT COUNT(*) FROM inventory_replay_history"))
                }
                val catalog = InventoryImportCatalog(context, helper, preferences, service)
                val writer = InventoryWriteService(context, helper, catalog)
                val stale = service.replayConflict({ settings }, preview,
                    listOf(InventoryConflictMovementEdit("local-out", 2, "B")), writer)
                assertFalse(stale.operation.isSuccess)
                val insufficient = service.replayConflict({ settings }, preview,
                    listOf(InventoryConflictMovementEdit("local-out", 8, "B")), writer)
                assertFalse(insufficient.operation.isSuccess)
                withDatabase { db ->
                    assertEquals(9, allocationQuantity(db, "part", "A"))
                    assertEquals(1, scalar(db, "SELECT quantity FROM stock_movements WHERE id = 'local-out'"))
                    assertEquals(0, scalar(db, "SELECT COUNT(*) FROM inventory_replay_history"))
                }
                val replay = service.replayConflict({ settings }, preview,
                    listOf(InventoryConflictMovementEdit("local-out", 2, "B")), writer)
                assertTrue(replay.operation.isSuccess, replay.operation.message)
                val upload = service.runSync(reviewedComponentId = preview.id, reviewedVersion = replay.savedVersion) { settings }
                assertTrue(upload.isSuccess, upload.message)
                val pushed = checkNotNull(reviewedPush)
                assertEquals(0, pushed.getJSONArray("storage_locations").length())
                assertEquals("part", pushed.getJSONArray("components").getJSONObject(0).getString("id"))
                assertEquals(1, pushed.getJSONArray("components").length())
                assertEquals(remoteVersion, pushed.getJSONArray("components").getJSONObject(0).getString("base_updated_at"))
                val movement = pushed.getJSONArray("stock_movements").getJSONObject(0)
                assertEquals("local-out", movement.getString("id"))
                assertEquals("B", movement.getString("location_id"))
                assertEquals(2, movement.getInt("quantity"))
                assertEquals(1, pushed.getJSONArray("stock_movements").length())
                withDatabase { db ->
                    assertEquals(5, allocationQuantity(db, "part", "B"))
                    assertEquals(0, allocationQuantity(db, "part", "A"))
                    assertEquals(5, scalar(db, "SELECT quantity FROM components WHERE id = 'part' AND name = 'Server name'"))
                    assertEquals(1, scalar(db, "SELECT COUNT(*) FROM stock_movements WHERE component_id = 'part'"))
                    assertEquals(1, scalar(db, "SELECT COUNT(*) FROM sync_queue WHERE entity_id = 'other'"))
                    assertEquals(1, scalar(db, "SELECT COUNT(*) FROM sync_queue"))
                    db.rawQuery("SELECT local_snapshot FROM inventory_replay_history WHERE component_id = 'part'", null).use {
                        assertTrue(it.moveToFirst())
                        val saved = JSONObject(it.getString(0))
                        assertEquals(9, saved.getJSONObject("component").getInt("quantity"))
                        assertEquals(1, saved.getJSONArray("movements").getJSONObject(0).getInt("quantity"))
                    }
                }
                assertEquals(7L, preferences.getLong(InventoryPreferenceKeys.SYNC_CURSOR, -1))
            } finally {
                helper.close()
            }
        }
    }

    @Test fun duplicateOrderReviewArchivesOnlyAProvenDuplicate() {
        val helper = InventoryDatabaseHelper(context)
        val service = InventorySyncService(context, helper, preferences, Any())
        val replay = InventoryConflictReplay(context, service)
        val writer = InventoryWriteService(context, helper, InventoryImportCatalog(context, helper, preferences, service))
        SQLiteDatabase.create(null).use { db ->
            helper.onCreate(db)
            ensureStorageLocation(db, "A", inventoryTime)
            val source = "lcsc-order:v1:" + "a".repeat(64)
            val base = "2026-10-22T01:00:00Z"
            val server = "2026-10-22T03:00:00Z"
            db.execSQL("INSERT INTO components(id,sku,name,category,package_name,location,quantity,min_stock,updated_at,base_updated_at,inventory_unit_cost) " +
                "VALUES('part','C100','part','category','0603','A',20,0,?,?,'2.5')", arrayOf(inventoryTime, base))
            setAllocationQuantity(db, "part", "A", 20)
            db.execSQL("INSERT INTO stock_movements(id,component_id,movement_type,quantity,reason,happened_at,updated_at,location_id,purchase_amount,cost_amount,source_ref) " +
                "VALUES('local-order','part','inbound',10,'order',?,?,'A','30','30',?)", arrayOf(inventoryTime, inventoryTime, source))
            enqueueEntity(db, "component", "part", inventoryTime)
            enqueueEntity(db, "stock_movement", "local-order", inventoryTime)
            val remote = remoteComponent("part", "C100", 20).put("updated_at", server).put("inventory_unit_cost", "2.5")
            val accepted = service.getMovementJson(db, "local-order")!!.put("id", "server-order")
                .put("happened_at", server).put("updated_at", server)
            val snapshot = JSONObject(pullSnapshot(remote)).put("order_source_protocol", 1)
                .put("storage_locations", JSONArray().put(JSONObject().put("id", "A").put("name", "A").put("deleted", false)))
                .put("stock_movements", JSONArray().put(accepted))
            val oldServer = JSONObject(snapshot.toString()).apply { remove("order_source_protocol"); remove("stock_movements") }
            assertFalse(replay.review(db, oldServer).components.single().acceptServerDuplicate)
            assertTrue(replay.review(db, oldServer).components.single().blockedReason != null)
            val preview = replay.review(db, snapshot).components.single()
            assertTrue(preview.acceptServerDuplicate)
            enqueueEntity(db, "component", "unrelated-edit", inventoryTime)
            assertTrue(replay.review(db, snapshot).components.single().blockedReason != null)
            assertTrue(runCatching { replay.replay(db, snapshot, preview, emptyList(), writer) }.isFailure)
            assertEquals(3, scalar(db, "SELECT COUNT(*) FROM sync_queue"))
            db.execSQL("DELETE FROM sync_queue WHERE entity_id='unrelated-edit'")
            assertEquals(null, replay.replay(db, snapshot, preview, emptyList(), writer))
            assertEquals(0, scalar(db, "SELECT COUNT(*) FROM sync_queue"))
            assertEquals(1, scalar(db, "SELECT COUNT(*) FROM inventory_replay_history"))
            assertEquals(1, scalar(db, "SELECT COUNT(*) FROM stock_movements"))
            assertEquals(source, service.getMovementJson(db, "server-order")?.getString("source_ref"))
            assertEquals(20, service.getComponentJson(db, "part")?.getInt("quantity"))
            assertEquals("2.5", service.getComponentJson(db, "part")?.getString("inventory_unit_cost"))
        }
        helper.close()
    }

    @Test fun rfidBindingAndPullConflictDoesNotBlockOtherComponentsOrSpools(): Unit = runBlocking {
        val localConflictTags = "[\"AABBCCDD\",\"11223344\"]"
        val remoteConflictTags = "[\"AABBCCDD\",\"55667788\"]"
        val pullBody = JSONObject()
            .put("inventory_protocol", 1)
            .put("cost_protocol", 1)
            .put("typed_inventory_protocol", 1)
            .put("sync_cursor", 12)
            .put("server_time", inventoryTime)
            .put("storage_locations", JSONArray().put(
                JSONObject().put("id", "A").put("name", "Shelf A").put("updated_at", inventoryTime).put("deleted", false),
            ))
            .put("components", JSONArray().put(remoteComponent("pulled-comp", "C999", 4)))
            .put("filament_inventory", JSONArray()
                .put(
                    JSONObject()
                        .put("id", "spool-conflict")
                        .put("brand", "Bambu Lab")
                        .put("material", "PLA Basic")
                        .put("color_name", "Black")
                        .put("initial_weight_g", "1000")
                        .put("remaining_weight_g", "500")
                        .put("sku", "RFID:AABBCCDD")
                        .put("rfid_tag_uids_json", remoteConflictTags)
                        .put("updated_at", "2026-12-21T00:00:00Z")
                        .put("deleted", false),
                )
                .put(
                    JSONObject()
                        .put("id", "spool-ok")
                        .put("brand", "Bambu Lab")
                        .put("material", "PETG")
                        .put("color_name", "White")
                        .put("initial_weight_g", "1000")
                        .put("remaining_weight_g", "800")
                        .put("sku", "RFID:99887766")
                        .put("rfid_tag_uids_json", "[\"99887766\"]")
                        .put("updated_at", "2026-12-21T00:00:00Z")
                        .put("deleted", false),
                ),
            )
            .toString()

        withServer(
            cancelBom = false,
            requestCount = 7,
            respond = { index, _ ->
                when (index) {
                    0 -> "200 OK" to JSONObject()
                        .put("inventory_protocol", 1)
                        .put("cost_protocol", 1)
                        .put("typed_inventory_protocol", 1)
                        .put("filament_rfid_protocol", 1)
                        .put("bom_preset_protocol", 1)
                        .put("photo_protocol", 1)
                        .toString()
                    1 -> "200 OK" to """{"server_id":"server","account_id":"account","role":"admin","inventory_scope":"admin:0"}"""
                    2 -> "200 OK" to """{"accepted_components":0,"accepted_stock_movements":0}"""
                    3 -> "409 Conflict" to """{"detail":"RFID B-side conflict on spool-conflict"}"""
                    4 -> "200 OK" to pullBody
                    5 -> "200 OK" to """{"bom_preset_protocol":1,"presets":[]}"""
                    6 -> "200 OK" to """{"photo_protocol":1,"photos":[]}"""
                    else -> null
                }
            },
        ) { service, settings, _, _ ->
            withDatabase { db ->
                db.execSQL(
                    """INSERT INTO filament_inventory(id,brand,material,color_name,initial_weight_g,remaining_weight_g,updated_at,sku,rfid_tag_uids_json)
                        VALUES('spool-conflict','Bambu Lab','PLA Basic','Black','1000','750','2026-12-18T00:00:00Z','RFID:AABBCCDD',?)""",
                    arrayOf(localConflictTags),
                )
            }
            val result = service.runSync { settings }
            assertFalse(result.isSuccess, "RFID conflict should keep overall run partial instead of reporting clean success")
            assertEquals("Partial", preferences.getString(InventoryPreferenceKeys.SYNC_RUN_STATE, ""))
            assertTrue(result.message.contains("RFID"), "Expected RFID conflict warning in: ${result.message}")
            assertEquals(12L, preferences.getLong(InventoryPreferenceKeys.SYNC_CURSOR, -1))
            withDatabase { db ->
                // Non-conflicting component and spool were applied cleanly.
                assertEquals(4, scalar(db, "SELECT quantity FROM components WHERE id = 'pulled-comp' AND deleted = 0"))
                assertEquals(1, scalar(db, "SELECT COUNT(*) FROM filament_inventory WHERE id = 'spool-ok' AND remaining_weight_g = '800'"))
                // Conflicting spool preserved its local B-side binding and local weight.
                assertEquals(localConflictTags, FilamentRfidCompatibility.localBindings(db)["spool-conflict"])
                db.rawQuery("SELECT remaining_weight_g FROM filament_inventory WHERE id = 'spool-conflict'", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("750", c.getString(0))
                }
            }
        }
    }

    private fun withDatabase(block: (SQLiteDatabase) -> Unit) {
        val helper = InventoryDatabaseHelper(context)
        try { block(helper.writableDatabase) } finally { helper.close() }
    }

    private fun scalar(db: SQLiteDatabase, sql: String): Int =
        db.rawQuery(sql, null).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else -1 }

    private fun pullSnapshot(vararg components: JSONObject): String = JSONObject()
        .put("inventory_protocol", 1).put("cost_protocol", 1).put("sync_cursor", 8)
        .put("server_time", inventoryTime).put("components", JSONArray(components.toList())).toString()

    private fun remoteComponent(id: String, sku: String, quantity: Int): JSONObject = JSONObject()
        .put("id", id).put("sku", sku).put("name", id).put("category", "category")
        .put("package_name", "0603").put("location", "A").put("quantity", quantity)
        .put("min_stock", 0).put("updated_at", inventoryTime).put("deleted", false)
        .put("allocations", JSONArray().put(JSONObject().put("location_id", "A").put("quantity", quantity)))

    private suspend fun withServer(cancelBom: Boolean, bomReply: (() -> String)? = null,
        pullReply: (() -> String)? = null, requestCount: Int = if (bomReply != null) 6 else 5,
        respond: ((Int, JSONObject?) -> Pair<String, String>?)? = null,
        block: suspend (InventorySyncService, SyncConfiguration, CompletableFuture<Unit>, CompletableFuture<Unit>) -> Unit) {
        preferences.edit().clear().commit()
        File(context.filesDir, "bom-presets.json").delete()
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        ServerSocket(0).use { server ->
            server.soTimeout = 10_000
            val settings = SyncConfiguration("test", "http://127.0.0.1:${server.localPort}", "key", false, "", "")
            preferences.edit().putString(InventoryPreferenceKeys.SERVER_BASE_URL, settings.serverBaseUrl)
                .putString(InventoryPreferenceKeys.API_TOKEN, settings.apiToken).commit()
            val bomStarted = CompletableFuture<Unit>()
            val releaseBom = CompletableFuture<Unit>()
            val responder = CompletableFuture.runAsync {
                repeat(requestCount) { index ->
                    server.accept().use { socket ->
                        socket.soTimeout = 10_000
                        val reader = socket.getInputStream().bufferedReader()
                        val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        val length = headers.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
                        val request = buildString { repeat(length) { append(reader.read().toChar()) } }
                        val override = respond?.invoke(index, request.takeIf(String::isNotBlank)?.let(::JSONObject))
                        val path = headers.firstOrNull()?.substringAfter(' ')?.substringBefore(' ').orEmpty()
                        val body = override?.second ?: when (path) {
                            "/auth/ping" -> JSONObject().put("inventory_protocol", 1).put("cost_protocol", 1).put("bom_preset_protocol", 1)
                                .put("photo_protocol", if (bomReply != null) 1 else 0).toString()
                            "/auth/me" -> "{\"server_id\":\"server\",\"account_id\":\"account\",\"role\":\"admin\"}"
                            "/sync/push" -> "{}"
                            else -> if (path.startsWith("/sync/pull?")) {
                                pullReply?.invoke() ?: pullSnapshot()
                            } else if (index == 4) {
                                bomStarted.complete(Unit)
                                if (cancelBom) releaseBom.get(10, TimeUnit.SECONDS)
                                bomReply?.invoke() ?: "{\"detail\":\"BOM unavailable\"}"
                            } else "{\"photo_protocol\":1,\"photos\":[]}"
                        }
                        val bytes = body.toByteArray()
                        val code = override?.first ?: if (path == "/sync/bom-presets" && bomReply == null) "503 Unavailable" else "200 OK"
                        runCatching {
                            socket.getOutputStream().apply {
                                write("HTTP/1.1 $code\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                write(bytes); flush()
                            }
                        }
                    }
                }
            }
            try {
                block(InventorySyncService(context, helper, preferences, Any()), settings, bomStarted, releaseBom)
                responder.get(10, TimeUnit.SECONDS)
            } finally { releaseBom.complete(Unit); helper.close() }
        }
    }
}
