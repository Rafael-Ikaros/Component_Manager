package com.componentvault.android.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.model.ComponentDraft
import kotlinx.coroutines.runBlocking
import org.junit.Before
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
class BatchJlcDatabaseTest {
    private lateinit var repository: InventoryRepository
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() = runBlocking {
        val helper = InventoryDatabaseHelper(context)
        try { context.deleteDatabase(helper.databaseName) } finally { helper.close() }
        repository = InventoryRepository(context)
        createPackageLeaf()
        assertTrue(repository.saveComponent(ComponentDraft(
            sku = "C70565", name = "Existing part", category = "集成电路",
            packageName = "SOT-23", location = packageLocationId, description = "Keep existing data",
            quantity = 10, minStock = 1,
        )).isSuccess)
    }

    private val packageLocationId = "test-package-ic-sot23"

    private fun createPackageLeaf() {
        val helper = InventoryDatabaseHelper(context)
        try {
            val db = helper.writableDatabase
            val now = "2026-11-29T00:00:00Z"
            db.execSQL(
                "INSERT OR REPLACE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) " +
                    "VALUES(?,'component','lcsc-component-library','集成电路','custom','ic',0,?,0)",
                arrayOf("lcsc-root-ic", now),
            )
            db.execSQL(
                "INSERT OR REPLACE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) " +
                    "VALUES(?,'component','lcsc-root-ic','SOT-23','custom','package:SOT-23',0,?,0)",
                arrayOf(packageLocationId, now),
            )
            db.execSQL(
                "INSERT OR REPLACE INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0)",
                arrayOf(packageLocationId, "集成电路 / SOT-23", now),
            )
        } finally {
            helper.close()
        }
    }

    @Test
    fun explicitImportLocationKeepsAutomaticPackageClassificationAndRememberedDefault() = runBlocking {
        val locationId = "import-shelf"
        assertTrue(repository.saveStorageLocation(locationId, "Import shelf",
            com.componentvault.android.model.StorageLocationSaveIntent.Create).isSuccess)
        val result = repository.saveImportedComponent(ComponentDraft(
            sku = "IMPORT-SHELF", name = "Imported part", category = "集成电路",
            packageName = "SOT-23", location = locationId, description = "", quantity = 3, minStock = 0,
        ), null, repository.loadAppPreferences())
        assertTrue(result.isSuccess, result.message)
        val saved = repository.loadComponents().single { it.sku == "IMPORT-SHELF" }
        assertEquals(locationId, saved.location)
        assertEquals(packageLocationId, scalarText("SELECT group_id FROM component_group_assignments WHERE component_id='${saved.id}' AND deleted=0"))
        assertEquals(3, number("SELECT quantity FROM component_allocations WHERE component_id='${saved.id}' AND location_id='$locationId'"))
        assertEquals(locationId, repository.loadAppPreferences().lastImportLocation)
        assertEquals(locationId, repository.loadAppPreferences().suggestedImportLocation)
    }

    @Test fun explicitBatchLocationKeepsPackageClassificationAndRemembersSelection() = runBlocking {
        val location = "batch-import-shelf"
        assertTrue(repository.saveStorageLocation(location, "Batch shelf",
            com.componentvault.android.model.StorageLocationSaveIntent.Create).isSuccess)
        val result = repository.commitBatchJlc("explicit-location-session",
            listOf(row("explicit-batch-row", "C99887", "3", "stale-draft-location")), location)
        assertTrue(result.isSuccess, result.message)
        val saved = repository.loadComponents().single { it.sku == "C99887" }
        assertEquals(location, saved.location)
        assertEquals(packageLocationId, scalarText("SELECT group_id FROM component_group_assignments WHERE component_id='${saved.id}'"))
        assertEquals(3, number("SELECT quantity FROM component_allocations WHERE component_id='${saved.id}' AND location_id='$location'"))
        assertEquals(location, repository.loadAppPreferences().lastImportLocation)
    }

