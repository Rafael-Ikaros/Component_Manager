package com.componentvault.android.ui.screen

import android.app.Application
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.componentvault.android.R
import androidx.compose.ui.unit.Density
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
        val add = compose.onNodeWithTag("inventory_add_import_fab")
        val navigation = compose.onNodeWithTag("vault_bottom_navigation")
        dispatchIme(false)
        navigation.assertIsDisplayed()
        add.assertIsDisplayed().performClick()
        compose.runOnIdle { kotlin.test.assertEquals(1, addOpenCount) }
        val closedBottom = compose.onNodeWithTag("inventory_list").getUnclippedBoundsInRoot().bottom
        dispatchIme(true)
        add.assertDoesNotExist()
        navigation.assertDoesNotExist()
        val viewport = compose.onNodeWithTag("shell_viewport").getUnclippedBoundsInRoot()
        val listBottom = compose.onNodeWithTag("inventory_list").getUnclippedBoundsInRoot().bottom
        // The scrolling viewport meets the IME edge without an outer page margin.
        val expectedBottom = viewport.bottom - 300.dp
        assertTrue(abs((listBottom - expectedBottom).value) <= 1f,
            "Inventory must end at the IME edge; expected $expectedBottom, got $listBottom")
        dispatchIme(false)
        add.assertIsDisplayed()
        navigation.assertIsDisplayed()
        val restoredBottom = compose.onNodeWithTag("inventory_list").getUnclippedBoundsInRoot().bottom
        assertTrue(abs((restoredBottom - closedBottom).value) <= 1f,
            "Dismissing IME must restore the navigation bar layout")
    }

    @Test
    @Config(qualifiers = "w320dp-h800dp")
    fun compactNavigationKeepsFourTabsAndReturnsFromQuoteToFilament() {
        val overview = OverviewUiState(
            filamentRecordCount = 2,
            partsRecordCount = 1,
            lowStockTypedItems = listOf(TypedLowStockItem("part", "misc", "Audit part", "", "0", "pcs", "1")),
        )
        compose.setContent {
            var destination by remember { mutableStateOf(InventoryDestination.Inventory) }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    MaterialTheme {
                        TestShell(
                            destination = destination,
                            onDestinationChange = { destination = it },
                            uiState = InventoryUiState(
                                overview = overview,
                                appPreferences = com.componentvault.android.model.AppPreferences(enableFilamentInventory = true),
                            ),
                        )
                    }
                }
            }
        }

        fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))
        fun tab(id: Int) = compose.onNode(
            hasContentDescription(compose.activity.getString(id)) and
                hasAnyAncestor(hasTestTag("vault_bottom_navigation")),
            useUnmergedTree = true,
        )
        val navigation = compose.onNodeWithTag("vault_bottom_navigation")
        val add = compose.onNodeWithTag("inventory_add_import_fab")
        val inventory = tab(R.string.vault_inventory_tab)
        val filament = compose.onNodeWithTag("inventory_subtab_Filament")
        val parts = compose.onNodeWithTag("inventory_subtab_Parts")

        listOf(R.string.destination_overview, R.string.vault_inventory_tab,
            R.string.destination_movements, R.string.destination_settings).forEach { tab(it).assertIsDisplayed() }
        tab(R.string.destination_filament).assertDoesNotExist()
        tab(R.string.destination_parts).assertDoesNotExist()
        val navigationBounds = navigation.getUnclippedBoundsInRoot()
        compose.onNodeWithTag("inventory_subtab_Components").assertIsSelected()
        compose.onNodeWithTag("inventory_header_scan").assertIsDisplayed()
        compose.onNodeWithTag("inventory_header_select").assertIsDisplayed()

        filament.performClick().assertIsSelected()
        add.assertIsDisplayed().performClick()
        text(R.string.feature_choose_import_method_25).assertIsDisplayed()
        text(R.string.feature_manual_import_26).performClick()
        text(R.string.feature_cancel_119).performClick()

        compose.onNodeWithContentDescription(compose.activity.getString(R.string.quote_calculator_action)).performClick()
        text(R.string.quote_calculator_title).assertIsDisplayed()
        add.assertDoesNotExist()
        inventory.performClick()
        text(R.string.quote_calculator_title).assertDoesNotExist()
        text(R.string.feature_choose_import_method_25).assertDoesNotExist()
        filament.assertIsSelected()
        add.assertIsDisplayed()

        tab(R.string.destination_overview).performClick()
        compose.onNodeWithText("Audit part").performClick()
        parts.assertIsSelected()
        assertEquals(navigationBounds, navigation.getUnclippedBoundsInRoot())
        text(R.string.feature_import_parts_65).assertDoesNotExist()
        add.performClick()
        text(R.string.feature_import_parts_65).assertIsDisplayed()
        text(R.string.feature_cancel_119).performClick()
        filament.performClick().assertIsSelected()
        assertEquals(navigationBounds, navigation.getUnclippedBoundsInRoot())
        text(R.string.feature_choose_import_method_25).assertDoesNotExist()
    }

    @Test
    fun filamentInventoryAndToolsAreHiddenByDefaultAndAppearWhenEnabled() {
        val overview = OverviewUiState(
            componentCount = 3,
            filamentRecordCount = 2,
            partsRecordCount = 1,
            lowStockTypedItems = listOf(
                TypedLowStockItem("fil", "filament", "Audit PLA", "", "10", "g", "100"),
                TypedLowStockItem("part", "misc", "Audit Bolt", "", "0", "pcs", "2"),
            ),
        )
        var prefsState by mutableStateOf(com.componentvault.android.model.AppPreferences())
        compose.setContent {
            var destination by remember { mutableStateOf(InventoryDestination.Inventory) }
            ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                MaterialTheme {
                    TestShell(
                        destination = destination,
                        onDestinationChange = { destination = it },
                        uiState = InventoryUiState(overview = overview, appPreferences = prefsState),
                        settingsContent = { padding ->
                            SettingsContent(
                                contentPadding = padding,
                                syncConfiguration = com.componentvault.android.model.SyncConfiguration("", "", "", false, "", ""),
                                appPreferences = prefsState,
                                importLearningSummary = com.componentvault.android.model.ImportLearningSummary(),
                                isBusy = false,
                                statusMessage = "",
                                layoutMode = InventoryLayoutMode(
                                    widthClass = InventoryWidthClass.Compact,
                                    supportsListDetail = false,
                                    formPresentation = InventoryFormPresentation.FullScreenRoute,
                                    secondaryPanePresentation = InventorySecondaryPanePresentation.FullScreenRoute,
                                ),
                                selectedSection = null,
                                onSelectSection = {},
                                onSaveSyncSettings = { _, _, _, _ -> },
                                onSaveAppPreferences = { prefsState = it },
                                onTestConnection = { _, _, _, _ -> },
                                onSyncNow = {},
                                onClearImportLearningMappings = {},
                            )
                        },
                    )
                }
            }
        }
        fun tab(id: Int) = compose.onNode(
            hasContentDescription(compose.activity.getString(id)) and
                hasAnyAncestor(hasTestTag("vault_bottom_navigation")),
            useUnmergedTree = true,
        )

        // Default OFF: filament subtab, overview filament low-stock, and quote pricing are hidden.
        compose.onNodeWithTag("inventory_subtab_Components").assertIsDisplayed()
        compose.onNodeWithTag("inventory_subtab_Parts").assertIsDisplayed()
        compose.onNodeWithTag("inventory_subtab_Filament").assertDoesNotExist()

        tab(R.string.destination_overview).performClick()
        compose.onNodeWithText("Audit Bolt").assertIsDisplayed()
        compose.onNodeWithText("Audit PLA").assertDoesNotExist()

        tab(R.string.destination_settings).performClick()
        compose.onNodeWithTag("settings_toggle_filament_tools").assertIsDisplayed()
        compose.onNodeWithTag("settings_group_QuotePricing").assertDoesNotExist()

        // Turning ON restores quote pricing and filament subtab immediately.
        compose.onNodeWithTag("settings_toggle_filament_tools").performClick()
        compose.onNodeWithTag("settings_group_QuotePricing").assertIsDisplayed()

        tab(R.string.vault_inventory_tab).performClick()
        compose.onNodeWithTag("inventory_subtab_Filament").assertIsDisplayed()
    }

    @Composable
    private fun TestShell(
        destination: InventoryDestination,
        onDestinationChange: (InventoryDestination) -> Unit = {},
        onAddComponent: () -> Unit = {},
        uiState: InventoryUiState = InventoryUiState(),
        settingsContent: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit = {},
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
            onPrintSelectedComponents = {},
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
            settingsContent = settingsContent,
        )
    }
}
