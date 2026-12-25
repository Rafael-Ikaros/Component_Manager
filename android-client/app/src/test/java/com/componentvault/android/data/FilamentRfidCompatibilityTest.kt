package com.componentvault.android.data

import android.app.Application
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FilamentRfidCompatibilityTest {
    private val tags = "[\"AABBCCDD\",\"11223344\"]"
    private fun withDatabase(block: (InventoryDatabaseHelper) -> Unit) {
        val context: Application = RuntimeEnvironment.getApplication()
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        try {
            helper.writableDatabase.execSQL("""INSERT INTO filament_inventory(id,brand,material,color_name,initial_weight_g,remaining_weight_g,updated_at,sku,rfid_tag_uids_json)
                VALUES('spool','Bambu Lab','PLA Basic','Black','1000','750','2026-12-18T00:00:00Z','RFID:AABBCCDD',?)""", arrayOf(tags))
            block(helper)
        } finally { helper.close() }
    }

    @Test fun absentOrUnknownCapabilityNeverSendsAliasesAndUpgradeRetriesAfterQueueWasCleared() = withDatabase { helper ->
        val db = helper.writableDatabase
        var calls = 0
        for (probe in listOf(JSONObject(), JSONObject().put("filament_rfid_protocol", 0), JSONObject().put("filament_rfid_protocol", 2))) {
            FilamentRfidCompatibility.deliver(db, probe, "admin:0") { calls++; error("Old server must not be called") }
        }
        assertEquals(0, calls)
        db.delete("sync_queue", null, null)
        val probe = JSONObject().put("filament_rfid_protocol", 1)
        assertFailsWith<IllegalStateException> {
            FilamentRfidCompatibility.deliver(db, probe, "admin:0") { error("Network failed") }
        }
        repeat(2) {
            FilamentRfidCompatibility.deliver(db, probe, "admin:0") { body ->
                calls++
                assertEquals("admin:0", body.getString("inventory_scope"))
                val item = body.getJSONArray("items").getJSONObject(0)
                assertEquals("spool", item.getString("id"))
                assertEquals(tags, item.getString(FilamentRfidCompatibility.FIELD))
                assertFalse(item.has("remaining_weight_g"))
                JSONObject().put("accepted_ids", JSONArray().put("spool"))
            }
        }
        assertEquals(2, calls)
        assertEquals(tags, FilamentRfidCompatibility.localBindings(db)["spool"])
    }

    @Test fun legacySnapshotOmitsNewColumnAndMergeAndReplacePullKeepLocalB() = withDatabase { helper ->
        val context: Application = RuntimeEnvironment.getApplication()
        val pack = InventoryPackLocalOperations(context, helper)
        val legacy = File(context.cacheDir, "legacy-rfid.pack")
        val backup = File(context.cacheDir, "full-rfid.pack")
        pack.export(Uri.fromFile(legacy), inventoryOnly = true, legacyRfidTransport = true)
        File("build/reports/rfid-legacy-fixture.pack").apply { parentFile?.mkdirs(); writeBytes(legacy.readBytes()) }
        pack.export(Uri.fromFile(backup), inventoryOnly = true)
        fun row(file: File) = ZipFile(file).use { zip ->
            JSONArray(zip.getInputStream(zip.getEntry("data/filament_inventory.json")).bufferedReader().readText()).getJSONObject(0)
        }
        assertFalse(row(legacy).has(FilamentRfidCompatibility.FIELD))
        assertEquals("RFID:AABBCCDD", row(legacy).getString("sku"))
        assertEquals(tags, row(backup).getString(FilamentRfidCompatibility.FIELD))
        for (mode in listOf("merge", "replace")) {
            pack.restore(Uri.fromFile(legacy), mode, inventoryOnly = true)
            assertEquals(tags, FilamentRfidCompatibility.localBindings(helper.readableDatabase)["spool"])
            helper.readableDatabase.rawQuery("SELECT remaining_weight_g FROM filament_inventory WHERE id='spool'", null).use {
                assertTrue(it.moveToFirst()); assertEquals("750", it.getString(0))
            }
        }
    }

    @Test fun oldIncrementalPayloadStripsColumnAndMissingOrSingleRemoteTagDoesNotEraseB() {
        val item = JSONObject().put("id", "spool").put("sku", "RFID:AABBCCDD").put(FilamentRfidCompatibility.FIELD, tags)
        FilamentRfidCompatibility.stripUpload(JSONObject().put("filament_inventory", JSONArray().put(item)))
        assertFalse(item.has(FilamentRfidCompatibility.FIELD))
        assertEquals("RFID:AABBCCDD", item.getString("sku"))
        for (remote in listOf(JSONObject(), JSONObject().put(FilamentRfidCompatibility.FIELD, JSONObject.NULL),
            JSONObject().put(FilamentRfidCompatibility.FIELD, "[\"AABBCCDD\"]"))) {
            assertEquals(tags, FilamentRfidCompatibility.preserveLocal(remote, tags).getString(FilamentRfidCompatibility.FIELD))
        }
        assertFailsWith<IllegalStateException> {
            FilamentRfidCompatibility.preserveLocal(JSONObject().put(FilamentRfidCompatibility.FIELD, "[\"AABBCCDD\",\"55667788\"]"), tags)
        }
        val overridden = FilamentRfidCompatibility.preserveLocal(
            JSONObject().put(FilamentRfidCompatibility.FIELD, "[\"AABBCCDD\",\"55667788\"]"),
            tags,
            allowRemoteConflictOverride = true,
        )
        assertEquals("[\"AABBCCDD\",\"55667788\"]", overridden.getString(FilamentRfidCompatibility.FIELD))
        assertEquals(
            tags,
            FilamentRfidCompatibility.preserveLocal(
                JSONObject().put(FilamentRfidCompatibility.FIELD, JSONObject.NULL),
                tags,
                allowRemoteConflictOverride = true,
            ).getString(FilamentRfidCompatibility.FIELD),
        )
    }

    @Test fun replaceRestoreAllowsExplicitRemoteConflictWhileMergeStillRejects() = withDatabase { helper ->
        val context: Application = RuntimeEnvironment.getApplication()
        val pack = InventoryPackLocalOperations(context, helper)
        val remoteConflictTags = "[\"AABBCCDD\",\"55667788\"]"
        // Export a full pack containing the conflicting remote B tag.
        helper.writableDatabase.execSQL(
            "UPDATE filament_inventory SET rfid_tag_uids_json = ? WHERE id = 'spool'",
            arrayOf(remoteConflictTags),
        )
        val conflictPack = File(context.cacheDir, "conflict-rfid.pack")
        pack.export(Uri.fromFile(conflictPack), inventoryOnly = true)
        // Restore local DB back to the original local B tag.
        helper.writableDatabase.execSQL(
            "UPDATE filament_inventory SET rfid_tag_uids_json = ? WHERE id = 'spool'",
            arrayOf(tags),
        )

        assertFailsWith<IllegalStateException> {
            pack.restore(Uri.fromFile(conflictPack), "merge", inventoryOnly = true)
        }
        assertEquals(tags, FilamentRfidCompatibility.localBindings(helper.readableDatabase)["spool"])

        pack.restore(Uri.fromFile(conflictPack), "replace", inventoryOnly = true)
        assertEquals(remoteConflictTags, FilamentRfidCompatibility.localBindings(helper.readableDatabase)["spool"])
    }

    @Test fun deliverBindingsWorksFromInMemorySnapshotWithoutOpenDatabase() {
        val snapshot = mapOf("spool" to tags)
        var acknowledged: Map<String, String>? = null
        var called = 0
        FilamentRfidCompatibility.deliverBindings(
            bindings = snapshot,
            probe = JSONObject().put("filament_rfid_protocol", 1),
            scope = "admin:0",
            acknowledge = { accepted, _ -> acknowledged = accepted },
        ) { body ->
            called++
            assertEquals("spool", body.getJSONArray("items").getJSONObject(0).getString("id"))
            JSONObject().put("accepted_ids", JSONArray().put("spool"))
        }
        assertEquals(1, called)
        assertEquals(snapshot, acknowledged)
    }
}