    @Test fun initialPurchaseKeepsActualAmountAndZeroStockClearsAverage() = runBlocking {
        assertTrue(repository.saveComponent(ComponentDraft(sku="NEW", name="Paid", category="集成电路", packageName="SOT-23", location=packageLocationId, description="", quantity=3,minStock=0,purchaseAmount="1")).isSuccess)
        val paid=repository.loadComponents().first { it.sku=="NEW" }
        assertEquals("0.3333333333333333",paid.inventoryUnitCost)
        assertEquals("1",repository.loadMovements().first { it.componentId==paid.id }.purchaseAmount)
        val oneThird = java.math.BigDecimal("1").divide(java.math.BigDecimal(3),16,java.math.RoundingMode.HALF_EVEN).toPlainString()
        assertTrue(repository.saveComponent(ComponentDraft(id=paid.id,sku=paid.sku,name=paid.name,category=paid.category,packageName=paid.packageName,location=paid.location,description=paid.description,quantity=3,minStock=0,valuationUnitCost=oneThird,valuationAmount="1",expectedUpdatedAt=paid.updatedAt)).isSuccess)
        assertEquals(oneThird,repository.loadComponents().first { it.id==paid.id }.inventoryUnitCost)
        assertEquals("0.0000000000000001",repository.loadMovements().first { it.componentId==paid.id && it.movementType=="adjustment" }.costAmount)
        assertTrue(!repository.saveComponent(ComponentDraft(sku="EMPTYPAID",name="Invalid",category="集成电路",packageName="SOT-23",location=packageLocationId,description="",quantity=0,minStock=0,purchaseAmount="1")).isSuccess)
        assertTrue(repository.recordMovement(com.componentvault.android.model.MovementEntryDraft(paid.id,"outbound",3,"test","",packageLocationId)).isSuccess)
        assertEquals(null,repository.loadComponents().first { it.id==paid.id }.inventoryUnitCost)
    }

    @Test
    fun savingComponentAutomaticallyCreatesMissingKindAndPackageLeaf() = runBlocking {
        val result = repository.saveComponent(ComponentDraft(
            sku = "AUTO-TREE-001",
            name = "First-time package component",
            category = "自定义毫米波模块",
            packageName = "LGA-16",
            location = "",
            description = "Created from component entry",
            quantity = 4,
            minStock = 1,
        ))
        assertTrue(result.isSuccess, result.message)

        val saved = repository.loadComponents().single { it.sku == "AUTO-TREE-001" }
        assertTrue(saved.location.isNotBlank())
        assertEquals(saved.location, scalarText("SELECT group_id FROM component_group_assignments WHERE component_id='${saved.id}' AND deleted=0"))
        assertEquals("自定义毫米波模块 / LGA-16", scalarText("SELECT name FROM storage_locations WHERE id='${saved.location}' AND deleted=0"))
        assertEquals(4, number("SELECT quantity FROM component_allocations WHERE component_id='${saved.id}' AND location_id='${saved.location}'"))
    }

    @Test
    fun batchJlcCommitAutomaticallyCreatesMissingKindAndPackageLeaf() = runBlocking {
        val scanned = row("scan-with-new-package", "C99999", "2", "").copy(
            category = "自定义高速器件",
            packageName = "QFN-32",
        )

        val result = repository.commitBatchJlc("auto-created-tree", listOf(scanned))
        assertTrue(result.isSuccess, result.message)

        val saved = repository.loadComponents().single { it.sku == "C99999" }
        assertTrue(saved.location.isNotBlank())
        assertEquals("自定义高速器件 / QFN-32", scalarText(
            "SELECT name FROM storage_locations WHERE id='${saved.location}' AND deleted=0",
        ))
        assertEquals(saved.location, scalarText(
            "SELECT group_id FROM component_group_assignments WHERE component_id='${saved.id}' AND deleted=0",
        ))
        assertEquals(2, number(
            "SELECT quantity FROM component_allocations WHERE component_id='${saved.id}' AND location_id='${saved.location}'",
        ))
        assertEquals(2, number("SELECT quantity FROM components WHERE id='${saved.id}'"))
    }

    @Test fun versionFiveCostMigrationPreservesExistingData() {
        val helper = InventoryDatabaseHelper(context)
        SQLiteDatabase.create(null).use { db ->
            db.execSQL("CREATE TABLE components(id TEXT PRIMARY KEY, quantity INTEGER)")
            db.execSQL("CREATE TABLE stock_movements(id TEXT PRIMARY KEY, quantity INTEGER)")
            db.execSQL("INSERT INTO components VALUES('kept',7)")
            db.execSQL("INSERT INTO stock_movements VALUES('history',3)")
            helper.onUpgrade(db,5,6)
            db.rawQuery("SELECT quantity,inventory_unit_cost FROM components WHERE id='kept'",null).use { cursor -> assertTrue(cursor.moveToFirst()); assertEquals(7,cursor.getInt(0)); assertTrue(cursor.isNull(1)) }
            db.rawQuery("SELECT quantity,purchase_amount,cost_amount FROM stock_movements WHERE id='history'",null).use { cursor -> assertTrue(cursor.moveToFirst()); assertEquals(3,cursor.getInt(0)); assertTrue(cursor.isNull(1)); assertTrue(cursor.isNull(2)) }
        }
        helper.close()
    }

