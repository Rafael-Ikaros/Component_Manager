package com.componentvault.android.data

import android.app.Application
import android.content.Context
import android.net.Uri
import com.componentvault.android.model.InventoryTransferDirection
import com.componentvault.android.model.InventoryTransferMode
import com.componentvault.android.model.SyncConfiguration
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class InventoryDirectionalTransferTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private fun helper(): InventoryDatabaseHelper {
        context.deleteDatabase("component-vault.db")
        return InventoryDatabaseHelper(context)
    }
    private inline fun <T> withHelper(block: (InventoryDatabaseHelper) -> T): T {
        val helper = helper()
        try { return block(helper) } finally { helper.close() }
    }
    private fun component(db: android.database.sqlite.SQLiteDatabase, id: String, quantity: Int, version: String) {
        db.execSQL("INSERT OR REPLACE INTO components(id,sku,name,category,package_name,location,quantity,min_stock,updated_at,deleted) VALUES(?,?,?,'Resistor','0603','',?,0,?,0)", arrayOf(id, id.uppercase(), id, quantity, version))
    }
    private fun quantity(db: android.database.sqlite.SQLiteDatabase, id: String): Int? =
        db.rawQuery("SELECT quantity FROM components WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) it.getInt(0) else null }

    @Test fun boundWarehouseChangeRequiresReviewEvenForAnEmptyDestination(): Unit = runBlocking {
        withHelper { helper ->
            val preferences = context.getSharedPreferences("review-empty-warehouse", Context.MODE_PRIVATE)
            var scope = "account:0"
            val settings = SyncConfiguration("device", "http://127.0.0.1:1", "key", false, "", "")
            val transfer = InventoryDirectionalTransfer(context, helper, preferences, Any(), { settings },
                { _, _, path, _, _ -> when (path) {
                    "/auth/me" -> JSONObject().put("server_id", "server").put("account_id", "account").put("inventory_scope", scope)
                    "/sync/inventory/state" -> JSONObject().put("counts", JSONObject()).put("revision", "0".repeat(64))
                    else -> JSONObject()
                } })
            suspend fun review() = transfer.prepare(InventoryTransferDirection.Push)
            assertFalse(review().needsConfirmation)
            preferences.edit().putString(InventoryPreferenceKeys.BOUND_SERVER_ID, "server")
                .putString(InventoryPreferenceKeys.BOUND_ACCOUNT_ID, "account").commit()
            assertFalse(review().needsConfirmation)
            scope = "shared:1"
            assertTrue(review().needsConfirmation)
            preferences.edit().putString(InventoryPreferenceKeys.BOUND_INVENTORY_SCOPE, scope).commit()
            assertFalse(review().needsConfirmation)
            scope = "account:2"
            assertTrue(review().needsConfirmation)
            assertEquals("shared:1", preferences.getString(InventoryPreferenceKeys.BOUND_INVENTORY_SCOPE, ""))
        }
    }

    @Test fun warehouseSwitchInvalidatesReviewedPullBeforeAnyLocalWrite(): Unit = runBlocking {
        withHelper { helper ->
            component(helper.writableDatabase, "local", 7, "2026-12-01T00:00:00Z")
            val preferences = context.getSharedPreferences("scope-test", Context.MODE_PRIVATE)
            var scope = "shared:0"
            val configuration = SyncConfiguration("device", "http://127.0.0.1:1", "key", false, "", "")
            val transfer = InventoryDirectionalTransfer(context, helper, preferences, Any(), { configuration },
                { _, _, path, _, _ -> if (path == "/auth/me") JSONObject()
                    .put("server_id", "server").put("account_id", "account").put("inventory_scope", scope) else JSONObject() })
            val review = transfer.prepare(InventoryTransferDirection.Pull)
            scope = "account:1"
            assertFailsWith<IllegalStateException> { transfer.execute(review, InventoryTransferMode.Replace) }
            assertEquals(7, quantity(helper.readableDatabase, "local"))
            assertFalse(preferences.contains(InventoryPreferenceKeys.AUTOMATIC_MERGE_POLICY_VERSION))
        }
    }

    @Test fun inventoryPullMergePreservesLocalNewerRowsAndIndependentSettings() {
        withHelper { helper ->
            val db = helper.writableDatabase
            component(db, "same", 2, "2026-06-01T00:00:00Z")
            component(db, "server-only", 3, "2026-06-01T00:00:00Z")
            val archive = File(context.cacheDir, "server.pack")
            val operations = InventoryPackLocalOperations(context, helper)
            operations.export(Uri.fromFile(archive), inventoryOnly = true)
            db.delete("components", null, null)
            component(db, "same", 9, "2026-06-03T00:00:00Z")
            component(db, "local-only", 8, "2026-06-03T00:00:00Z")
            enqueueEntity(db, "component", "same", "2026-06-03T00:00:00Z")
            val quote = context.getSharedPreferences("filament_quote_calculator", Context.MODE_PRIVATE)
            quote.edit().putString("config", "{\"saved\":true}").commit()
            operations.restore(Uri.fromFile(archive), "merge", inventoryOnly = true)
            assertEquals(9, quantity(db, "same"))
            assertEquals(3, quantity(db, "server-only"))
            assertEquals(8, quantity(db, "local-only"))
            assertEquals("{\"saved\":true}", quote.getString("config", null))
            db.rawQuery("SELECT entity_id FROM sync_queue WHERE entity_id='same'", null).use { assertTrue(it.moveToFirst()) }
        }
    }

    @Test fun packMergeRejectsSkuConflictWithoutDiscardingLocalRows() {
        for (inventoryOnly in listOf(false, true)) {
            withHelper { helper ->
                val db = helper.writableDatabase
                val version = "2026-06-01T00:00:00Z"
                component(db, "remote", 4, version)
                db.execSQL("UPDATE components SET sku='SHARED' WHERE id='remote'")
                val archive = File(context.cacheDir, "sku-conflict-$inventoryOnly.pack")
                val operations = InventoryPackLocalOperations(context, helper)
                operations.export(Uri.fromFile(archive), inventoryOnly)
                db.delete("components", null, null)
                component(db, "local", 7, version)
                db.execSQL("UPDATE components SET sku='SHARED' WHERE id='local'")
                enqueueEntity(db, "component", "local", version)
                val before = InventoryDirectionalTransfer.localState(db).getString("revision")

                assertFailsWith<android.database.sqlite.SQLiteConstraintException> {
                    operations.restore(Uri.fromFile(archive), "merge", inventoryOnly)
                }
                assertEquals(before, InventoryDirectionalTransfer.localState(db).getString("revision"))
                assertEquals(7, quantity(db, "local"))
                assertNull(quantity(db, "remote"))
            }
        }
    }

    @Test fun packMergeAllowsAcceptedSkuSwapAndSoftDeleteHandoff() {
        withHelper { helper ->
            val db = helper.writableDatabase
            val version = "2026-06-02T00:00:00Z"
            component(db, "first", 4, version)
            component(db, "second", 5, version)
            component(db, "retired", 0, version)
            db.execSQL("UPDATE components SET deleted=1 WHERE id='retired'")
            component(db, "new-owner", 6, version)
            db.execSQL("UPDATE components SET sku='RETIRED' WHERE id='new-owner'")
            val archive = File(context.cacheDir, "sku-swap.pack")
            val operations = InventoryPackLocalOperations(context, helper)
            operations.export(Uri.fromFile(archive), inventoryOnly = true)
            db.delete("components", null, null)
            component(db, "first", 1, "2026-06-01T00:00:00Z")
            component(db, "second", 2, "2026-06-01T00:00:00Z")
            db.execSQL("UPDATE components SET sku='TEMP' WHERE id='first'")
            db.execSQL("UPDATE components SET sku='FIRST' WHERE id='second'")
            db.execSQL("UPDATE components SET sku='SECOND' WHERE id='first'")
            component(db, "retired", 3, "2026-06-01T00:00:00Z")

            operations.restore(Uri.fromFile(archive), "merge", inventoryOnly = true)

            db.rawQuery("SELECT id,sku FROM components WHERE deleted=0 ORDER BY id", null).use { rows ->
                val active = buildMap { while (rows.moveToNext()) put(rows.getString(0), rows.getString(1)) }
                assertEquals(mapOf("first" to "FIRST", "second" to "SECOND", "new-owner" to "RETIRED"), active)
            }
        }
    }

    @Test fun overwriteReplacesLocalInventoryAndInvalidatedReviewDoesNotWrite() {
        withHelper { helper ->
            val db = helper.writableDatabase
            component(db, "source", 4, "2026-06-01T00:00:00Z")
            val archive = File(context.cacheDir, "source.pack")
            val operations = InventoryPackLocalOperations(context, helper)
            operations.export(Uri.fromFile(archive), inventoryOnly = true)
            val reviewed = InventoryDirectionalTransfer.localState(db).getString("revision")
            component(db, "new-local", 7, "2026-06-02T00:00:00Z")
            assertFailsWith<IllegalStateException> {
                operations.restore(Uri.fromFile(archive), "replace", inventoryOnly = true, expectedLocalRevision = reviewed)
            }
            assertEquals(7, quantity(db, "new-local"))
            val current = InventoryDirectionalTransfer.localState(db).getString("revision")
            operations.restore(Uri.fromFile(archive), "replace", inventoryOnly = true, expectedLocalRevision = current)
            assertNull(quantity(db, "new-local"))
            assertEquals(4, quantity(db, "source"))
        }
    }

    @Test fun prepareDoesNotTransferAndExecutionNeverSendsReverseInventoryRequest(): Unit = runBlocking {
        withHelper { helper ->
            val db = helper.writableDatabase
            component(db, "source", 4, "2026-06-01T00:00:00Z")
            val archive = File(context.cacheDir, "remote.pack")
            InventoryPackLocalOperations(context, helper).export(Uri.fromFile(archive), inventoryOnly = true)
            val responseBytes = archive.readBytes()
            File("build/reports/inventory-transfer-fixture.pack").apply { parentFile?.mkdirs(); writeBytes(responseBytes) }
            val preferences = context.getSharedPreferences("directional-test", Context.MODE_PRIVATE)
            val calls = mutableListOf<String>()
            ServerSocket(0).use { server ->
                server.soTimeout = 10_000
                val configuration = SyncConfiguration("device", "http://127.0.0.1:${server.localPort}", "key", false, "", "")
                val transfer = InventoryDirectionalTransfer(context, helper, preferences, Any(), { configuration },
                    { _, method, path, _, _ ->
                        calls += "$method $path"
                        when (path) {
                            "/auth/me" -> JSONObject("{\"server_id\":\"server\",\"account_id\":\"admin\"}")
                            "/sync/inventory/state" -> JSONObject("{\"revision\":\"${"a".repeat(64)}\",\"counts\":{\"components\":1}}")
                            else -> JSONObject()
                        }
                    })
                val review = transfer.prepare(InventoryTransferDirection.Pull)
                assertTrue(review.hasData)
                assertEquals(listOf("POST /auth/ping", "GET /auth/me"), calls)
                val responder = CompletableFuture.supplyAsync {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        val first = reader.readLine()
                        while (reader.readLine().isNotEmpty()) { /* request headers */ }
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Length: ${responseBytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(responseBytes); flush()
                        }
                        first
                    }
                }
                assertTrue(transfer.execute(review, InventoryTransferMode.Merge).isSuccess)
                assertEquals("GET /sync/inventory/snapshot HTTP/1.1", responder.get(10, TimeUnit.SECONDS))
                assertFalse(calls.any { it.contains("/sync/push") })
                assertEquals(4, quantity(helper.readableDatabase, "source"))
            }
        }
    }

    @Test fun typedMovementLocationsUseWarehouseNamesAndNeverFallbackToItemIds(): Unit = runBlocking {
        withHelper { helper ->
            val db = helper.writableDatabase
            db.execSQL("INSERT INTO inventory_groups(id,inventory_type,parent_id,name,source,updated_at) VALUES('shelf','misc','misc-warehouse-root','Shelf A','custom','2026-06-01T00:00:00Z')")
            db.execSQL("INSERT INTO inventory_groups(id,inventory_type,parent_id,name,source,updated_at) VALUES('slot','misc','shelf','Slot B','custom','2026-06-01T00:00:00Z')")
            db.execSQL("INSERT INTO misc_inventory(id,name,group_id,unit,quantity,min_stock,updated_at) VALUES('part-hidden-id','Screw','slot','pcs',2,0,'2026-06-01T00:00:00Z')")
            db.execSQL("INSERT INTO typed_inventory_movements(id,inventory_type,item_id,movement_type,quantity,unit,reason,source_group_id,happened_at,updated_at) VALUES('move','misc','part-hidden-id','outbound','1','pcs','Test','slot','2026-06-01T00:00:00Z','2026-06-01T00:00:00Z')")
            val movement = InventoryRepository(context).loadMovements().single()
            assertEquals("Shelf A - Slot B", movement.sourceWarehousePath)
            assertEquals("", movement.componentSku)
            assertEquals("Screw", movement.componentName)
        }
    }

    @Test fun pushSendsOnlyReviewedSnapshotAndDoesNotPullRemoteInventory(): Unit = runBlocking {
        withHelper { helper ->
            val version = "2026-06-01T00:00:00Z"
            component(helper.writableDatabase, "source", 4, version)
            enqueueEntity(helper.writableDatabase, "component", "source", version)
            val preferences = context.getSharedPreferences("push-only-test", Context.MODE_PRIVATE)
            val calls = mutableListOf<String>()
            ServerSocket(0).use { server ->
                server.soTimeout = 10_000
                val settings = SyncConfiguration("device", "http://127.0.0.1:${server.localPort}", "key", false, "", "")
                val transfer = InventoryDirectionalTransfer(context, helper, preferences, Any(), { settings },
                    { _, method, path, _, _ ->
                        calls += "$method $path"
                        if (path == "/auth/me") JSONObject("{\"server_id\":\"server\",\"account_id\":\"admin\"}")
                        else JSONObject("{\"revision\":\"${"b".repeat(64)}\",\"counts\":{\"components\":2}}")
                    })
                val review = transfer.prepare(InventoryTransferDirection.Push)
                assertTrue(review.hasData)
                assertTrue(review.needsAutomaticMergeConfirmation)
                assertFalse(preferences.contains(InventoryPreferenceKeys.AUTOMATIC_MERGE_POLICY_VERSION))
                val responder = CompletableFuture.supplyAsync {
                    server.accept().use { socket ->
                        val input = socket.getInputStream()
                        fun line(): String {
                            val output = java.io.ByteArrayOutputStream()
                            while (true) { val byte = input.read(); if (byte < 0 || byte == 10) break; if (byte != 13) output.write(byte) }
                            return output.toString("UTF-8")
                        }
                        val first = line()
                        val headers = generateSequence { line().takeIf { it.isNotEmpty() } }.toList()
                        val size = headers.first { it.startsWith("Content-Length:", true) }.substringAfter(':').trim().toInt()
                        val body = input.readNBytes(size)
                        assertTrue(body.toString(Charsets.ISO_8859_1).contains("filename=\"inventory.pack\""))
                        val response = JSONObject().put("component_versions", JSONObject().put("source", version))
                            .put("entity_versions", JSONObject().put("components", JSONObject().put("source", version))).toString().toByteArray()
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(response); flush()
                        }
                        first
                    }
                }
                assertTrue(transfer.execute(review, InventoryTransferMode.Merge).isSuccess)
                assertTrue(responder.get(10, TimeUnit.SECONDS).startsWith("POST /sync/inventory/snapshot?mode=merge&expected_revision="))
                assertFalse(calls.any { it.contains("/sync/pull") })
                assertEquals(4, quantity(helper.readableDatabase, "source"))
                helper.readableDatabase.rawQuery("SELECT 1 FROM sync_queue WHERE entity_id='source'", null).use { assertFalse(it.moveToFirst()) }
                assertEquals(InventoryPreferenceKeys.CURRENT_AUTOMATIC_MERGE_POLICY_VERSION,
                    preferences.getInt(InventoryPreferenceKeys.AUTOMATIC_MERGE_POLICY_VERSION, 0))
                assertTrue(InventoryPreferenceKeys.hasAcknowledgedAutomaticMerge(preferences, "server", "admin", ""))
                assertFalse(InventoryPreferenceKeys.hasAcknowledgedAutomaticMerge(preferences, "another-server", "admin", ""))
                assertFalse(InventoryPreferenceKeys.hasAcknowledgedAutomaticMerge(preferences, "server", "another-account", ""))
                assertFalse(InventoryPreferenceKeys.hasAcknowledgedAutomaticMerge(preferences, "server", "admin", "shared:1"))
                // A new transport instance, as after a cold start, reads the persisted acknowledgement.
                val restarted = InventoryDirectionalTransfer(context, helper,
                    context.getSharedPreferences("push-only-test", Context.MODE_PRIVATE), Any(), { settings },
                    { _, _, path, _, _ ->
                        if (path == "/auth/me") JSONObject().put("server_id", "server").put("account_id", "admin")
                        else JSONObject().put("revision", "c".repeat(64)).put("counts", JSONObject().put("components", 2))
                    })
                val automaticReview = restarted.prepare(InventoryTransferDirection.Push)
                assertFalse(automaticReview.needsAutomaticMergeConfirmation)
                assertTrue(automaticReview.needsConfirmation)
            }
        }
    }
}
