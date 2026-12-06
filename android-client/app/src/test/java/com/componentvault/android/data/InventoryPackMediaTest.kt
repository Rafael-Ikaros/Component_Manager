package com.componentvault.android.data

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.componentvault.android.data.bom.BomPresetStore
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class InventoryPackMediaTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private fun png(color: Int) = ByteArrayOutputStream().use { output ->
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color); compress(Bitmap.CompressFormat.PNG, 100, output); recycle()
        }
        output.toByteArray()
    }

    @Test fun offlineAndTransferPacksIncludeAndRestorePartsAndComponentOriginals() {
        for (inventoryOnly in listOf(false, true)) {
            context.deleteDatabase("component-vault.db")
            val helper = InventoryDatabaseHelper(context)
            try {
                val db = helper.writableDatabase
                val store = InventoryImageStore(context)
                val component = png(Color.RED)
                val part = png(Color.BLUE)
                val componentMarker = store.persist(component)
                val partMarker = store.persist(part)
                db.execSQL("INSERT INTO components(id,sku,name,category,package_name,location,description,quantity,min_stock,updated_at) VALUES('c','c','Component','','','',?,1,0,'2026-12-01T00:00:00Z')",
                    arrayOf("User description\n$componentMarker"))
                db.execSQL("INSERT INTO misc_inventory(id,name,description,image_url,quantity,unit,min_stock,updated_at) VALUES('p','Part','Text description',?,1,'pcs',0,'2026-12-01T00:00:00Z')", arrayOf(partMarker))
                val target = File(context.cacheDir, "media-$inventoryOnly.pack")
                val operations = InventoryPackLocalOperations(context, helper)
                operations.export(Uri.fromFile(target), inventoryOnly)
                ZipFile(target).use { archive ->
                    for ((marker, bytes) in listOf(componentMarker to component, partMarker to part)) {
                        val key = marker.substringAfter('：')
                        assertContentEquals(bytes, archive.getInputStream(archive.getEntry("resources/photos/$key")).readBytes())
                    }
                    val manifest = JSONObject(archive.getInputStream(archive.getEntry("manifest.json")).bufferedReader().readText())
                    assertEquals(2, manifest.getJSONArray("photos").length())
                    assertFalse(manifest.getJSONArray("photos").getJSONObject(0).optBoolean("missing"))
                }
                if (inventoryOnly) File("build/reports/inventory-media-fixture.pack").apply { parentFile?.mkdirs(); writeBytes(target.readBytes()) }
                store.clearLocalImages()
                assertNull(store.resolve(partMarker))
                val result = operations.restore(Uri.fromFile(target), "replace", inventoryOnly)
                assertEquals(2, result.photos)
                assertContentEquals(part, store.resolve(partMarker))
                assertContentEquals(component, store.resolve(componentMarker))
            } finally { helper.close() }
        }
    }

    @Test fun replaceRetainsExistingPhotoWhenPackResourceIsMarkedMissing() {
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        try {
            val store = InventoryImageStore(context)
            val payload = png(Color.GREEN)
            val marker = WorkbookImageCodec.marker(payload)
            store.delete(marker)
            helper.writableDatabase.execSQL("INSERT INTO misc_inventory(id,name,image_url,quantity,unit,min_stock,updated_at) VALUES('p','Part',?,1,'pcs',0,'2026-12-01T00:00:00Z')", arrayOf(marker))
            val target = Uri.fromFile(File(context.cacheDir, "missing-original.pack"))
            val operations = InventoryPackLocalOperations(context, helper)
            operations.export(target)
            store.persist(payload)

            operations.restore(target, "replace")

            assertContentEquals(payload, store.resolve(marker))
        } finally { helper.close() }
    }

    @Test fun photoWriteFailureRollsBackInventoryReplacement() {
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        try {
            val db = helper.writableDatabase
            val store = InventoryImageStore(context)
            val original = png(Color.MAGENTA)
            val marker = store.persist(original)
            db.execSQL("INSERT INTO misc_inventory(id,name,image_url,quantity,unit,min_stock,updated_at) VALUES('p','Part',?,1,'pcs',0,'2026-12-01T00:00:00Z')", arrayOf(marker))
            val target = Uri.fromFile(File(context.cacheDir, "photo-write-failure.pack"))
            val operations = InventoryPackLocalOperations(context, helper)
            operations.export(target)

            store.delete(marker)
            val blockedTarget = File(context.filesDir, "images/" + marker.substringAfter('：'))
            assertTrue(blockedTarget.mkdir())
            try {
                db.execSQL("UPDATE misc_inventory SET quantity=7 WHERE id='p'")
                val before = InventoryDirectionalTransfer.localState(db).getString("revision")
                assertFailsWith<IllegalStateException> { operations.restore(target, "replace") }
                assertEquals(before, InventoryDirectionalTransfer.localState(db).getString("revision"))
            } finally { blockedTarget.delete() }
        } finally { helper.close() }
    }

    @Test fun failedBomWriteLeavesDurableSidecarsForDatabaseReopen() {
        context.deleteDatabase("component-vault.db")
        val bomFile = File(context.filesDir, "bom-presets.json")
        val store = BomPresetStore(bomFile)
        val quote = context.getSharedPreferences("filament_quote_calculator", Application.MODE_PRIVATE)
        val preset = JSONObject()
            .put("id", "preset").put("name", "Preset").put("deleted", true)
            .put("updated_at", "2026-12-01T00:00:00Z")
        val helper = InventoryDatabaseHelper(context)
        try {
            store.restoreBackupSnapshot(listOf(preset))
            assertTrue(quote.edit().putString("config", "{\"preset\":true}").commit())
            val db = helper.writableDatabase
            db.execSQL("INSERT INTO misc_inventory(id,name,quantity,unit,min_stock,updated_at) VALUES('p','Part',1,'pcs',0,'2026-12-01T00:00:00Z')")
            val target = Uri.fromFile(File(context.cacheDir, "pending-sidecars.pack"))
            val operations = InventoryPackLocalOperations(context, helper)
            operations.export(target)
            db.execSQL("UPDATE misc_inventory SET quantity=7 WHERE id='p'")
            assertTrue(quote.edit().remove("config").commit())

            // A directory at the final BOM filename blocks its atomic replacement.
            assertTrue(bomFile.delete())
            assertTrue(bomFile.mkdir())
            val blocker = File(bomFile, "blocker").apply { writeText("prevent file replacement") }
            try {
                val result = operations.restore(target, "replace")
                assertTrue(result.sidecarsPending)
                db.rawQuery("SELECT quantity FROM misc_inventory WHERE id='p'", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(1, it.getInt(0))
                }
                assertNull(quote.getString("config", null))
            } finally {
                blocker.delete()
                bomFile.delete()
            }
        } finally { helper.close() }

        val reopened = InventoryDatabaseHelper(context)
        try {
            reopened.writableDatabase.rawQuery("SELECT count(*) FROM pending_pack_sidecars", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            assertEquals("preset", store.backupSnapshot().single().getString("id"))
            assertEquals("{\"preset\":true}", quote.getString("config", null))
        } finally { reopened.close() }
    }

    @Test fun missingPartsPhotoRemainsExplicitInManifest() {
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        try {
            val key = "a".repeat(64) + ".png"
            helper.writableDatabase.execSQL("INSERT INTO misc_inventory(id,name,image_url,quantity,unit,min_stock,updated_at) VALUES('p','Part',?,1,'pcs',0,'2026-12-01T00:00:00Z')", arrayOf("本地图片：$key"))
            val target = File(context.cacheDir, "missing-media.pack")
            InventoryPackLocalOperations(context, helper).export(Uri.fromFile(target))
            ZipFile(target).use { archive ->
                val manifest = JSONObject(archive.getInputStream(archive.getEntry("manifest.json")).bufferedReader().readText())
                val photo = manifest.getJSONArray("photos").getJSONObject(0)
                assertEquals(key, photo.getString("key"))
                assertTrue(photo.getBoolean("missing"))
            }
        } finally { helper.close() }
    }
}
