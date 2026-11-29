package com.componentvault.android.ui.screen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.componentvault.android.R
import com.componentvault.android.data.*
import com.componentvault.android.model.AppPreferences
import com.componentvault.android.model.SyncConfiguration
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class InventoryNavigationUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun systemBackFromMainSettingsReturnsToInventory() {
        val model = InventoryViewModel(context)
        compose.setContent { MaterialTheme { ComponentVaultApp(model) } }
        compose.onNodeWithContentDescription(context.getString(R.string.destination_settings), useUnmergedTree = true).performClick()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(context.getString(R.string.search_components_placeholder)).assertIsDisplayed()
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun importMenuOffersBatchWithoutMaintenanceEntries() {
        compose.setContent {
            MaterialTheme {
                AddComponentEntrySheet({}, {}, {}, {})
            }
        }
        compose.onNodeWithText(context.getString(R.string.import_menu_batch)).assertExists()
        compose.onNodeWithText(context.getString(R.string.settings_locations_title)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.backup_title)).assertDoesNotExist()
    }

    @Test
    fun systemBackFromBackupReturnsToParentWithoutFinishingActivity() {
        val visible = mutableStateOf(true)
        val model = InventoryViewModel(context)
        compose.setContent {
            MaterialTheme {
                if (visible.value) InventoryBackupScreen(model) { visible.value = false }
                else Text("Settings parent")
            }
        }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Settings parent").assertIsDisplayed()
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun systemBackFromLocationsReturnsToParentWithoutFinishingActivity() {
        val visible = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                if (visible.value) StorageLocationsScreen(emptyList(), { visible.value = false }, { _, _, _, _ -> }, { _, _ -> })
                else Text("Settings parent")
            }
        }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Settings parent").assertIsDisplayed()
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun hundredPackageDraftCanScrollToLastEntryAndEditIt() {
        val helper = InventoryDatabaseHelper(context)
        try { context.deleteDatabase(helper.databaseName) } finally { helper.close() }
        val treeHelper = InventoryDatabaseHelper(context)
        val packageLocationId = "navigation-test-package-sot23"
        try {
            val db = treeHelper.writableDatabase
            val now = "2026-11-29T00:00:00Z"
            db.execSQL(
                "INSERT OR REPLACE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) " +
                    "VALUES('lcsc-root-ic','component','lcsc-component-library','IC','custom','ic',0,?,0)",
                arrayOf(now),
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
            treeHelper.close()
        }
        val rows = (1..100).map { index ->
            BatchJlcRow(
                id = UUID.nameUUIDFromBytes("package-$index".toByteArray()).toString(),
                raw = "package-$index", status = BatchJlcStatus.Ready,
                sku = "C$index", name = "Part $index", category = "集成电路", packageName = "SOT-23",
                quantityText = "1", location = packageLocationId,
            )
        }
        BatchJlcDraftStore(context).save(BatchJlcDraft(rows = rows))
        compose.setContent {
            MaterialTheme {
                BatchJlcInboundScreen(
                    appPreferences = AppPreferences(),
                    syncConfiguration = SyncConfiguration("", "", "", false, "", ""),
                    onDismiss = {},
                    onCommitted = {},
                )
            }
        }
        val pendingTitle = context.getString(R.string.batch_tab_pending, rows.size)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(pendingTitle).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(pendingTitle).performClick()
        val editTag = "batch_edit_${rows.last().id}"
        compose.onNodeWithTag("batch_inbound_list").performScrollToNode(hasTestTag(editTag))
        compose.onNodeWithTag(editTag).assertIsDisplayed().performClick()
        compose.onNodeWithText(context.getString(R.string.field_package)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.action_save)).assertIsDisplayed()
    }
}
