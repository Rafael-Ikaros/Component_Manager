package com.componentvault.android.ui.screen

import android.app.Application
import android.content.ContentValues
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.componentvault.android.R
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.WarehouseTreeRepository
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TypedWarehouseLocationsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val now = "2026-12-20T00:00:00.000Z"

    private fun seedRoots(helper: InventoryDatabaseHelper) {
        val db = helper.writableDatabase
        db.execSQL(
            """INSERT OR IGNORE INTO inventory_groups
               (id, inventory_type, parent_id, name, source, source_key, sort_order, updated_at, deleted)
               VALUES (?, 'misc', NULL, '耗材仓库', 'builtin', 'filament-warehouse-root', 0, ?, 0)""",
            arrayOf(WarehouseTreeRepository.FILAMENT_ROOT_ID, now),
        )
        db.execSQL(
            """INSERT OR IGNORE INTO inventory_groups
               (id, inventory_type, parent_id, name, source, source_key, sort_order, updated_at, deleted)
               VALUES (?, 'misc', NULL, '零件仓库', 'builtin', 'misc-warehouse-root', 0, ?, 0)""",
            arrayOf(WarehouseTreeRepository.PARTS_ROOT_ID, now),
        )
    }

    @Test
    fun renameTypedLocationValidatesTrimsAndUpdatesFilamentMaterial() {
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        try {
            seedRoots(helper)
            val db = helper.writableDatabase
            val brandId = WarehouseTreeRepository.createMiscGroup(
                db, WarehouseTreeRepository.FILAMENT_ROOT_ID, WarehouseTreeRepository.FILAMENT_ROOT_ID, "Bambu",
            )
            val materialId = WarehouseTreeRepository.createMiscGroup(
                db, WarehouseTreeRepository.FILAMENT_ROOT_ID, brandId, "PLA",
            )
            db.insertOrThrow("filament_inventory", null, ContentValues().apply {
                put("id", "fil-1")
                put("material", "PLA")
                put("brand", "Bambu")
                put("color_name", "Black")
                put("initial_weight_g", "1000")
                put("remaining_weight_g", "750")
                put("group_id", materialId)
                put("updated_at", now)
                put("deleted", 0)
            })

            assertFailsWith<IllegalArgumentException> {
                WarehouseTreeRepository.renameTypedLocation(db, WarehouseTreeRepository.FILAMENT_ROOT_ID, materialId, "   ")
            }
            assertFailsWith<IllegalArgumentException> {
                WarehouseTreeRepository.renameTypedLocation(
                    db, WarehouseTreeRepository.FILAMENT_ROOT_ID, materialId, "X".repeat(201),
                )
            }

            WarehouseTreeRepository.renameTypedLocation(
                db, WarehouseTreeRepository.FILAMENT_ROOT_ID, materialId, "  PLA Basic  ",
            )

            val groupName = db.rawQuery("SELECT name FROM inventory_groups WHERE id=?", arrayOf(materialId)).use {
                it.moveToFirst(); it.getString(0)
            }
            val filamentMaterial = db.rawQuery("SELECT material FROM filament_inventory WHERE id='fil-1'", null).use {
                it.moveToFirst(); it.getString(0)
            }
            val queuedFilament = db.rawQuery(
                "SELECT COUNT(*) FROM sync_queue WHERE entity_type='filament' AND entity_id='fil-1'",
                null,
            ).use { it.moveToFirst(); it.getInt(0) }

            assertEquals("PLA Basic", groupName)
            assertEquals("PLA Basic", filamentMaterial)
            assertEquals(1, queuedFilament)
        } finally {
            helper.close()
        }
    }

    @Test
    fun locationsHasStockUsesExistsSafelyAndPreservesMigratedPartsConstraint() {
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        try {
            seedRoots(helper)
            val db = helper.writableDatabase
            val brandId = WarehouseTreeRepository.createMiscGroup(
                db, WarehouseTreeRepository.FILAMENT_ROOT_ID, WarehouseTreeRepository.FILAMENT_ROOT_ID, "eSUN",
            )
            val stockedId = WarehouseTreeRepository.createMiscGroup(
                db, WarehouseTreeRepository.FILAMENT_ROOT_ID, brandId, "PLA+",
            )
            val emptyId = WarehouseTreeRepository.createMiscGroup(
                db, WarehouseTreeRepository.FILAMENT_ROOT_ID, brandId, "ABS",
            )
            db.insertOrThrow("filament_inventory", null, ContentValues().apply {
                put("id", "fil-stocked")
                put("material", "PLA+")
                put("brand", "eSUN")
                put("color_name", "White")
                put("initial_weight_g", "1000")
                put("remaining_weight_g", "250")
                put("group_id", stockedId)
                put("updated_at", now)
                put("deleted", 0)
            })
            db.insertOrThrow("filament_inventory", null, ContentValues().apply {
                put("id", "fil-empty")
                put("material", "ABS")
                put("brand", "eSUN")
                put("color_name", "Gray")
                put("initial_weight_g", "1000")
                put("remaining_weight_g", "0")
                put("group_id", emptyId)
                put("updated_at", now)
                put("deleted", 0)
            })
            // NULL group_id must not interfere with EXISTS stock check.
            db.insertOrThrow("filament_inventory", null, ContentValues().apply {
                put("id", "fil-null-group")
                put("material", "PETG")
                put("brand", "Other")
                put("color_name", "Clear")
                put("initial_weight_g", "1000")
                put("remaining_weight_g", "800")
                putNull("group_id")
                put("updated_at", now)
                put("deleted", 0)
            })

            val locations = WarehouseTreeRepository.locations(db, WarehouseTreeRepository.FILAMENT_ROOT_ID)
                .associateBy { it.group.id }
            assertTrue(locations.getValue(stockedId).hasStock)
            assertFalse(locations.getValue(emptyId).hasStock)

            // Migrated parts-location:* nodes remain direct selectable leaves and cannot accept child categories.
            val migratedId = WarehouseTreeRepository.createMigratedPartsLocation(db, "SHELF-M1", "M1 (SHELF-M1)")
            assertTrue(WarehouseTreeRepository.isSelectableLeaf(db, WarehouseTreeRepository.PARTS_ROOT_ID, migratedId))
            assertFailsWith<IllegalArgumentException> {
                WarehouseTreeRepository.createMiscGroup(db, WarehouseTreeRepository.PARTS_ROOT_ID, migratedId, "Illegal Child")
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun creatingEmptyFilamentLocationImmediatelyRevealsNewLocationInList() {
        context.deleteDatabase("component-vault.db")
        val helper = InventoryDatabaseHelper(context)
        try {
            seedRoots(helper)
        } finally {
            helper.close()
        }

        composeRule.setContent {
            MaterialTheme {
                TypedWarehouseLocationsScreen(
                    rootId = WarehouseTreeRepository.FILAMENT_ROOT_ID,
                    onDismiss = {},
                    tabs = {},
                    onPrintLabel = { _, _ -> },
                )
            }
        }

        val emptyText = composeRule.activity.getString(R.string.warehouse_management_filament_empty)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(emptyText).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("locations_add").performClick()
        composeRule.onNodeWithTag("typed_location_parent_name").performTextInput("CustomBrand")
        composeRule.onNodeWithTag("typed_location_name").performTextInput("PETG-HF")
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.action_save)).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("locations_search").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("locations_list").performScrollToNode(hasText("CustomBrand"))
        composeRule.onNodeWithText("CustomBrand").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("locations_list").performScrollToNode(hasText("PETG-HF"))
        composeRule.onNodeWithText("PETG-HF").assertIsDisplayed()
    }
}
