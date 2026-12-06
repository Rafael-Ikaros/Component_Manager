package com.componentvault.android.ui.screen

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import com.componentvault.android.R
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.model.ComponentLabelSeed
import com.componentvault.android.model.AppPreferences
import com.componentvault.android.model.ImportLearningSummary
import com.componentvault.android.model.SyncConfiguration
import com.componentvault.android.ui.screen.preview.CompactPreviewLayout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeatureLanguageUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var language by mutableStateOf("en")
    private var fontScale by mutableStateOf(1f)

    @Composable private fun Localized(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val configuration = Configuration(LocalConfiguration.current).apply { setLocale(Locale.forLanguageTag(language)) }
        val context = base.createConfigurationContext(configuration)
        val density = Density(LocalDensity.current.density, fontScale)
        CompositionLocalProvider(
            androidx.activity.compose.LocalActivityResultRegistryOwner provides compose.activity,
            LocalContext provides context, LocalConfiguration provides configuration, LocalDensity provides density) {
            ProvideComponentVaultStrings(runtimeComponentVaultStrings()) { MaterialTheme { content() } }
        }
    }

    private fun setTypedInventoryWithBottomDock(
        inventoryType: String,
        onPrint: (ComponentLabelSeed) -> Unit = {},
    ) {
        val destination = if (inventoryType == "filament") InventoryDestination.FilamentInventory
            else InventoryDestination.PartsInventory
        compose.setContent {
            Localized {
                var dockAddRequested by remember { mutableStateOf(false) }
                val snackbarHostState = remember { SnackbarHostState() }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Box(Modifier.weight(1f)) {
                        TypedInventoryScreen(
                            contentPadding = PaddingValues(),
                            inventoryType = inventoryType,
                            dockAction = true,
                            dockAddRequested = dockAddRequested,
                            onDockAddHandled = { dockAddRequested = false },
                            onPrintTypedItemLabel = onPrint,
                            snackbarHostState = snackbarHostState,
                        )
                    }
                    InventoryBottomNavigationDock(
                        destination = destination,
                        onDestinationChange = {},
                        action = { dockAddRequested = true },
                    )
                }
            }
        }
    }

    private fun assertDockInventoryActionUsesFullWidthStyle() {
        val rootBounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val dockBounds = compose.onNodeWithTag("inventory_bottom_navigation_dock")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val buttonBounds = compose.onNodeWithTag("inventory_add_import_dock_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(buttonBounds.width > rootBounds.width * 0.8f,
            "Typed-inventory action should span the same near-full width as the component-inventory dock")
        assertTrue(buttonBounds.height >= 48f * compose.activity.resources.displayMetrics.density * 0.9f,
            "Typed-inventory dock action should retain the component-inventory button height")
        assertTrue(dockBounds.width >= rootBounds.width * 0.95f && dockBounds.height > buttonBounds.height,
            "Typed-inventory action should sit in the shared full-width background area with bottom navigation")
    }

    private fun assertNoChineseChrome() {
        compose.onAllNodes(hasText(""), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() } }
            .forEach { assertFalse(it.text.any { char -> char in '一'..'鿿' }, it.text) }
    }

    @Test fun filamentInventoryAndImportChoicesAreEnglish() {
        setTypedInventoryWithBottomDock("filament")
        assertDockInventoryActionUsesFullWidthStyle()
        compose.onNodeWithText("Search filament, brand, color or SKU").assertExists()
        compose.onNodeWithText("Add / Import", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Choose import method").assertExists()
        compose.onNodeWithText("Batch RFID import").assertExists()
        compose.onNodeWithText("Manual import").performClick()
        compose.onAllNodesWithText("Import filament").assertCountEquals(2)
        compose.onNodeWithText("Color name").assertExists()
        saveScreenshot("filament-editor-en.png", requireNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView)
        assertNoChineseChrome()
    }

    @Test fun partsEditorIsEnglishAndUpdatesWhenLanguageChanges() {
        setTypedInventoryWithBottomDock("misc")
        assertDockInventoryActionUsesFullWidthStyle()
        compose.onNodeWithText("Search parts, SKU or description").assertExists()
        compose.onNodeWithText("Add / Import", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Import parts").assertExists()
        compose.onNodeWithText("pcs").assertExists()
        assertNoChineseChrome()
        saveScreenshot("parts-editor-en.png", requireNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView)
        compose.runOnIdle { language = "zh-CN" }
        compose.onNodeWithText("导入零件").assertExists()
        compose.onNodeWithText("件").assertExists()
        compose.runOnIdle { language = "en" }
        compose.onNodeWithText("Import parts").assertExists()
        compose.onNodeWithText("pcs").assertExists()
    }

    @Test
    @Config(qualifiers = "en-w400dp-h800dp-normal-port-mdpi")
    fun filamentFiltersAndDetailsResolveTheAssignedPathForAnEmptySpool() {
        val helper = InventoryDatabaseHelper(compose.activity.applicationContext)
        val root = WarehouseTreeRepository.FILAMENT_ROOT_ID
        try {
            val db = helper.writableDatabase
            val brand = WarehouseTreeRepository.createMiscGroup(db, root, root, "Audit Brand")
            val material = WarehouseTreeRepository.createMiscGroup(db, root, brand, "Audit Material")
            db.execSQL(
                "INSERT INTO filament_inventory(id,material,brand,color_name,initial_weight_g,remaining_weight_g,group_id,updated_at) " +
                    "VALUES ('audit-empty','PLA','Old Brand','Empty Spool','1000','0',?,'2026-12-07'), " +
                    "('audit-legacy','TPU','Legacy Brand','Legacy Spool','1000','500',NULL,'2026-12-07')",
                arrayOf(material),
            )
            db.execSQL(
                "INSERT INTO typed_inventory_movements(id,inventory_type,item_id,movement_type,quantity,unit,reason,destination_group_id,happened_at,updated_at) " +
                    "VALUES('audit-inbound','filament','audit-empty','inbound','250','g','Audit receipt',?,'2026-12-07','2026-12-07')",
                arrayOf(material),
            )
        } finally {
            helper.close()
        }

        var printedLabel: ComponentLabelSeed? = null
        setTypedInventoryWithBottomDock("filament") { printedLabel = it }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Empty Spool").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Legacy Spool").assertIsDisplayed()
        compose.onNodeWithText("Brand: All").performClick()
        compose.onNodeWithText("Audit Brand").performClick()
        val grid = compose.onNodeWithTag("typed_inventory_filament_grid")
        val spool = compose.onNodeWithText("Empty Spool")
        spool.assertIsDisplayed()
        fun spoolHeight() = spool.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        val defaultHeight = spoolHeight()
        compose.onNodeWithText("Legacy Spool").assertDoesNotExist()

        compose.runOnIdle { fontScale = 2f }
        grid.performScrollToNode(hasText("Empty Spool"))
        for (caption in listOf("Empty Spool", "0.0%")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(caption, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertFalse(layouts.single().didOverflowHeight, caption)
        }
        assertTrue(spoolHeight() > defaultHeight, "The card must grow at 2× font scale")
        compose.runOnIdle { fontScale = 1f }
        compose.onNode(hasSetTextAction()).performTextInput("Audit Material")
        spool.performClick()
        val detailList = compose.onNodeWithTag("typed_inventory_detail_list")
        val displayPath = compose.activity.getString(R.string.warehouse_filament) + " / Audit Brand / Audit Material"
        detailList.performScrollToNode(hasText(displayPath))
        compose.onNodeWithText(displayPath).assertIsDisplayed()
        val movementPath = compose.activity.getString(R.string.feature_location_value_183, displayPath)
        detailList.performScrollToNode(hasText("Recent stock movements"))
        compose.waitUntil(5_000) { compose.onAllNodesWithText(movementPath).fetchSemanticsNodes().isNotEmpty() }
        detailList.performScrollToNode(hasText(movementPath))
        compose.onNodeWithText(movementPath).assertIsDisplayed()
        detailList.performScrollToNode(hasText("Print label"))
        compose.onNodeWithText("Print label").performClick()
        compose.runOnIdle { assertEquals("耗材仓库 / Audit Brand / Audit Material", printedLabel?.location) }
    }

    @Test fun settingsAccountBindingFollowsSelectedLanguage() {
        compose.setContent {
            Localized {
                SettingsContent(
                    contentPadding = PaddingValues(),
                    syncConfiguration = SyncConfiguration("device", "", "", false, "", ""),
                    appPreferences = AppPreferences(),
                    importLearningSummary = ImportLearningSummary(),
                    isBusy = false,
                    statusMessage = "",
                    layoutMode = CompactPreviewLayout,
                    selectedSection = SettingsSection.Sync,
                    onSelectSection = {},
                    onSaveSyncSettings = { _, _, _, _ -> },
                    onSaveAppPreferences = {},
                    onTestConnection = { _, _, _, _ -> },
                    onSyncNow = {},
                    onClearImportLearningMappings = {},
                )
            }
        }
        val settings = compose.onNodeWithTag("settings_detail_list")
        settings.performScrollToNode(hasText("Sign in with an account"))
        compose.onNodeWithText("Username").assertExists()
        compose.onNodeWithText("Sign in and link device").assertExists()
        compose.runOnIdle { language = "zh-CN" }
        settings.performScrollToNode(hasText("账户密码登录"))
        compose.onNodeWithText("用户名").assertExists()
        compose.onNodeWithText("登录并绑定设备").assertExists()
    }

    @Test fun quotationWorkspaceAndStoredQuoteDetailsAreEnglish() {
        val quote = JSONObject().put("id", "Q-TEST").put("material", "PLA Basic").put("grams", "100")
            .put("hours", "2").put("plates", "1").put("createdAt", 1730000000000L).put("total", 2000)
            .put("materialCents", 670).put("breakdownAvailable", true)
        compose.activity.getSharedPreferences("filament_quote_calculator", Context.MODE_PRIVATE).edit()
            .putString("quotes", JSONArray().put(quote).toString()).putString("quote_groups", "[]").commit()
        compose.setContent { Localized { FilamentQuoteWorkspaceScreen() } }
        assertNoChineseChrome()
        compose.onNodeWithText("Saved quotes", substring = true).performClick()
        compose.onNodeWithText("Q-TEST", substring = true).performClick()
        compose.onNodeWithText("Print parameters").assertExists()
        compose.onNodeWithText("Export PNG receipt").assertExists()
        assertNoChineseChrome()
    }

    @Test fun quoteSettingsFollowSelectedLanguage() {
        compose.setContent { Localized {
            Column(Modifier.verticalScroll(rememberScrollState())) { FilamentQuotePricingSettingsPane() }
        } }
        compose.onNodeWithText("Material prices").assertExists()
        compose.onNodeWithText("Save quote settings").performScrollTo().assertExists()
        assertNoChineseChrome()
    }

    @Test @Config(qualifiers = "en-w320dp-h640dp-normal-port-mdpi")
    fun allSixNavigationLabelsFitAt320dpWithLargeFonts() {
        compose.setContent { Localized {
            val original = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(original.density, 1.3f)) {
                Column(Modifier.requiredWidth(320.dp).background(MaterialTheme.colorScheme.background)) { VaultBottomNavigation(InventoryDestination.Inventory, {}) }
            }
        } }
        for (label in listOf("Component", "Filament", "Parts", "Home", "Records", "Settings")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertFalse(layouts.single().hasVisualOverflow, label)
        }
        compose.onNodeWithContentDescription("Component inventory").assertExists()
        saveScreenshot("navigation-en-320dp.png", compose.activity.window.decorView)
    }
    private fun saveScreenshot(name: String, view: android.view.View) {
        compose.waitForIdle()
        compose.runOnIdle {
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val output = java.io.File("build/reports/ui-screenshots", name)
            output.parentFile?.mkdirs()
            output.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
