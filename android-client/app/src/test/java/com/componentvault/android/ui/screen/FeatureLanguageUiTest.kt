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
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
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
    private var registeredInventoryDockAction by mutableStateOf<(() -> Unit)?>(null)

    @Composable private fun Localized(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val configuration = Configuration(LocalConfiguration.current).apply { setLocale(Locale.forLanguageTag(language)) }
        val context = base.createConfigurationContext(configuration)
        CompositionLocalProvider(
            androidx.activity.compose.LocalActivityResultRegistryOwner provides compose.activity,
            LocalContext provides context, LocalConfiguration provides configuration) {
            ProvideComponentVaultStrings(runtimeComponentVaultStrings()) { MaterialTheme { content() } }
        }
    }

    private fun setTypedInventoryWithBottomDock(inventoryType: String) {
        registeredInventoryDockAction = null
        val destination = if (inventoryType == "filament") InventoryDestination.FilamentInventory
            else InventoryDestination.PartsInventory
        compose.setContent {
            Localized {
                val updateDockAction: ((() -> Unit)?) -> Unit = remember {
                    { action -> registeredInventoryDockAction = action }
                }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Box(Modifier.weight(1f)) {
                        TypedInventoryScreen(
                            contentPadding = PaddingValues(),
                            inventoryType = inventoryType,
                            dockAction = true,
                            onDockActionChange = updateDockAction,
                        )
                    }
                    InventoryBottomNavigationDock(
                        destination = destination,
                        onDestinationChange = {},
                        action = registeredInventoryDockAction,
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
        compose.waitUntil(5_000) { registeredInventoryDockAction != null }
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
        compose.waitUntil(5_000) { registeredInventoryDockAction != null }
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
