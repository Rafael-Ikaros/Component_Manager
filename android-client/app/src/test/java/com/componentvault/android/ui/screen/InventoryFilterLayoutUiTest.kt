package com.componentvault.android.ui.screen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.model.InventoryScreenUiState
import com.componentvault.android.model.InventorySortOption
import com.componentvault.android.model.StorageLocationRecord
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w800dp-h800dp")
class InventoryFilterLayoutUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun narrowPaneAtLargeFontShowsReachablePanelAndIndependentRemovableFilters() {
        val context: Application = RuntimeEnvironment.getApplication()
        val state = mutableStateOf(InventoryScreenUiState(
            availableLocations = listOf("A01", "B01"),
            availablePackages = listOf("0603", "0805"),
            storageLocations = listOf(
                StorageLocationRecord("A01", "Drawer", "2026-11-01"),
                StorageLocationRecord("B01", "Drawer", "2026-11-01"),
            ),
        ))
        compose.setContent {
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                        Box(Modifier.requiredSize(320.dp, 600.dp).testTag("filter_pane")) {
                            InventoryFilterHeader(
                                uiState = state.value, statusMessage = "",
                                onQueryChange = {}, onStockFilterChange = {}, onCategoryChange = {},
                                onLocationChange = { state.value = state.value.copy(filters = state.value.filters.copy(locationId = it)) },
                                onPackageChange = { state.value = state.value.copy(filters = state.value.filters.copy(packageName = it)) },
                                onSortChange = {},
                            )
                        }
                    }
                }
            }
        }
        val pane = compose.onNodeWithTag("filter_pane").getUnclippedBoundsInRoot()
        listOf(R.string.filter_all, R.string.filter_low_stock).forEach { label ->
            val bounds = compose.onNodeWithText(context.getString(label)).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(bounds.left >= pane.left && bounds.right <= pane.right)
        }

        // The leading decoration belongs to the search hit target.
        compose.onNodeWithTag("inventory_search")
            .performTouchInput { click(Offset(width * 0.06f, center.y)) }
            .assertIsFocused()

        compose.onNodeWithTag("inventory_filter_location").assertDoesNotExist()
        compose.onNodeWithTag("inventory_filter_panel_button").assertIsDisplayed().performClick()
        compose.onNodeWithTag("inventory_filter_panel").assertIsDisplayed()
        compose.onNodeWithTag("inventory_filter_location").performClick()
        compose.onNodeWithText("Drawer (A01)").performClick()
        compose.onNodeWithTag("inventory_filter_package").performClick()
        compose.onNodeWithText("0603").performClick()
        compose.onNodeWithText(context.getString(R.string.inventory_ui_filters_done)).performClick()
        compose.onNodeWithTag("inventory_filter_panel").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("A01", state.value.filters.locationId)
            assertEquals("0603", state.value.filters.packageName)
        }
        compose.onNodeWithTag("inventory_remove_location").assertIsDisplayed()
        compose.onNodeWithTag("inventory_remove_package").assertIsDisplayed().performClick()
        compose.onNodeWithTag("inventory_remove_package").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("A01", state.value.filters.locationId)
            assertEquals(null, state.value.filters.packageName)
        }
    }

    @Test
    fun widerPaneKeepsDirectSelectorsAndCanReturnToAllCategories() {
        val context: Application = RuntimeEnvironment.getApplication()
        val state = mutableStateOf(InventoryScreenUiState(availableCategories = listOf("Resistor")))
        compose.setContent {
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    Box(Modifier.requiredSize(700.dp, 600.dp)) {
                        InventoryFilterHeader(
                            uiState = state.value, statusMessage = "",
                            onQueryChange = {}, onStockFilterChange = {},
                            onCategoryChange = { state.value = state.value.copy(filters = state.value.filters.copy(category = it)) },
                            onLocationChange = {},
                            onSortChange = { state.value = state.value.copy(filters = state.value.filters.copy(sort = it)) },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("inventory_filter_panel_button").assertDoesNotExist()
        compose.onNodeWithTag("inventory_filter_location").assertIsDisplayed()
        compose.onNodeWithTag("inventory_filter_package").assertIsDisplayed()
        fun openCategory() = compose.onNodeWithTag("inventory_filter_category").performClick()
        openCategory()
        compose.onNodeWithText("Resistor").performClick()
        compose.runOnIdle { assertEquals("Resistor", state.value.filters.category) }
        openCategory()
        compose.onAllNodesWithText(context.getString(R.string.filter_category_all)).onLast().performClick()
        compose.runOnIdle { assertEquals(null, state.value.filters.category) }
        compose.onNodeWithTag("inventory_filter_sort").performClick()
        compose.onNodeWithText(context.getString(R.string.sort_name)).performClick()
        compose.runOnIdle { assertEquals(InventorySortOption.Name, state.value.filters.sort) }
    }
}
