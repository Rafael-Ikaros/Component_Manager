package com.componentvault.android.ui.screen

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.data.FilamentRfidData
import com.componentvault.android.data.FilamentRfidTags
import com.componentvault.android.data.InventoryDatabaseHelper
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FilamentDualRfidTest {
    private val first = FilamentRfidData("Bambu Lab", "PLA Basic", "#000000", 1000, "1.75", "AABBCCDD", "Bambu Lab MIFARE Classic")

    @Test fun twoSidesRemainOneSpoolWithOneStockWeight() {
        val draft = FilamentRfidBatchDraft.from(first).bindSecond(first.copy(tagUid = "11223344"))
        assertEquals(listOf("AABBCCDD", "11223344"), draft.tagUids)
        assertEquals("RFID:AABBCCDD", draft.sku)
        assertEquals("1000", draft.initialWeight)
        assertEquals("1000", draft.remainingWeight)
        assertFailsWith<IllegalStateException> { draft.bindSecond(first.copy(tagUid = "55667788")) }
    }

    @Test fun duplicateAndMismatchedSecondTagsAreRejected() {
        val draft = FilamentRfidBatchDraft.from(first)
        assertFailsWith<IllegalArgumentException> { draft.bindSecond(first) }
        assertFailsWith<IllegalArgumentException> { draft.bindSecond(first.copy(tagUid = "11223344", material = "PETG Basic")) }
        assertFailsWith<IllegalArgumentException> { draft.bindSecond(first.copy(tagUid = "11223344", colorHex = "#FFFFFF")) }
    }

    @Test fun userAdjustedWeightsDoNotInvalidateTheOriginalTagIdentity() {
        val draft = FilamentRfidBatchDraft.from(first).copy(initialWeight = "500", remainingWeight = "400")
        val paired = draft.bindSecond(first.copy(tagUid = "11223344"))
        assertEquals("500", paired.initialWeight)
        assertEquals("400", paired.remainingWeight)
        assertEquals(2, paired.tagUids.size)
    }

    @Test fun eitherUidPreventsASecondInventoryEntryAndLegacyUidsStillWork() {
        val context: Application = RuntimeEnvironment.getApplication()
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        try {
            val db = helper.writableDatabase
            db.execSQL("""INSERT INTO filament_inventory(id,brand,material,color_name,initial_weight_g,remaining_weight_g,updated_at,sku,rfid_tag_uids_json)
                VALUES('spool','Bambu Lab','PLA Basic','Black','1000','1000','2026-12-18T00:00:00Z','RFID:AABBCCDD','["AABBCCDD","11223344"]')""")
            for (uid in listOf("AABBCCDD", "11223344")) {
                assertFailsWith<IllegalStateException> { FilamentRfidTags.ensureAvailable(db, listOf(uid)) }
            }
            FilamentRfidTags.ensureAvailable(db, listOf("55667788"))
            assertEquals(setOf("AABBCCDD"), FilamentRfidTags.read(null, "RFID:AABBCCDD", ""))
        } finally { helper.close() }
    }

    @Test fun version18UpgradePreservesTheOldSpoolAndAddsTheBindingColumn() {
        val context: Application = RuntimeEnvironment.getApplication()
        SQLiteDatabase.create(null).use { db ->
            db.execSQL("CREATE TABLE filament_inventory(id TEXT PRIMARY KEY,remaining_weight_g TEXT)")
            db.execSQL("INSERT INTO filament_inventory VALUES('old','750')")
            val helper = InventoryDatabaseHelper(context)
            try { helper.onUpgrade(db, 18, 19) } finally { helper.close() }
            db.rawQuery("SELECT remaining_weight_g,rfid_tag_uids_json FROM filament_inventory WHERE id='old'", null).use {
                assertTrue(it.moveToFirst())
                assertEquals("750", it.getString(0))
                assertTrue(it.isNull(1))
            }
        }
    }
}