    @Test fun versionSixMigrationAddsReplayHistoryAndPreservesInventory() {
        val helper = InventoryDatabaseHelper(context)
        try {
            SQLiteDatabase.create(null).use { db ->
                helper.onCreate(db)
                db.execSQL("DROP TABLE inventory_replay_history")
                db.execSQL("INSERT INTO components(id,sku,name,category,package_name,location,quantity,min_stock,updated_at) " +
                    "VALUES('kept','C100','Part','IC','0603','A',7,0,'2026-10-22T01:00:00Z')")
                helper.onUpgrade(db, 6, 7)
                db.rawQuery("SELECT quantity FROM components WHERE id='kept'", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(7, it.getInt(0))
                }
                db.rawQuery("SELECT COUNT(*) FROM inventory_replay_history", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
            }
        } finally {
            helper.close()
        }
    }

    @Test fun costFlowsAndUnknownInbound() = runBlocking {
        val original = repository.loadComponents().single()
        assertTrue(repository.saveComponent(ComponentDraft(id = original.id, sku = original.sku, name = original.name, category = original.category, packageName = original.packageName, location = packageLocationId, description = original.description, quantity = 10, minStock = 1, valuationUnitCost = "1", expectedUpdatedAt = original.updatedAt)).isSuccess)
        val paid = listOf(row("paid", "C70565", "10", packageLocationId).copy(purchaseAmount = "20"))
        assertTrue(repository.commitBatchJlc("cost", paid).isSuccess)
        assertEquals("1.5", repository.loadComponents().single().inventoryUnitCost)
        assertTrue(repository.commitBatchJlc("cost", paid).isSuccess)
        assertEquals(20, repository.loadComponents().single().quantity)
        assertTrue(repository.recordMovement(com.componentvault.android.model.MovementEntryDraft(original.id,"outbound",5,"test","", packageLocationId)).isSuccess)
        assertEquals("1.5", repository.loadComponents().single().inventoryUnitCost)
        assertTrue(repository.commitBatchJlc("unknown", listOf(row("unknown", "C70565", "1", packageLocationId))).isSuccess)
        assertEquals(null, repository.loadComponents().single().inventoryUnitCost)
    }

    @Test
    fun mixedInboundUpdatesAllocationsAndReplayDoesNotDuplicate() = runBlocking {
        val rows = listOf(
            row("one", "C70565", "5", packageLocationId),
            row("two", "C30926", "3", packageLocationId),
            row("three", "C70565", "2", packageLocationId),
        )
        assertTrue(repository.commitBatchJlc("session", rows).isSuccess)
        assertEquals(17, number("SELECT quantity FROM components WHERE sku='C70565'"))
        assertEquals(17, number("SELECT quantity FROM component_allocations WHERE component_id=(SELECT id FROM components WHERE sku='C70565') AND location_id='$packageLocationId'"))
        assertEquals(3, number("SELECT quantity FROM components WHERE sku='C30926'"))
        assertEquals(1, number("SELECT COUNT(*) FROM components WHERE sku='C70565' AND name='Existing part' AND description='Keep existing data'"))
        assertEquals(3, number("SELECT COUNT(*) FROM stock_movements WHERE movement_type='inbound'"))
        assertEquals(3, number("SELECT COUNT(*) FROM sync_queue WHERE entity_type='stock_movement'"))
        assertEquals(rows.map { it.id }.toSet(), repository.loadBatchJlcReceipts("session"))

        val reopened = InventoryRepository(context)
        assertTrue(reopened.commitBatchJlc("session", rows).isSuccess)
        assertEquals(17, number("SELECT quantity FROM components WHERE sku='C70565'"))
        assertEquals(3, number("SELECT COUNT(*) FROM stock_movements"))
        assertEquals(3, number("SELECT COUNT(*) FROM batch_jlc_receipts"))
    }

    @Test
    fun laterOverflowRollsBackNewPartMovementsQueueAndReceipts() = runBlocking {
        val queueBefore = number("SELECT COUNT(*) FROM sync_queue")
        val result = repository.commitBatchJlc("rollback", listOf(
            row("new-first", "C30926", "3", packageLocationId),
            row("overflow-last", "C70565", Int.MAX_VALUE.toString(), packageLocationId),
        ))
        assertFalse(result.isSuccess)
        assertEquals(0, number("SELECT COUNT(*) FROM components WHERE sku='C30926'"))
        assertEquals(10, number("SELECT quantity FROM components WHERE sku='C70565'"))
        assertEquals(10, number("SELECT SUM(quantity) FROM component_allocations"))
        assertEquals(0, number("SELECT COUNT(*) FROM stock_movements"))
        assertEquals(0, number("SELECT COUNT(*) FROM batch_jlc_receipts"))
        assertEquals(queueBefore, number("SELECT COUNT(*) FROM sync_queue"))
        assertFalse(repository.commitBatchJlc("zero", listOf(row("zero", "C70565", "0", packageLocationId))).isSuccess)
        // A row with no cached location is routed to the current package leaf at commit time.
        assertTrue(repository.commitBatchJlc("stale-location", listOf(row("stale", "C70565", "1", ""))).isSuccess)
        assertEquals(11, number("SELECT quantity FROM components WHERE sku='C70565'"))
        assertEquals(packageLocationId, scalarText("SELECT location FROM components WHERE sku='C70565'"))
    }

    @Test
    fun singleImportAppendsAndRejectsStaleConfirmationWithoutReplacingMetadata() = runBlocking {
        val target = requireNotNull(repository.findExistingImportTarget("C70565"))
        assertEquals(10, target.quantity)
        assertTrue(repository.appendImportedStock(target, 5, packageLocationId).isSuccess)
        assertEquals(15, number("SELECT quantity FROM components WHERE sku='C70565'"))
        assertEquals(15, number("SELECT quantity FROM component_allocations WHERE location_id='$packageLocationId'"))
        assertEquals(1, number("SELECT COUNT(*) FROM components WHERE name='Existing part' AND description='Keep existing data'"))
        assertFalse(repository.appendImportedStock(target, 5, packageLocationId).isSuccess)
        val refreshed = requireNotNull(repository.findExistingImportTarget("C70565"))
        assertFalse(repository.appendImportedStock(refreshed, 0, packageLocationId).isSuccess)
        assertFalse(repository.appendImportedStock(refreshed, Int.MAX_VALUE, packageLocationId).isSuccess)
        assertFalse(repository.appendImportedStock(refreshed, 1, "MISSING").isSuccess)
        assertTrue(repository.appendImportedStock(refreshed, 15, packageLocationId).isSuccess)
        assertEquals(30, number("SELECT quantity FROM components WHERE sku='C70565'"))
        assertEquals(30, number("SELECT SUM(quantity) FROM component_allocations"))
        assertEquals(2, number("SELECT COUNT(*) FROM stock_movements"))
    }

    @Test
    fun versionFourUpgradeCreatesReceiptsAndPreservesStock() = runBlocking {
        val backupDirectory = java.io.File(context.noBackupFilesDir, "database-preupgrade")
        backupDirectory.listFiles()?.forEach { it.delete() }
        context.deleteDatabase("component-vault.db")
        val source = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("component-vault.db"), null)
        // Actual v4 columns: neither cost fields nor v5 batch receipts exist.
        source.execSQL("CREATE TABLE components (id TEXT PRIMARY KEY,sku TEXT NOT NULL,name TEXT NOT NULL,category TEXT NOT NULL,package_name TEXT NOT NULL,location TEXT NOT NULL,description TEXT,quantity INTEGER NOT NULL CHECK(quantity>=0),min_stock INTEGER NOT NULL CHECK(min_stock>=0),updated_at TEXT NOT NULL,deleted INTEGER NOT NULL DEFAULT 0,base_updated_at TEXT)")
        source.execSQL("CREATE UNIQUE INDEX idx_components_sku_active ON components(sku) WHERE deleted=0")
        source.execSQL("CREATE TABLE stock_movements(id TEXT PRIMARY KEY,component_id TEXT NOT NULL,movement_type TEXT NOT NULL,quantity INTEGER NOT NULL,reason TEXT NOT NULL,note TEXT,happened_at TEXT NOT NULL,updated_at TEXT NOT NULL,deleted INTEGER NOT NULL DEFAULT 0,location_id TEXT,destination_location_id TEXT)")
        source.execSQL("CREATE TABLE storage_locations(id TEXT PRIMARY KEY,name TEXT NOT NULL,updated_at TEXT NOT NULL,deleted INTEGER NOT NULL DEFAULT 0)")
        source.execSQL("CREATE TABLE component_allocations(component_id TEXT NOT NULL,location_id TEXT NOT NULL,quantity INTEGER NOT NULL,PRIMARY KEY(component_id,location_id))")
        source.execSQL("CREATE TABLE sync_queue(entity_type TEXT NOT NULL,entity_id TEXT NOT NULL,entity_updated_at TEXT NOT NULL,created_at TEXT NOT NULL,PRIMARY KEY(entity_type,entity_id))")
        source.execSQL("INSERT INTO components VALUES('legacy','C70565','Existing part','IC','SOT-23','A','Keep existing data',10,1,'2026-01-01T00:00:00Z',0,NULL)")
        source.execSQL("INSERT INTO storage_locations VALUES('A','A','2026-01-01T00:00:00Z',0)")
        source.execSQL("INSERT INTO component_allocations VALUES('legacy','A',10)")
        source.execSQL("INSERT INTO stock_movements VALUES('old-movement','legacy','inbound',10,'initial',NULL,'2026-01-01T00:00:00Z','2026-01-01T00:00:00Z',0,'A',NULL)")
        source.rawQuery("PRAGMA journal_mode=WAL", null).use { assertTrue(it.moveToFirst()) }
        source.rawQuery("PRAGMA wal_autocheckpoint=0", null).use { assertTrue(it.moveToFirst()) }
        source.version = 4
        source.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { assertTrue(it.moveToFirst()) }
        source.execSQL("UPDATE components SET description='WAL pre-upgrade marker' WHERE sku='C70565'")
        val sourceWal = java.io.File(context.getDatabasePath("component-vault.db").path + "-wal")
        assertTrue(sourceWal.isFile && sourceWal.length() > 32)

        try {
            val upgraded = InventoryRepository(context)
            assertTrue(upgraded.loadBatchJlcReceipts("new-session").isEmpty())
        } finally {
            source.close()
        }
        assertEquals(10, number("SELECT quantity FROM components WHERE sku='C70565'"))
        assertEquals(10, number("SELECT SUM(quantity) FROM component_allocations"))
        assertEquals(18, number("PRAGMA user_version"))
        assertEquals(1, number("SELECT COUNT(*) FROM components WHERE sku='C70565' AND inventory_unit_cost IS NULL"))
        assertEquals(1, number("SELECT COUNT(*) FROM stock_movements WHERE id='old-movement' AND quantity=10 AND purchase_amount IS NULL AND cost_amount IS NULL"))

        val backup = requireNotNull(backupDirectory.listFiles()?.singleOrNull { it.name.endsWith(".db") })
        SQLiteDatabase.openDatabase(backup.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT description FROM components WHERE sku='C70565'", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("WAL pre-upgrade marker", cursor.getString(0))
            }
            assertEquals(4, db.version)
        }
    }

    @Test
    fun orderReceiptsPreventInboundAcrossDifferentImportSessions() = runBlocking {
        val digest = "b".repeat(64)
        val source = "lcsc-order:v1:$digest"
        val order = row("order", "C90001", "5", packageLocationId).copy(id = "order-$digest", purchaseAmount = "12.5")
        assertTrue(repository.commitBatchJlc("first-import", listOf(order)).isSuccess)
        val helper = InventoryDatabaseHelper(context)
        try {
            val service = InventorySyncService(context, helper, context.getSharedPreferences("component_vault_sync", 0), Any())
            helper.readableDatabase.use { db ->
                val movementId = db.rawQuery("SELECT id,source_ref FROM stock_movements", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(source, it.getString(1))
                    it.getString(0)
                }
                val movement = checkNotNull(service.getMovementJson(db, movementId))
                assertEquals(source, movement.getString("source_ref"))
                assertEquals("12.5", movement.getString("purchase_amount"))
            }
        } finally { helper.close() }
        assertTrue(order.id in repository.loadBatchJlcReceipts("another-import"))
        assertTrue(repository.commitBatchJlc("another-import", listOf(order)).isSuccess)
        val component = repository.loadComponents().single { it.sku == order.sku }
        assertEquals(5, component.quantity)
        assertEquals("2.5", component.inventoryUnitCost)
        assertEquals("12.5", repository.loadMovements().single().purchaseAmount)
        assertEquals(1, number("SELECT COUNT(*) FROM batch_jlc_receipts"))
    }

    @Test fun pulledOrderMovementPreventsReceivingTheSameSource() = runBlocking {
        val helper = InventoryDatabaseHelper(context)
        val settings = context.getSharedPreferences("component_vault_sync", 0)
        val service = InventorySyncService(context, helper, settings, Any())
        val digest = "a".repeat(64)
        val order = row("order", "C70565", "5", packageLocationId).copy(id = "order-$digest", purchaseAmount = "0")
        val component = repository.loadComponents().single()
        try {
            helper.writableDatabase.use { db ->
                val movement = org.json.JSONObject().put("id", "remote-order").put("component_id", component.id)
                    .put("movement_type", "inbound").put("quantity", 5).put("reason", "order")
                    .put("location_id", packageLocationId).put("deleted", false).put("happened_at", component.updatedAt)
                    .put("updated_at", component.updatedAt).put("purchase_amount", "0").put("cost_amount", "0")
                    .put("source_ref", "lcsc-order:v1:$digest")
                service.upsertRemoteMovement(db, movement)
                assertEquals("lcsc-order:v1:$digest", service.getMovementJson(db, "remote-order")?.getString("source_ref"))
            }
            assertTrue(order.id in repository.loadBatchJlcReceipts("new-import"))
            assertTrue(repository.commitBatchJlc("new-import", listOf(order)).isSuccess)
            assertEquals(10, number("SELECT quantity FROM components WHERE sku='C70565'"))
            assertEquals(1, number("SELECT COUNT(*) FROM stock_movements"))
            assertEquals(0, number("SELECT COUNT(*) FROM batch_jlc_receipts"))
        } finally { helper.close() }
    }

    @Test fun versionSevenSourceMigrationPreservesLegacyHistory() {
        val helper = InventoryDatabaseHelper(context)
        SQLiteDatabase.create(null).use { db ->
            db.execSQL("CREATE TABLE stock_movements(id TEXT PRIMARY KEY, quantity INTEGER, purchase_amount TEXT, cost_amount TEXT)")
            db.execSQL("INSERT INTO stock_movements VALUES('legacy',3,'1.5','1.5')")
            helper.onUpgrade(db, 7, 8)
            db.rawQuery("SELECT quantity,purchase_amount,cost_amount,source_ref FROM stock_movements", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(3, it.getInt(0))
                assertEquals("1.5", it.getString(1))
                assertEquals("1.5", it.getString(2))
                assertTrue(it.isNull(3))
            }
        }
        helper.close()
    }

    @Test
    fun codeListCanRestockAgainAfterStartingANewDraft() = runBlocking {
        val rows = BatchCodeImportParser.text("C70565 5", packageLocationId, setOf(packageLocationId))
        suspend fun submit(session: String) {
            val draft = BatchJlcDraft(sessionId = session)
            val receipts = repository.loadBatchJlcReceipts(session)
            val (next, _) = BatchCodeImportParser.append(draft, rows, receipts)
            if (next.rows.isNotEmpty()) {
                val ready = next.rows.map { row(it.id, it.sku, it.quantityText, it.location) }
                assertTrue(repository.commitBatchJlc(session, ready).isSuccess)
            }
        }

        submit("first")
        submit("first")
        submit("restock")

        assertEquals(2, number("SELECT COUNT(*) FROM batch_jlc_receipts"))
        assertEquals(10, number("SELECT SUM(quantity) FROM stock_movements WHERE quantity > 0"))
    }
    private fun row(id: String, sku: String, quantity: String, location: String) = BatchJlcRow(
        id = java.util.UUID.nameUUIDFromBytes(id.toByteArray()).toString(),
        raw = "{pc:$sku,qty:$quantity,pdi:sample-$id}", status = BatchJlcStatus.Ready,
        sku = sku, name = "New part", category = "集成电路", packageName = "SOT-23",
        quantityText = quantity, location = location,
    )

    private fun scalarText(sql: String): String {
        val helper = InventoryDatabaseHelper(context)
        try {
            return helper.readableDatabase.rawQuery(sql, null).use { cursor ->
                check(cursor.moveToFirst())
                cursor.getString(0)
            }
        } finally { helper.close() }
    }

    private fun number(sql: String): Int {
        val helper = InventoryDatabaseHelper(context)
        try {
            return helper.readableDatabase.rawQuery(sql, null).use { cursor ->
                check(cursor.moveToFirst())
                cursor.getInt(0)
            }
        } finally { helper.close() }
    }
}
