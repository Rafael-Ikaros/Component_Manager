package com.componentvault.android.ui.screen

import android.app.Application
import android.content.ContentValues
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.model.StorageLocationRecord
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ImportLocationPickerUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun showsSecondLevelPackageNamesAndReturnsStablePackageId() {
        val context: Application = RuntimeEnvironment.getApplication()
        val oldHelper = InventoryDatabaseHelper(context)
        oldHelper.close()
        context.deleteDatabase(oldHelper.databaseName)

        val helper = InventoryDatabaseHelper(context)
        helper.writableDatabase.insertOrThrow(
            "inventory_groups",
            null,
            ContentValues().apply {
                put("id", "lcsc-root-resistor")
                put("inventory_type", "component")
                put("parent_id", "lcsc-component-library")
                put("name", "电阻")
                put("source", "custom")
                put("source_key", "resistor")
                put("sort_order", 0)
                put("updated_at", "2026-11-29T00:00:00Z")
                put("deleted", 0)
            },
        )
        helper.writableDatabase.insertOrThrow(
            "inventory_groups",
            null,
            ContentValues().apply {
                put("id", "LOC-ABC")
                put("inventory_type", "component")
                put("parent_id", "lcsc-root-resistor")
                put("name", "电阻抽屉")
                put("source", "custom")
                put("source_key", "test-package:LOC-ABC")
                put("sort_order", 0)
                put("updated_at", "2026-11-29T00:00:00Z")
                put("deleted", 0)
            },
        )
        helper.close()

        // A first-level component type may still exist in legacy location data,
        // but the picker must expose only second-level package nodes.
        val locations = listOf(
            StorageLocationRecord("LOC-ABC", "电阻抽屉", "2026-11-29T00:00:00Z"),
            StorageLocationRecord("lcsc-root-resistor", "电阻类型", "2026-11-29T00:00:00Z"),
        )
        val selectedId = mutableStateOf("")
        compose.setContent {
            MaterialTheme {
                ImportLocationPicker(
                    value = selectedId.value,
                    onValueChange = { selectedId.value = it },
                    storageLocations = locations,
                )
            }
        }

        // Locate the control by a stable semantic test tag, not by the old
        // placeholder text that was removed from the inventory UI.
        compose.onNodeWithTag("component_package_picker").assertIsDisplayed().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("component_package_option_LOC-ABC").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(
            0,
            compose.onAllNodesWithText("电阻类型").fetchSemanticsNodes().size,
            "First-level component types must not be offered as package choices.",
        )
        compose.onNodeWithText("电阻抽屉").assertIsDisplayed()
        compose.onNodeWithTag("component_package_option_LOC-ABC").performClick()
        compose.runOnIdle { assertEquals("LOC-ABC", selectedId.value) }
        compose.onNodeWithTag("component_package_picker").assertIsDisplayed()
        compose.onNodeWithText("电阻抽屉").assertIsDisplayed()
    }
}
