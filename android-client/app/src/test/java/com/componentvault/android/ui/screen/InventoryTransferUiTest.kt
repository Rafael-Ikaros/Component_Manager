package com.componentvault.android.ui.screen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.componentvault.android.model.*
import com.componentvault.android.ui.screen.preview.CompactPreviewLayout
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "en")
class InventoryTransferUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val review = InventoryTransferReview(InventoryTransferDirection.Pull,
        mapOf("components" to 2, "filament_inventory" to 3, "misc_inventory" to 4), "remote", "local", "server", "admin", 0)

    @Test fun cancelDoesNotInvokeTransferAndExplainsLocalOverwrite() {
        var cancelled = false
        var submitted: InventoryTransferMode? = null
        compose.setContent { MaterialTheme { InventoryTransferConfirmDialog(review, { cancelled = true }, { submitted = it }) } }
        compose.onNodeWithText("This device already contains inventory data.").assertExists()
        compose.onNodeWithText("Components: 2 · Filament: 3 · Parts: 4 · Movements: 0").assertExists()
        compose.onNodeWithText("Cancel pull").performClick()
        assertTrue(cancelled)
        assertNull(submitted)
    }

    @Test fun pushMergeIsExplicitAndExplainsServerDestination() {
        var submitted: InventoryTransferMode? = null
        compose.setContent { MaterialTheme { InventoryTransferConfirmDialog(review.copy(direction = InventoryTransferDirection.Push), {}, { submitted = it }) } }
        compose.onNodeWithText("The destination server account already contains inventory data.").assertExists()
        assertNull(submitted)
        compose.onNodeWithText("Merge").performClick()
        assertEquals(InventoryTransferMode.Merge, submitted)
    }

    @Test fun overwriteRequiresItsOwnExplicitChoice() {
        var submitted: InventoryTransferMode? = null
        compose.setContent { MaterialTheme { InventoryTransferConfirmDialog(review, {}, { submitted = it }) } }
        assertNull(submitted)
        compose.onNodeWithText("Overwrite destination").performClick()
        assertEquals(InventoryTransferMode.Replace, submitted)
    }

    @Test fun settingsExposeTwoIndependentButtons() {
        var pushes = 0
        var pulls = 0
        compose.setContent { MaterialTheme { ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
            SettingsContent(PaddingValues(), SyncConfiguration("phone", "http://server:8787", "key", false, "", ""),
                AppPreferences(), ImportLearningSummary(), false, "", CompactPreviewLayout, SettingsSection.Sync,
                {}, { _, _, _, _ -> }, {}, { _, _, _, _ -> }, {}, {},
                onPushInventory = { pushes++ }, onPullInventory = { pulls++ })
        } } }
        compose.onNodeWithTag("settings_detail_list").performScrollToNode(hasText("Push inventory"))
        compose.onNodeWithText("Push inventory").performClick()
        assertEquals(1, pushes)
        assertEquals(0, pulls)
        compose.onNodeWithText("Pull inventory").performClick()
        assertEquals(1, pulls)
    }

    @Test fun typedMovementMetadataShowsNamesAndHidesInternalIds() {
        val movement = StockMovementRecord("move", "filament-internal-id", "filament-internal-id", "Blue PLA",
            "outbound", 1, "Print", "", "2026-06-01T00:00:00Z", "2026-06-01T00:00:00Z", false,
            inventoryType = "filament", quantityText = "125", quantityUnit = "g",
            locationId = "filament-leaf-id", sourceWarehousePath = "Brand A - PLA")
        compose.setContent { MaterialTheme { ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
            VaultMovementLogRow(movement, emptyList(), showRecordMetadata = true)
        } } }
        compose.onNodeWithText("Brand A - PLA", substring = true).assertExists()
        compose.onNodeWithText("filament-internal-id").assertDoesNotExist()
        compose.onNodeWithText("filament-leaf-id", substring = true).assertDoesNotExist()
    }
}
