package com.componentvault.android.ui.screen

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import com.componentvault.android.R
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.InventoryRepository
import com.componentvault.android.model.ComponentDraft
import com.componentvault.android.model.ComponentImportCandidate
import com.componentvault.android.model.ComponentImportFieldOrigin
import com.componentvault.android.model.ComponentImportFieldOrigins
import com.componentvault.android.model.ComponentImportSourceType
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.StorageLocationSaveIntent
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.ui.screen.preview.CompactPreviewLayout
import com.componentvault.android.ui.screen.preview.ExpandedPreviewLayout
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class InventoryDraftRecoveryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val saverScope = object : SaverScope { override fun canBeSaved(value: Any) = true }

    private fun awaitModel(model: InventoryViewModel, condition: () -> Boolean) {
        compose.waitUntil(10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            condition() || model.startupFailure != null
        }
        assertNull(model.startupFailure)
    }

    @Test
    fun importedEditorSeedAndLearningOriginSurviveSavedStateRoundTrip() {
        val draft = ComponentDraft(null, "C123", "Part", "IC", "SOT", "", "notes", 3, 1)
        val candidate = ComponentImportCandidate(
            sourceType = ComponentImportSourceType.JlcQr,
            rawPayload = "raw", sourceLabel = "JLC", sku = "C123", name = "Part",
            notes = listOf("source note"),
            fieldOrigins = ComponentImportFieldOrigins(name = ComponentImportFieldOrigin.User),
        )
        val draftSaved = with(ComponentDraftSaver) { with(saverScope) { save(draft) } }!!
        val editDraft = draft.copy(id = "cmp-1", expectedUpdatedAt = "2026-11-13T00:00:00Z")
        val editSaved = with(ComponentDraftSaver) { with(saverScope) { save(editDraft) } }!!
        val candidateSaved = with(ComponentImportCandidateSaver) { with(saverScope) { save(candidate) } }!!
        assertEquals(draft, ComponentDraftSaver.restore(draftSaved))
        assertEquals(editDraft, ComponentDraftSaver.restore(editSaved))
        val oldEditSaved = org.json.JSONObject(editSaved).apply { remove("expectedUpdatedAt") }.toString()
        assertEquals(editDraft.copy(expectedUpdatedAt = null), ComponentDraftSaver.restore(oldEditSaved))
        assertEquals(candidate, ComponentImportCandidateSaver.restore(candidateSaved))
        assertNull(ComponentDraftSaver.restore(with(ComponentDraftSaver) { with(saverScope) { save(null) } }!!))
        assertNull(ComponentImportCandidateSaver.restore(with(ComponentImportCandidateSaver) { with(saverScope) { save(null) } }!!))
    }

    @Test
    fun restoredEditKeepsOpeningVersionAndRemainsAnEditWhenComponentDisappears() {
        val tester = StateRestorationTester(compose)
        val original = ComponentRecord(
            id = "edit-part", sku = "C123", name = "Original", category = "集成电路",
            packageName = "SOT-23", location = "edit-package-sot23", description = "", quantity = 10,
            minStock = 0, updatedAt = "2026-11-13T00:00:00Z", deleted = false,
        )
        val current = mutableStateOf<ComponentRecord?>(original)
        val submitted = mutableListOf<ComponentDraft>()
        val compactMode = InventoryLayoutMode(
            widthClass = InventoryWidthClass.Compact,
            supportsListDetail = false,
            formPresentation = InventoryFormPresentation.FullScreenRoute,
            secondaryPanePresentation = InventorySecondaryPanePresentation.FullScreenRoute,
        )
        tester.setContent {
            val openingVersion = rememberSaveable { original.updatedAt }
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    ComponentEditorRoute(
                        visible = true, scannerVisible = false, existing = current.value,
                        initialDraft = null,
                        availableCategories = listOf("集成电路"),
                        storageLocations = listOf(StorageLocationRecord(
                            id = "edit-package-sot23", name = "集成电路 / SOT-23",
                            updatedAt = "2026-11-13T00:00:00Z", deleted = false,
                        )),
                        layoutMode = compactMode,
                        onDismiss = {}, onSave = { draft, _ -> submitted.add(draft) },
                        onSaveAndGenerateLabel = { draft, _ -> submitted.add(draft) },
                        editingId = original.id, expectedUpdatedAt = openingVersion,
                    )
                }
            }
        }
        compose.onNodeWithText("Original").performTextReplacement("Renamed")
        compose.runOnIdle {
            current.value = original.copy(quantity = 8, updatedAt = "2026-11-13T00:01:00Z")
        }
        tester.emulateSavedInstanceStateRestore()
        compose.runOnIdle { current.value = null }
        compose.onNodeWithText("Renamed").assertTextContains("Renamed")
        compose.onNodeWithText(context.getString(R.string.action_save)).performClick()
        compose.runOnIdle {
            val draft = submitted.single()
            assertEquals(original.id, draft.id)
            assertEquals(original.updatedAt, draft.expectedUpdatedAt)
            assertEquals(original.quantity, draft.quantity)
        }
    }

    @Test
    fun editedFormFieldSurvivesLayoutChangeAndStateRestoration() {
        val tester = StateRestorationTester(compose)
        val compactMode = InventoryLayoutMode(
            widthClass = InventoryWidthClass.Compact,
            supportsListDetail = false,
            formPresentation = InventoryFormPresentation.FullScreenRoute,
            secondaryPanePresentation = InventorySecondaryPanePresentation.FullScreenRoute,
        )
        val dialogMode = InventoryLayoutMode(
            widthClass = InventoryWidthClass.Expanded,
            supportsListDetail = true,
            formPresentation = InventoryFormPresentation.Dialog,
            secondaryPanePresentation = InventorySecondaryPanePresentation.SplitPane,
        )
        val mode = mutableStateOf(compactMode)
        tester.setContent {
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    ComponentEditorRoute(
                        visible = true,
                        scannerVisible = false,
                        existing = null,
                        initialDraft = ComponentDraft(null, "C123", "Seed", "IC", "SOT", "", "", 1, 0),
                        availableCategories = emptyList(),
                        storageLocations = emptyList(),
                        layoutMode = mode.value,
                        onDismiss = {},
                        onSave = { _, _ -> },
                        onSaveAndGenerateLabel = { _, _ -> },
                    )
                }
            }
        }
        compose.onNodeWithText("Seed").performTextReplacement("Edited part")
        compose.runOnIdle { mode.value = dialogMode }
        compose.onNodeWithText("Edited part").assertTextContains("Edited part")
        compose.runOnIdle { mode.value = compactMode }
        compose.onNodeWithText("Edited part").assertTextContains("Edited part")
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Edited part").assertTextContains("Edited part")
    }

    @Test
    fun outboundDraftKeepsItsNoteAcrossFormPresentationAndStateRestoration() {
        val tester = StateRestorationTester(compose)
        val mode = mutableStateOf(CompactPreviewLayout)
        val part = ComponentRecord(
            id = "movement-part", sku = "C123", name = "Test part", category = "IC", packageName = "SOT",
            location = "A", description = "", quantity = 10, minStock = 0, updatedAt = "", deleted = false,
        )
        tester.setContent {
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    MovementEditorSurface(
                        components = listOf(part), selectedComponentId = part.id, layoutMode = mode.value,
                        initialMovementType = "outbound", allowManualComponentSelection = false,
                        onDismiss = {}, onSave = { _, _ -> error("Restore must not submit") },
                    )
                }
            }
        }
        val noteLabel = context.getString(R.string.field_note)
        val fields = compose.onNodeWithTag("component_editor_fields")
        fields.performScrollToNode(hasText(noteLabel))
        compose.onNodeWithText(noteLabel).performTextReplacement("Draft outbound note")
        compose.runOnIdle { mode.value = ExpandedPreviewLayout }
        fields.performScrollToNode(hasText("Draft outbound note"))
        compose.onNodeWithText("Draft outbound note").assertTextContains("Draft outbound note")
        tester.emulateSavedInstanceStateRestore()
        fields.performScrollToNode(hasText("Draft outbound note"))
        compose.onNodeWithText("Draft outbound note").assertTextContains("Draft outbound note")
    }

    @Test
    fun createdImportLocationRefreshesParentInventory() {
        val helper = InventoryDatabaseHelper(context)
        try { context.deleteDatabase(helper.databaseName) } finally { helper.close() }
        val model = InventoryViewModel(context)
        compose.setContent { MaterialTheme { androidx.compose.material3.Text("host") } }
        awaitModel(model) { !model.uiState.isBusy && model.uiState.syncConfiguration.deviceId.isNotEmpty() }
        compose.runOnIdle {
            model.saveStorageLocation("RECOVER-A", "New shelf", StorageLocationSaveIntent.Create)
        }
        awaitModel(model) { model.uiState.inventory.storageLocations.any { it.id == "RECOVER-A" } }
        assertEquals("New shelf", model.uiState.inventory.storageLocations.single { it.id == "RECOVER-A" }.name)
    }

    @Test
    fun savedInventoryFiltersAndSelectionSurviveFirstProjectionAndDeleteUsesItsOwnId() {
        val repository = InventoryRepository(context)
        val ids = runBlocking {
            assertTrue(repository.saveStorageLocation("STATE", "State shelf", StorageLocationSaveIntent.Create).isSuccess)
            (1..2).map { index ->
                repository.saveComponent(ComponentDraft(
                    sku = "C$index", name = "Restore part $index", category = "IC", packageName = "SOT-23",
                    location = "STATE", description = "", quantity = 1, minStock = 3,
                )).entityId!!
            }
        }
        val handle = SavedStateHandle()
        val original = InventoryViewModel(context, handle)
        compose.setContent { MaterialTheme { androidx.compose.material3.Text("host") } }
        awaitModel(original) { original.uiState.inventory.isLoaded }
        compose.runOnIdle {
            original.updateComponentQuery("Restore part")
            original.setLowStockOnly(true)
            original.updateCategoryFilter(original.uiState.inventory.availableCategories.first { it != "待分配分类" })
            original.updateLocationFilter(original.uiState.inventory.list.items.first().location)
            original.updatePackageFilter("SOT-23")
            original.updateSort(com.componentvault.android.model.InventorySortOption.Name)
            original.selectComponent(ids[1])
        }
        val restoredHandle = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
        val restored = InventoryViewModel(context, restoredHandle)
        awaitModel(restored) { restored.uiState.inventory.isLoaded }
        assertEquals(original.uiState.inventory.filters, restored.uiState.inventory.filters)
        assertEquals(ids, restored.uiState.inventory.list.items.map { it.id })
        assertEquals(ids[1], restored.uiState.inventory.detail.component?.id)
        compose.runOnIdle { restored.deleteComponent(ids[0]) }
        awaitModel(restored) { restored.uiState.inventory.list.items.map { it.id } == listOf(ids[1]) }
        assertEquals(ids[1], restored.uiState.inventory.detail.component?.id)
    }

    @Test
    fun legacyLocationRestoresAndNewScanClearsAllOtherFilterConditions() {
        val repository = InventoryRepository(context)
        runBlocking {
            assertTrue(repository.saveStorageLocation("SCAN-A", "Scanner test drawer", StorageLocationSaveIntent.Create).isSuccess)
            assertTrue(repository.saveStorageLocation("0603", "Scanned drawer", StorageLocationSaveIntent.Create).isSuccess)
        }
        val handle = SavedStateHandle(mapOf("inventory_location" to "SCAN-A", "inventory_query" to "retained"))
        val model = InventoryViewModel(context, handle)
        compose.setContent { MaterialTheme { androidx.compose.material3.Text("host") } }
        awaitModel(model) { model.uiState.inventory.isLoaded }
        assertEquals("SCAN-A", model.uiState.inventory.filters.locationId)
        assertEquals("retained", model.uiState.inventory.filters.query)
        assertNull(handle.get<String>("inventory_location"))
        assertEquals("SCAN-A", handle.get<String>("inventory_location_id"))

        compose.runOnIdle {
            model.updatePackageFilter("0603")
            model.setLowStockOnly(true)
            model.focusScannedLocation("0603")
        }
        assertEquals(com.componentvault.android.model.InventoryFiltersUiState(locationId = "0603"), model.uiState.inventory.filters)
        assertEquals("0603", handle.get<String>("inventory_location_id"))
        assertNull(handle.get<String>("inventory_package"))
    }

    @Test
    fun scanReviewRestoresWithoutWritingStockAndDiscardClearsSnapshot() {
        val helper = InventoryDatabaseHelper(context)
        try { context.deleteDatabase(helper.databaseName) } finally { helper.close() }
        val packageLeafId = "recovery-test-package-sot23"
        val treeHelper = InventoryDatabaseHelper(context)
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
                arrayOf(packageLeafId, now),
            )
            db.execSQL(
                "INSERT OR REPLACE INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0)",
                arrayOf(packageLeafId, "集成电路 / SOT-23", now),
            )
        } finally {
            treeHelper.close()
        }
        val repository = InventoryRepository(context)
        runBlocking {
            assertTrue(repository.saveComponent(ComponentDraft(
                sku = "C70565", name = "Existing part", category = "集成电路", packageName = "SOT-23",
                location = packageLeafId, description = "", quantity = 10, minStock = 1,
            )).isSuccess)
        }
        val handle = SavedStateHandle()
        val model = InventoryViewModel(context, handle)
        compose.setContent { MaterialTheme { androidx.compose.material3.Text("host") } }
        awaitModel(model) { model.uiState.availableComponents.any { it.sku == "C70565" } }
        compose.runOnIdle {
            model.openMovementScanner()
            model.resolveMovementComponentFromLabel("cvl2|C70565|Existing%20part|IC|SOT-23|||10")
        }
        awaitModel(model) { model.uiState.movements.batchSession.queuedItems.size == 1 }
        compose.runOnIdle { model.updateMovementBatchItemQuantity(model.uiState.availableComponents.single().id, "2") }
        val snapshot = handle.get<String>("movement_batch_review_draft")!!
        val restoredHandle = SavedStateHandle(mapOf("movement_batch_review_draft" to snapshot))
        val restored = InventoryViewModel(context, restoredHandle)
        awaitModel(restored) { restored.uiState.availableComponents.isNotEmpty() }
        assertEquals("2", restored.uiState.movements.batchSession.queuedItems.single().quantityText)
        assertEquals(10, runBlocking { repository.loadComponents().single().quantity })
        compose.runOnIdle { restored.discardMovementBatchSession() }
        assertNull(restoredHandle.get<String>("movement_batch_review_draft"))

        val committedHandle = SavedStateHandle(mapOf("movement_batch_review_draft" to snapshot))
        val committed = InventoryViewModel(context, committedHandle)
        awaitModel(committed) { committed.uiState.availableComponents.isNotEmpty() }
        compose.runOnIdle { committed.commitMovementBatch() }
        awaitModel(committed) { committed.uiState.availableComponents.single().quantity == 12 }
        assertNull(committedHandle.get<String>("movement_batch_review_draft"))
        assertEquals(12, runBlocking { repository.loadComponents().single().quantity })
    }
}
