package com.componentvault.android.ui.screen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipe
import com.componentvault.android.R
import com.componentvault.android.data.InventoryRepository
import com.componentvault.android.model.StorageLocationSaveIntent
import kotlinx.coroutines.runBlocking
import com.componentvault.android.model.ComponentAllocationRecord
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.ComponentDraft
import com.componentvault.android.model.InventoryDetailUiState
import com.componentvault.android.model.InventoryFiltersUiState
import com.componentvault.android.model.InventoryListItemUiState
import com.componentvault.android.model.InventoryListUiState
import com.componentvault.android.model.InventoryScreenUiState
import com.componentvault.android.model.MovementEntryDraft
import com.componentvault.android.model.OperationResult
import com.componentvault.android.model.StorageLocationRecord
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class InventoryInteractionUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Application get() = RuntimeEnvironment.getApplication()

    private fun setInventoryContent(content: @Composable () -> Unit) {
        compose.setContent {
            ProvideComponentVaultStrings(runtimeComponentVaultStrings()) { content() }
        }
    }

    private val item = InventoryListItemUiState(
        id = "part-1",
        name = "Ceramic capacitor",
        sku = "C-100",
        category = "Capacitor",
        packageName = "0603",
        location = "A",
        quantity = 10,
        minStock = 1,
        isLowStock = false,
        updatedAt = "2026-09-27T00:00:00Z",
    )

    @Test
    fun locationDisplayUsesNameAndKeepsLegacyFallback() {
        val locations = listOf(StorageLocationRecord("LOC-ABC", "电阻抽屉", item.updatedAt))
        assertEquals("电阻抽屉", displayLocationName("LOC-ABC", locations, "未配置"))
        assertEquals("LOC-MISSING", displayLocationName("LOC-MISSING", locations, "未配置"))
        assertEquals("未配置", displayLocationName("", locations, "未配置"))
    }

    @Test
    fun inventoryCardShowsLocationNameInsteadOfInternalId() {
        val locations = listOf(StorageLocationRecord("LOC-ABC", "电阻抽屉", item.updatedAt))
        setInventoryContent {
            MaterialTheme {
                InventoryListRow(item.copy(location = "LOC-ABC"), selected = false,
                    onClick = {}, storageLocations = locations)
            }
        }
        compose.onNodeWithText("电阻抽屉").assertIsDisplayed()
        compose.onNodeWithText("LOC-ABC").assertDoesNotExist()
    }

    @Test
    fun detailShowsStoredCapacitanceAndVoltageInBasicInformation() {
        val component = ComponentRecord(id = item.id, sku = item.sku, name = "Maker C0603",
            category = "电容", packageName = "0603", location = "A",
            description = "参数：容量：100nF\n参数：耐压：50V", quantity = 10,
            minStock = 1, updatedAt = item.updatedAt, deleted = false)
        setInventoryContent {
            MaterialTheme {
                InventoryDetailPane(InventoryDetailUiState(component = component),
                    onEditComponent = {}, onGenerateLabel = {}, onRequestDeleteComponent = {},
                    onRecordMovement = {})
            }
        }
        val capacitanceLabel = context.getString(R.string.inventory_param_capacitance)
        compose.onNodeWithTag("inventory_detail_list").performScrollToNode(hasText(capacitanceLabel))
        compose.onNodeWithText(capacitanceLabel)
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("100nF").performScrollTo().assertIsDisplayed()
        val voltageLabel = context.getString(R.string.inventory_param_voltage)
        compose.onNodeWithTag("inventory_detail_list").performScrollToNode(hasText(voltageLabel))
        compose.onNodeWithText(voltageLabel)
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("50V").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun swipeRevealsFourBoundedActionsAndTapOrRightSwipeCloses() {
        var opens = 0
        var inbound = 0
        var outbound = 0
        var transfers = 0
        var deletes = 0
        setInventoryContent {
            MaterialTheme {
                InventoryListRow(item, selected = false, onClick = { opens++ },
                    onInbound = { inbound++ }, onOutbound = { outbound++ },
                    onTransfer = { transfers++ }, onDelete = { deletes++ })
            }
        }
        val card = compose.onNodeWithTag("inventory_reveal_card")
        compose.onNodeWithTag("inventory_quick_actions").assertDoesNotExist()
        val closedBounds = card.getUnclippedBoundsInRoot()
        val closedLeft = closedBounds.left
        card.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        val openLeft = card.getUnclippedBoundsInRoot().left
        val actionBounds = compose.onNodeWithTag("inventory_quick_actions").getUnclippedBoundsInRoot()
        val actionWidth = actionBounds.right - actionBounds.left
        assertTrue(abs(((closedLeft - openLeft) - actionWidth).value) < 2f,
            "Card shift ${closedLeft - openLeft} must equal action width $actionWidth")
        card.assertIsDisplayed()
        val remainingCardWidth = closedBounds.right - closedBounds.left - actionWidth
        assertTrue(remainingCardWidth.value >= 47.5f,
            "Visible card remainder $remainingCardWidth must be at least 48dp (pixel tolerance)")
        listOf("inventory_quick_inbound", "inventory_quick_outbound",
            "inventory_quick_transfer", "inventory_quick_delete").forEach {
            val button = compose.onNodeWithTag(it).assertIsDisplayed().getUnclippedBoundsInRoot()
            val buttonWidth = button.right - button.left
            assertTrue(buttonWidth.value >= 47.5f,
                "$it touch width $buttonWidth must be at least 48dp (pixel tolerance)")
        }
        compose.runOnIdle { assertEquals(listOf(0, 0, 0, 0), listOf(inbound, outbound, transfers, deletes)) }

        card.performTouchInput { click(Offset(width - 16f, center.y)) }
        compose.waitForIdle()
        val afterTapLeft = card.getUnclippedBoundsInRoot().left
        assertTrue(abs((afterTapLeft - closedLeft).value) < 2f,
            "Tap-close card left $afterTapLeft must return to $closedLeft")
        compose.onNodeWithTag("inventory_quick_actions").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, opens) }

        card.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        val closeDragPx = actionWidth.value * context.resources.displayMetrics.density * 0.75f
        card.performTouchInput {
            val start = Offset(width - 16f, center.y)
            swipe(start, start.copy(x = start.x + closeDragPx), 300L)
        }
        compose.waitForIdle()
        val afterRightSwipeLeft = card.getUnclippedBoundsInRoot().left
        assertTrue(abs((afterRightSwipeLeft - closedLeft).value) < 2f,
            "Right-swipe-close card left $afterRightSwipeLeft must return to $closedLeft")
        card.performTouchInput { swipeLeft() }
        compose.onNodeWithTag("inventory_quick_inbound").performClick()
        compose.runOnIdle {
            assertEquals(1, inbound)
            assertEquals(listOf(0, 0, 0), listOf(outbound, transfers, deletes))
            assertEquals(0, opens)
        }
    }

    @Test
    fun selectionModeHasNoSwipeActions() {
        setInventoryContent {
            MaterialTheme {
                InventoryListRow(item, selected = true, selectionMode = true,
                    onClick = {}, onInbound = {}, onOutbound = {}, onTransfer = {}, onDelete = {})
            }
        }
        compose.onNodeWithTag("inventory_quick_actions").assertDoesNotExist()
        compose.onNodeWithText(item.name).assertIsDisplayed()
    }

    @Test
    fun quickActionsOpenFormsDirectlyAndDeleteUsesExistingCallback() {
        var deletedId: String? = null
        setInventoryContent {
            MaterialTheme {
                InventoryContent(
                    contentPadding = PaddingValues(),
                    uiState = InventoryScreenUiState(
                        list = InventoryListUiState(items = listOf(item)),
                        storageLocations = listOf(StorageLocationRecord("A", "Shelf A", ""),
                            StorageLocationRecord("B", "Shelf B", "")),
                        allocations = listOf(ComponentAllocationRecord(item.id, "A", "Shelf A", 10)),
                    ),
                    statusMessage = "", layoutMode = compactMode,
                    onQueryChange = {}, onStockFilterChange = {}, onCategoryChange = {},
                    onLocationChange = {}, onSortChange = {}, onSelectComponent = {},
                    onOpenComponentDetail = {}, onImportComponent = {}, onGenerateLabel = {},
                    onEditComponent = {}, onRequestDeleteComponent = { deletedId = it },
                    onRecordMovement = {},
                    onQuickMovement = { _, _ -> },
                    onBatchTransfer = { _, _, _, _ -> },
                )
            }
        }
        val card = compose.onNodeWithTag("inventory_reveal_card")
        card.performTouchInput { swipeLeft() }
        compose.onNodeWithTag("inventory_quick_inbound").performClick()
        compose.onNodeWithText(item.name + " · " + item.sku)
            .assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.action_cancel)).performClick()

        card.performTouchInput { swipeLeft() }
        compose.onNodeWithTag("inventory_quick_outbound").performClick()
        compose.onNodeWithText(item.name + " · " + item.sku)
            .assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.action_cancel)).performClick()

        card.performTouchInput { swipeLeft() }
        compose.onNodeWithTag("inventory_quick_transfer").performClick()
        compose.onNodeWithText(context.getString(R.string.inventory_quick_transfer)).assertIsDisplayed()
        compose.onNodeWithTag("inventory_quick_transfer_sku").assertTextEquals(item.sku).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.batch_transfer_count, 1)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.action_cancel)).performClick()

        card.performTouchInput { swipeLeft() }
        compose.onNodeWithTag("inventory_quick_delete").performClick()
        compose.runOnIdle { assertEquals(item.id, deletedId) }
    }
    @Test
    fun quickStockFormKeepsInputOnFailureAndBlocksDuplicateSubmit() {
        var draft: MovementEntryDraft? = null
        var completion: ((OperationResult) -> Unit)? = null
        var dismissals = 0
        var submits = 0
        setInventoryContent {
            MaterialTheme {
                QuickStockActionDialog(item, inbound = true, allocations = emptyList(),
                    locations = listOf(StorageLocationRecord("A", "Shelf A", "")),
                    onDismiss = { dismissals++ }, onSubmit = { submitted, callback ->
                        submits++; draft = submitted; completion = callback
                    })
            }
        }
        compose.onNodeWithTag("quick_quantity").performTextReplacement("3")
        compose.onNodeWithText("购买总金额（CNY）").performScrollTo().performTextReplacement("1.25")
        compose.onNodeWithTag("quick_submit").performClick()
        compose.runOnIdle { assertEquals(0, submits) }
        compose.onNodeWithTag("quick_confirm").performClick()
        compose.runOnIdle {
            assertEquals("inbound", draft?.movementType)
            assertEquals(item.id, draft?.componentId)
            assertEquals("A", draft?.locationId)
            assertEquals(3, draft?.quantity)
            assertEquals("1.25", draft?.purchaseAmount)
            assertEquals(1, submits)
            assertEquals(0, dismissals)
        }
        compose.onNodeWithTag("quick_confirm").assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.prototype_movement_modify)).assertIsNotEnabled()
        compose.runOnIdle { completion?.invoke(OperationResult(false, "temporary failure")) }
        compose.onNodeWithText("temporary failure").assertIsDisplayed()
        compose.onNodeWithText("购买总金额（CNY）").performScrollTo().assertTextContains("1.25")
        assertEquals("3", compose.onNodeWithTag("quick_quantity")
            .fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithTag("quick_submit").performClick()
        compose.onNodeWithTag("quick_confirm").performClick()
        compose.runOnIdle { completion?.invoke(OperationResult(true, "saved")) }
        compose.runOnIdle { assertEquals(1, dismissals) }
    }

    @Test
    fun quickStockRejectsInvalidAmountWithoutSubmittingOrLosingInput() {
        var submissions = 0
        setInventoryContent {
            MaterialTheme {
                QuickStockActionDialog(item, inbound = true,
                    allocations = listOf(ComponentAllocationRecord(item.id,"A","Shelf A",2)),
                    locations = listOf(StorageLocationRecord("A","Shelf A","")),
                    onDismiss = {}, onSubmit = { _, _ -> submissions++ })
            }
        }
        compose.onNodeWithTag("quick_quantity").performTextReplacement("4")
        compose.onNodeWithText("购买总金额（CNY）").performScrollTo().performTextReplacement("-1")
        compose.onNodeWithTag("quick_submit").performClick()
        compose.onNodeWithText("金额必须使用十进制数字。").assertIsDisplayed()
        compose.onNodeWithTag("quick_submit").assertIsEnabled()
        compose.onNodeWithText("购买总金额（CNY）").performScrollTo().assertTextContains("-1")
        compose.runOnIdle { assertEquals(0,submissions) }
    }

    @Test
    fun quickOutboundRejectsMoreThanSourceAllocation() {
        var submitted = false
        setInventoryContent {
            MaterialTheme {
                QuickStockActionDialog(item, inbound = false,
                    allocations = listOf(ComponentAllocationRecord(item.id, "A", "Shelf A", 2)),
                    locations = listOf(StorageLocationRecord("A", "Shelf A", "")),
                    onDismiss = {}, onSubmit = { _, _ -> submitted = true })
            }
        }
        compose.onNodeWithTag("quick_quantity").performTextReplacement("3")
        compose.onNodeWithText(context.getString(R.string.inventory_quick_exceeds_stock)).assertIsDisplayed()
        compose.onNodeWithTag("quick_submit").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(false, submitted) }
    }

    @Test
    fun manualOutboundUsesStockedLocationAndKeepsSourceWhenBalanceChanges() {
        val part = ComponentRecord(item.id, item.sku, item.name, item.category, item.packageName,
            "A", "", 103, 0, item.updatedAt, false)
        val allocations = mutableStateOf(listOf(
            ComponentAllocationRecord(part.id, "B", "Shelf B", 103),
            ComponentAllocationRecord("other", "A", "Shelf A", 5),
        ))
        var submitted: MovementEntryDraft? = null
        var complete: ((OperationResult) -> Unit)? = null
        setInventoryContent {
            MaterialTheme {
                MovementEditorSurface(
                    components = listOf(part),
                    selectedComponentId = part.id,
                    layoutMode = compactMode,
                    storageLocations = listOf(StorageLocationRecord("A", "Shelf A", ""),
                        StorageLocationRecord("B", "Shelf B", "")),
                    allocations = allocations.value,
                    onDismiss = {},
                    onSave = { draft, result -> submitted = draft; complete = result },
                )
            }
        }
        val save = context.getString(R.string.prototype_movement_review)
        val outbound = context.getString(R.string.movement_type_outbound)
        compose.onNodeWithText(save).assertIsEnabled()
        compose.onNodeWithTag("component_editor_fields").performScrollToNode(hasText("Shelf A"))
        compose.onNodeWithText("Shelf A").assertIsDisplayed()
        compose.onNodeWithTag("component_editor_fields").performScrollToNode(hasText(outbound))
        compose.onNodeWithText(outbound).performClick()
        val stockedLocation = context.getString(R.string.movement_location_with_stock, "Shelf B", 103)
        compose.onNodeWithTag("component_editor_fields").performScrollToNode(hasText(stockedLocation))
        compose.onNodeWithText(stockedLocation).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText(context.getString(R.string.field_quantity)))
            .performScrollTo().performTextReplacement("2")
        compose.onNodeWithText(save).performClick()
        compose.runOnIdle { assertEquals(null, submitted) }
        compose.onNodeWithText(context.getString(R.string.prototype_movement_confirm_action, outbound)).performClick()
        compose.runOnIdle {
            assertEquals("B", submitted?.locationId)
            assertEquals(2, submitted?.quantity)
            allocations.value = listOf(ComponentAllocationRecord(part.id, "A", "Shelf A", 103))
            complete?.invoke(OperationResult(false,
                context.getString(R.string.movement_source_stock_insufficient, 0, 2)))
        }
        compose.onNodeWithText(context.getString(R.string.movement_location_with_stock, "Shelf B", 0))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.movement_source_stock_insufficient, 0, 2))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(save).assertIsNotEnabled()
    }

    @Test
    fun manualTransferReviewsBothLocationBalancesBeforeSaving() {
        val part = ComponentRecord(item.id, item.sku, item.name, item.category, item.packageName,
            "B", "", 23, 0, item.updatedAt, false)
        setInventoryContent {
            MaterialTheme {
                MovementEditorSurface(
                    components = listOf(part),
                    selectedComponentId = part.id,
                    layoutMode = compactMode,
                    initialMovementType = "transfer",
                    storageLocations = listOf(StorageLocationRecord("A", "Shelf A", ""),
                        StorageLocationRecord("B", "Shelf B", "")),
                    allocations = listOf(ComponentAllocationRecord(part.id, "A", "Shelf A", 4),
                        ComponentAllocationRecord(part.id, "B", "Shelf B", 19)),
                    onDismiss = {},
                    onSave = { _, _ -> error("Review must not save a movement") },
                )
            }
        }
        val fields = compose.onNodeWithTag("component_editor_fields")
        val choose = context.getString(R.string.importer_select_location)
        fields.performScrollToNode(hasText(choose))
        compose.onNodeWithText(choose).performClick()
        compose.onNodeWithText("Shelf A").performClick()
        compose.onNode(hasSetTextAction() and hasText(context.getString(R.string.field_quantity)))
            .performScrollTo().performTextReplacement("2")
        compose.onNodeWithText(context.getString(R.string.prototype_movement_review)).performClick()
        listOf("Shelf B\n19 → 17", "Shelf A\n4 → 6", "23 → 23").forEach { line ->
            fields.performScrollToNode(hasText(line))
            compose.onNodeWithText(line).assertIsDisplayed()
        }
        val confirm = context.getString(R.string.prototype_movement_confirm_action,
            context.getString(R.string.movement_type_transfer))
        compose.onNodeWithText(confirm).assertIsEnabled()
        compose.onNodeWithText(context.getString(R.string.prototype_movement_modify)).performClick()
        compose.onNodeWithText("Shelf A").assertExists()
    }

    @Test
    fun manualTransferDefaultsToSourceStockUntilUserSetsQuantity() {
        val part = ComponentRecord(item.id, item.sku, item.name, item.category, item.packageName,
            "A", "", 23, 0, item.updatedAt, false)
        val from = listOf(StorageLocationRecord("A", "Shelf A", ""), StorageLocationRecord("B", "Shelf B", ""))
        setInventoryContent {
            MaterialTheme {
                MovementEditorSurface(
                    components = listOf(part), selectedComponentId = part.id, layoutMode = compactMode,
                    initialMovementType = "transfer", storageLocations = from,
                    allocations = listOf(ComponentAllocationRecord(part.id, "A", "Shelf A", 4),
                        ComponentAllocationRecord(part.id, "B", "Shelf B", 19)),
                    onDismiss = {}, onSave = { _, _ -> error("This case does not submit a movement") },
                )
            }
        }
        val fields = compose.onNodeWithTag("component_editor_fields")
        val quantity = compose.onNode(hasSetTextAction() and hasText(context.getString(R.string.field_quantity)))
        fun assertQuantity(value: String) {
            fields.performScrollToNode(hasSetTextAction() and hasText(context.getString(R.string.field_quantity)))
            quantity.assertTextContains(value)
        }
        fun changeSource(previous: String, previousStock: Int, next: String, nextStock: Int) {
            val current = context.getString(R.string.movement_location_with_stock, previous, previousStock)
            fields.performScrollToNode(hasText(current))
            compose.onNodeWithText(current).performClick()
            compose.onNodeWithText(context.getString(R.string.movement_location_with_stock, next, nextStock)).performClick()
        }

        assertQuantity("4")
        changeSource("Shelf A", 4, "Shelf B", 19)
        assertQuantity("19")

        fields.performScrollToNode(hasTestTag("transfer_qty_one"))
        compose.onNodeWithTag("transfer_qty_one").performClick()
        assertQuantity("1")
        changeSource("Shelf B", 19, "Shelf A", 4)
        assertQuantity("1")

        fields.performScrollToNode(hasTestTag("transfer_qty_all"))
        compose.onNodeWithTag("transfer_qty_all").performClick()
        assertQuantity("4")
        quantity.performTextReplacement("2")
        changeSource("Shelf A", 4, "Shelf B", 19)
        assertQuantity("2")
    }

    @Test
    fun searchStaysInlineAndResultsRemainVisibleWhileTyping() {
        val query = mutableStateOf("")
        setInventoryContent {
            MaterialTheme {
                InventoryContent(
                    contentPadding = PaddingValues(),
                    uiState = InventoryScreenUiState(
                        filters = InventoryFiltersUiState(query = query.value),
                        list = InventoryListUiState(items = listOf(item)),
                    ),
                    statusMessage = "",
                    layoutMode = compactMode,
                    onQueryChange = { query.value = it },
                    onStockFilterChange = {},
                    onCategoryChange = {},
                    onLocationChange = {},
                    onSortChange = {},
                    onSelectComponent = {},
                    onOpenComponentDetail = {},
                    onImportComponent = {},
                    onGenerateLabel = {},
                    onEditComponent = {},
                    onRequestDeleteComponent = {},
                    onRecordMovement = {},
                )
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("Ceramic")
        compose.onNodeWithText(item.name).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.inventory_ui_clear_search)).performClick()
        compose.runOnIdle { assertEquals("", query.value) }
    }

    @Test
    fun selectionShowsTransferOnlyAfterAnItemIsSelected() {
        setInventoryContent {
            MaterialTheme {
                InventoryContent(
                    contentPadding = PaddingValues(),
                    uiState = InventoryScreenUiState(list = InventoryListUiState(items = listOf(item))),
                    statusMessage = "",
                    layoutMode = compactMode,
                    onQueryChange = {},
                    onStockFilterChange = {},
                    onCategoryChange = {},
                    onLocationChange = {},
                    onSortChange = {},
                    onSelectComponent = {},
                    onOpenComponentDetail = {},
                    onImportComponent = {},
                    onGenerateLabel = {},
                    onEditComponent = {},
                    onRequestDeleteComponent = {},
                    onRecordMovement = {},
                    onBatchTransfer = { _, _, _, _ -> },
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.batch_transfer_select)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.inventory_ui_select)).performClick()
        compose.onNodeWithText(context.getString(R.string.batch_transfer_select)).assertExists()
        compose.onNodeWithText(item.name).performClick()
        compose.onNodeWithText(context.getString(R.string.batch_transfer_selected_count, 1)).assertExists()
        compose.onNodeWithText(context.getString(R.string.batch_transfer_select)).performClick()
        compose.onNodeWithText(context.getString(R.string.batch_transfer_title)).assertIsDisplayed()
    }

    @Test
    fun selectedInventoryItemsOpenBatchPrinting() {
        val second = item.copy(id = "part-2", sku = "C-200", name = "Resistor")
        var printed = emptyList<String>()
        setInventoryContent {
            MaterialTheme {
                InventoryContent(
                    contentPadding = PaddingValues(),
                    uiState = InventoryScreenUiState(list = InventoryListUiState(items = listOf(item, second))),
                    statusMessage = "", layoutMode = compactMode,
                    onQueryChange = {}, onStockFilterChange = {}, onCategoryChange = {}, onLocationChange = {},
                    onSortChange = {}, onSelectComponent = {}, onOpenComponentDetail = {}, onImportComponent = {},
                    onGenerateLabel = {}, onEditComponent = {}, onRequestDeleteComponent = {}, onRecordMovement = {},
                    onPrintSelectedComponents = { printed = it },
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.inventory_ui_select)).performClick()
        compose.onNodeWithTag("inventory_print_selected").assertIsNotEnabled()
        compose.onNodeWithText(item.name).performScrollTo().performClick()
        compose.onNodeWithTag("inventory_print_selected").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(item.id), printed) }
        compose.onNodeWithText(context.getString(R.string.label_batch_select_results)).performClick()
        compose.onNodeWithTag("inventory_print_selected").performClick()
        compose.runOnIdle { assertEquals(listOf(item.id, second.id), printed) }
    }

    @Test
    fun quickTransferQuantityFollowsSourceUntilExplicitlySet() {
        setTransferInventory()
        compose.onNodeWithTag("inventory_reveal_card").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("inventory_quick_transfer").performClick()
        compose.onNodeWithText(context.getString(R.string.inventory_quick_transfer)).assertIsDisplayed()

        val quantity = compose.onNode(inTransferFields() and hasSetTextAction())
        val review = compose.onNodeWithText(context.getString(R.string.batch_transfer_review))
        assertTransferQuantity("4")
        changeTransferSource("Shelf A", "Shelf B")
        assertTransferQuantity("6")

        compose.onNodeWithTag("transfer_qty_all").performScrollTo().performClick()
        changeTransferSource("Shelf B", "Shelf A")
        assertTransferQuantity("6")
        review.assertIsNotEnabled()

        compose.onNodeWithTag("transfer_qty_one").performScrollTo().performClick()
        changeTransferSource("Shelf A", "Shelf B")
        assertTransferQuantity("1")
        review.assertIsEnabled()

        quantity.performScrollTo().performTextReplacement("")
        changeTransferSource("Shelf B", "Shelf A")
        assertTransferQuantity("")
        review.assertIsNotEnabled()
    }

    @Test
    fun batchTransferKeepsManualQuantityWhileUntouchedLineFollowsSource() {
        val second = item.copy(id = "part-2", sku = "C-200", name = "Resistor")
        setTransferInventory(listOf(item, second))
        compose.onNodeWithText(context.getString(R.string.inventory_ui_select)).performClick()
        compose.onNodeWithText(item.name).performScrollTo().performClick()
        compose.onNodeWithText(second.name).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.batch_transfer_select)).performClick()
        compose.onNodeWithText(context.getString(R.string.batch_transfer_title)).assertIsDisplayed()

        compose.onNode(transferQuantity("4")).performScrollTo().performTextReplacement("3")
        assertTransferQuantity("7")
        changeTransferSource("Shelf A", "Shelf B")
        assertTransferQuantity("3")
        assertTransferQuantity("9")
        compose.onNodeWithText(context.getString(R.string.batch_transfer_review)).assertIsEnabled()
    }

    private fun setTransferInventory(items: List<InventoryListItemUiState> = listOf(item)) {
        val shelfA = StorageLocationRecord("A", "Shelf A", "")
        val shelfB = StorageLocationRecord("B", "Shelf B", "")
        setInventoryContent {
            MaterialTheme {
                InventoryContent(
                    contentPadding = PaddingValues(),
                    uiState = InventoryScreenUiState(
                        list = InventoryListUiState(items = items),
                        storageLocations = listOf(shelfA, shelfB),
                        allocations = items.flatMapIndexed { index, part ->
                            listOf(
                                ComponentAllocationRecord(part.id, shelfA.id, shelfA.name, 4 + index * 3),
                                ComponentAllocationRecord(part.id, shelfB.id, shelfB.name, 6 + index * 3),
                            )
                        },
                    ),
                    statusMessage = "", layoutMode = compactMode,
                    onQueryChange = {}, onStockFilterChange = {}, onCategoryChange = {},
                    onLocationChange = {}, onSortChange = {}, onSelectComponent = {},
                    onOpenComponentDetail = {}, onImportComponent = {}, onGenerateLabel = {},
                    onEditComponent = {}, onRequestDeleteComponent = {}, onRecordMovement = {},
                    onBatchTransfer = { _, _, _, _ -> error("Review must not submit a transfer") },
                )
            }
        }
    }

    private fun changeTransferSource(currentName: String, nextName: String) {
        compose.onNode(inTransferFields() and hasText(currentName)).performScrollTo().performClick()
        compose.onNode(hasAnyAncestor(isPopup()) and hasText(nextName, substring = true)).performClick()
    }

    private fun inTransferFields() = hasAnyAncestor(hasTestTag("component_editor_fields"))

    private fun transferQuantity(value: String) = inTransferFields() and hasSetTextAction() and
        SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value))

    private fun assertTransferQuantity(value: String) {
        compose.onNode(transferQuantity(value)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun transferReviewKeepsConfirmVisibleAndSubmitsReviewedLines() {
        var submitted = 0
        val locations = listOf(
            StorageLocationRecord("A", "Shelf A", ""),
            StorageLocationRecord("B", "Shelf B", ""),
        )
        setInventoryContent {
            MaterialTheme {
                BatchTransferDialog(
                    items = listOf(item),
                    allocations = listOf(ComponentAllocationRecord(item.id, "A", "Shelf A", 10)),
                    locations = locations,
                    onDismiss = {},
                    onSubmit = { source, destination, lines, _ ->
                        assertEquals("A", source)
                        assertEquals("B", destination)
                        assertEquals(10, lines.single().quantity)
                        submitted++
                    },
                )
            }
        }
        compose.onNodeWithTag("transfer_qty_one").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("1")
        compose.onNodeWithTag("transfer_qty_all").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("10")
        compose.onNodeWithText(context.getString(R.string.batch_transfer_review)).performClick()
        compose.onNodeWithTag("transfer_confirm").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, submitted) }
    }

    @Test
    fun componentEditorKeepsManualCategoryAndSelectsPackageByName() {
        val packageAId = "component-editor-package-a"
        val packageBId = "component-editor-package-b"
        val helper = com.componentvault.android.data.InventoryDatabaseHelper(context)
        try {
            val db = helper.writableDatabase
            db.insertWithOnConflict(
                "inventory_groups", null,
                android.content.ContentValues().apply {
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
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
            )
            listOf(packageAId to "0603 封装", packageBId to "0805 封装").forEachIndexed { index, (id, name) ->
                db.insertWithOnConflict(
                    "inventory_groups",
                    null,
                    android.content.ContentValues().apply {
                        put("id", id)
                        put("inventory_type", "component")
                        put("parent_id", "lcsc-root-resistor")
                        put("name", name)
                        put("source", "custom")
                        put("source_key", "test-component-package:$id")
                        put("sort_order", index)
                        put("updated_at", "2026-11-29T00:00:00Z")
                        put("deleted", 0)
                    },
                    android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
        } finally {
            helper.close()
        }

        var saved: ComponentDraft? = null
        val component = ComponentRecord(id = "part-editor", sku = "C-42", name = "Maker R42",
            category = "Resistor", packageName = "0603", location = packageAId, description = "",
            quantity = 4, minStock = 0, updatedAt = "2026-09-27", deleted = false)
        setInventoryContent {
            MaterialTheme {
                ComponentEditorSurface(existing = component, availableCategories = listOf("Widget"),
                    storageLocations = listOf(
                        StorageLocationRecord(packageAId, "Widget / 0603 封装", "2026-11-29T00:00:00Z"),
                        StorageLocationRecord(packageBId, "Widget / 0805 封装", "2026-11-29T00:00:00Z"),
                    ),
                    layoutMode = compactMode, onDismiss = {}, onSave = { draft, _ -> saved = draft })
            }
        }
        compose.onNodeWithTag("component_editor_fields")
            .performScrollToNode(androidx.compose.ui.test.hasTestTag("component_editor_category_choices"))
        compose.onNodeWithTag("component_editor_category_choices").performClick()
        compose.onNodeWithText("Widget").performClick()
        compose.onNodeWithTag("component_editor_fields")
            .performScrollToNode(hasTestTag("component_package_picker"))
        compose.onNodeWithTag("component_package_choices").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("component_package_option_$packageBId")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("component_package_option_$packageBId").performClick()
        compose.onNodeWithText(context.getString(R.string.action_save)).performClick()
        compose.runOnIdle {
            assertEquals("Widget", saved?.category)
            assertEquals(packageBId, saved?.location)
        }
    }
    @Test
    fun newComponentPrefersRecentLocationAndSupportsSelectingAndClearingIt() {
        val locations = seedManualLocations()
        var saved: ComponentDraft? = null
        setInventoryContent {
            MaterialTheme {
                ComponentEditorSurface(
                    existing = null,
                    initialDraft = ComponentDraft(sku = "MANUAL-1", name = "New part", category = "Widget",
                        packageName = "0805", location = "", description = "", quantity = 2, minStock = 0),
                    storageLocations = locations, suggestedImportLocation = "MANUAL-A",
                    layoutMode = compactMode, onDismiss = {},
                    onSave = { draft, _ -> saved = draft },
                )
            }
        }
        val fields = compose.onNodeWithTag("component_editor_fields")
        fields.performScrollToNode(hasText("Physical shelf A"))
        compose.onNodeWithText("Physical shelf A").performClick()
        compose.onNodeWithText("Physical shelf B").performClick()
        compose.onNodeWithText(context.getString(R.string.action_save)).performClick()
        compose.runOnIdle { assertEquals("MANUAL-B", saved?.location) }

        val automatic = context.getString(R.string.manual_storage_auto_action)
        fields.performScrollToNode(hasText(automatic))
        compose.onNodeWithText(automatic).performClick()
        compose.onNodeWithText(context.getString(R.string.action_save)).performClick()
        compose.runOnIdle { assertEquals("", saved?.location) }
    }

    @Test
    fun newComponentKeepsLocationCarriedFromImportInsteadOfRecentLocation() {
        val locations = seedManualLocations()
        var saved: ComponentDraft? = null
        setInventoryContent {
            MaterialTheme {
                ComponentEditorSurface(
                    existing = null,
                    initialDraft = ComponentDraft(sku = "IMPORT-DRAFT-1", name = "Imported draft", category = "Widget",
                        packageName = "0805", location = "MANUAL-B", description = "", quantity = 2, minStock = 0),
                    storageLocations = locations, suggestedImportLocation = "MANUAL-A",
                    layoutMode = compactMode, onDismiss = {},
                    onSave = { draft, _ -> saved = draft },
                )
            }
        }
        compose.onNodeWithTag("component_editor_fields").performScrollToNode(hasText("Physical shelf B"))
        compose.onNodeWithText("Physical shelf B").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.action_save)).performClick()
        compose.runOnIdle { assertEquals("MANUAL-B", saved?.location) }
    }

    @Test
    fun newComponentPreservesExplicitAutomaticLocationFromImportInsteadOfRecentLocation() {
        val locations = seedManualLocations()
        var saved: ComponentDraft? = null
        setInventoryContent {
            MaterialTheme {
                ComponentEditorSurface(
                    existing = null,
                    initialDraft = ComponentDraft(
                        sku = "IMPORT-AUTO-1",
                        name = "Auto imported draft",
                        category = "Widget",
                        packageName = "0805",
                        location = "",
                        description = "",
                        quantity = 2,
                        minStock = 0,
                        preferAutomaticLocation = true,
                    ),
                    storageLocations = locations,
                    suggestedImportLocation = "MANUAL-A",
                    layoutMode = compactMode,
                    onDismiss = {},
                    onSave = { draft, _ -> saved = draft },
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.action_save)).performClick()
        compose.runOnIdle { assertEquals("", saved?.location) }
    }

    private fun seedManualLocations(): List<StorageLocationRecord> = runBlocking {
        val repository = InventoryRepository(context)
        val locations = listOf(
            StorageLocationRecord("MANUAL-A", "Physical shelf A", item.updatedAt),
            StorageLocationRecord("MANUAL-B", "Physical shelf B", item.updatedAt),
        )
        for (location in locations) {
            assertTrue(repository.saveStorageLocation(location.id, location.name, StorageLocationSaveIntent.Create).isSuccess)
        }
        locations
    }

    private val compactMode = InventoryLayoutMode(
        widthClass = InventoryWidthClass.Compact,
        supportsListDetail = false,
        formPresentation = InventoryFormPresentation.FullScreenRoute,
        secondaryPanePresentation = InventorySecondaryPanePresentation.FullScreenRoute,
    )
}
