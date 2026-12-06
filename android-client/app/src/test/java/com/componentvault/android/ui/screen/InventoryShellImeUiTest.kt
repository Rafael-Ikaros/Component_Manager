package com.componentvault.android.ui.screen

import android.app.Application
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.componentvault.android.R
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.componentvault.android.model.InventoryUiState
import com.componentvault.android.model.OverviewUiState
import com.componentvault.android.model.TypedLowStockItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.assertTrue
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w400dp-h800dp")
class InventoryShellImeUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun fullShellReleasesBottomNavigationSpaceAboveImeAndRestoresItOnDismiss() {
        lateinit var composeView: View
        var addOpenCount = 0
        compose.setContent {
            composeView = LocalView.current
            ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                MaterialTheme {
                    Box(Modifier.requiredSize(400.dp, 800.dp).testTag("shell_viewport")) {
                        TestShell(
                            destination = InventoryDestination.Inventory,
                            onAddComponent = { addOpenCount++ },
                        )
                    }
                }
            }
        }
        val density = compose.activity.resources.displayMetrics.density
        fun dispatchIme(visible: Boolean) {
            compose.runOnIdle {
                ViewCompat.dispatchApplyWindowInsets(composeView, WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (20 * density).roundToInt()))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (visible) (300 * density).roundToInt() else 0))
                    .setVisible(WindowInsetsCompat.Type.ime(), visible)
                    .build())
            }
            compose.waitForIdle()
        }
        val add = compose.onNodeWithText(compose.activity.getString(R.string.shell_add_import))
        dispatchIme(false)
        add.assertIsDisplayed().performClick()
        compose.runOnIdle { kotlin.test.assertEquals(1, addOpenCount) }
        val closedBottom = compose.onNodeWithTag("inventory_list").getUnclippedBoundsInRoot().bottom
        dispatchIme(true)
        add.assertDoesNotExist()
        val viewport = compose.onNodeWithTag("shell_viewport").getUnclippedBoundsInRoot()
        val listBottom = compose.onNodeWithTag("inventory_list").getUnclippedBoundsInRoot().bottom
        // The scrolling viewport meets the IME edge without an outer page margin.
        val expectedBottom = viewport.bottom - 300.dp
        assertTrue(abs((listBottom - expectedBottom).value) <= 1f,
            "Inventory must end at the IME edge; expected $expectedBottom, got $listBottom")
        dispatchIme(false)
        add.assertIsDisplayed()
        val restoredBottom = compose.onNodeWithTag("inventory_list").getUnclippedBoundsInRoot().bottom
        assertTrue(abs((restoredBottom - closedBottom).value) <= 1f,
            "Dismissing IME must restore the navigation bar layout")
    }

    @Test
    fun typedDockKeepsItsHeightAndDoesNotReplayAfterTabOrQuoteNavigation() {
        val overview = OverviewUiState(
            filamentRecordCount = 2,
            partsRecordCount = 1,
            lowStockTypedItems = listOf(TypedLowStockItem("part", "misc", "Audit part", "", "0", "pcs", "1")),
        )
        compose.setContent {
            var destination by remember { mutableStateOf(InventoryDestination.FilamentInventory) }
            ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                MaterialTheme {
                    TestShell(
                        destination = destination,
                        onDestinationChange = { destination = it },
                        uiState = InventoryUiState(overview = overview),
                    )
                }
            }
        }

        fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))
        fun tab(destination: InventoryDestination) =
            compose.onNodeWithContentDescription(compose.activity.getString(destination.labelResId))
        val dock = compose.onNodeWithTag("inventory_bottom_navigation_dock")
        val add = compose.onNodeWithTag("inventory_add_import_dock_button")
        val inventoryDockBounds = dock.getUnclippedBoundsInRoot()

        add.assertIsDisplayed().performClick()
        text(R.string.feature_choose_import_method_25).assertIsDisplayed()
        text(R.string.feature_manual_import_26).performClick()
        text(R.string.feature_cancel_119).performClick()

        text(R.string.quote_calculator_action).performClick()
        text(R.string.quote_calculator_title).assertIsDisplayed()
        add.assertDoesNotExist()
        tab(InventoryDestination.FilamentInventory).performClick()
        text(R.string.quote_calculator_title).assertDoesNotExist()
        text(R.string.feature_choose_import_method_25).assertDoesNotExist()
        add.assertIsDisplayed()
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.shell_local_filament_count, 2, 2))
            .assertIsDisplayed()

        tab(InventoryDestination.Overview).performClick()
        compose.onNodeWithText("Audit part").performClick()
        add.assertIsDisplayed()
        assertEquals(inventoryDockBounds, dock.getUnclippedBoundsInRoot())
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.shell_local_parts_count, 1, 1))
            .assertIsDisplayed()
        text(R.string.feature_import_parts_65).assertDoesNotExist()
        add.performClick()
        text(R.string.feature_import_parts_65).assertIsDisplayed()
        text(R.string.feature_cancel_119).performClick()
        tab(InventoryDestination.FilamentInventory).performClick()
        assertEquals(inventoryDockBounds, dock.getUnclippedBoundsInRoot())
        text(R.string.feature_choose_import_method_25).assertDoesNotExist()
    }

    @Composable
    private fun TestShell(
        destination: InventoryDestination,
        onDestinationChange: (InventoryDestination) -> Unit = {},
        onAddComponent: () -> Unit = {},
        uiState: InventoryUiState = InventoryUiState(),
    ) {
        ComponentVaultAppShellContent(
            uiState = uiState,
            destination = destination,
            layoutMode = InventoryLayoutMode(
                widthClass = InventoryWidthClass.Compact,
                supportsListDetail = false,
                formPresentation = InventoryFormPresentation.FullScreenRoute,
                secondaryPanePresentation = InventorySecondaryPanePresentation.FullScreenRoute,
            ),
            onDestinationChange = onDestinationChange,
            onQueryChange = {},
            onStockFilterChange = {},
            onCategoryChange = {},
            onLocationChange = {},
            onSortChange = {},
            onSelectComponent = {},
            onOpenComponentDetail = {},
            onAddComponent = onAddComponent,
            onImportComponent = {},
            onGenerateLabel = {},
            onEditComponent = {},
            onRequestDeleteComponent = {},
            onScanMovementLabel = {},
            onRetryMovementScan = {},
            onDismissMovementScanResult = {},
            onDiscardMovementBatch = {},
            onOpenMovementBatchReview = {},
            onUpdateMovementBatchItemMovementType = { _, _ -> },
            onUpdateMovementBatchItemQuantity = { _, _ -> },
            onUpdateMovementBatchItemReason = { _, _ -> },
            onUpdateMovementBatchItemNote = { _, _ -> },
            onRemoveMovementBatchItem = {},
            onSearchInventoryBySku = {},
            onRecordMovement = {},
            onOpenLowStockInventory = {},
            onSelectOverviewComponent = {},
            onOpenMovements = {},
            onSelectMovement = {},
            onOpenMovementDetail = {},
            onOpenSettingsHome = {},
            onOpenSyncSettings = {},
        )
    }
}
