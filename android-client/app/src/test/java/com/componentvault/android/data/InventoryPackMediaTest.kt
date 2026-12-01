package com.componentvault.android.data

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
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
