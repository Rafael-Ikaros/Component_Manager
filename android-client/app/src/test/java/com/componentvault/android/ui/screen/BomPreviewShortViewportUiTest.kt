package com.componentvault.android.ui.screen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.componentvault.android.R
import com.componentvault.android.data.bom.BomParser
import com.componentvault.android.data.bom.BomReleaseLine
import com.componentvault.android.data.bom.BomReleasePreview
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w800dp-h360dp")
class BomPreviewShortViewportUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun shortPreviewCanScrollPastSummaryToManualSearchAndExport() {
        val context = RuntimeEnvironment.getApplication()
        val parsed = BomParser.parseCsv("SKU,Qty\nDEV23-003,1".toByteArray(), "Short viewport preview", 1)
        val requirement = parsed.requirements.single()
        val source = byteArrayOf(1)
        compose.runOnUiThread {
            ViewModelProvider(compose.activity)[BomImportSession::class.java].apply {
                initialized = true
                entryMode = BomImportMode.Bom
                selectedMode.value = BomImportMode.Bom
                fileBytes.value = source
                fileName.value = "dev23-bom-15-rows.xlsx"
                projectName.value = parsed.projectName
                expandedSearches.value = setOf(requirement.identity.canonicalKey)
                preview.value = BomReleasePreview(parsed, listOf(
                    BomReleaseLine(requirement, null, null, 0, null, emptyList()),
                ))
            }
        }
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth().height(240.dp)) {
                    BomImportScreen(InventoryViewModel(context), {}, BomImportMode.Bom)
                }
            }
        }
        compose.onNodeWithText(context.getString(R.string.v2_bom_ready_shortage, 0, 0)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.v2_bom_unmatched_skipped, 1, 0)).assertIsDisplayed()
        compose.onNodeWithTag("bom_preview_list").performScrollToNode(hasText(context.getString(R.string.v2_bom_show_cost_details)))
        compose.onNodeWithText(context.getString(R.string.v2_bom_show_cost_details)).performClick()
        compose.onNodeWithTag("bom_preview_list").performScrollToNode(hasText(context.getString(R.string.v2_bom_hide_cost_details)))
        compose.onNodeWithText(context.getString(R.string.v2_bom_hide_cost_details)).performClick()
        compose.onNodeWithTag("bom_preview_list").performScrollToNode(hasText(context.getString(R.string.bom_match_search_label)))
        compose.onNodeWithText(context.getString(R.string.bom_match_search_label))
            .performScrollTo().assertIsDisplayed().performClick().performTextInput("DEV23")
        compose.onNodeWithText("DEV23", substring = false).assertIsDisplayed()
        compose.onNodeWithTag("bom_preview_list").performScrollToNode(hasTestTag("bom_preview_export"))
        compose.onNodeWithTag("bom_preview_export").performScrollTo().assertIsDisplayed()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(context.getString(R.string.bom_match_inventory)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.bom_exit_project_title)).assertDoesNotExist()
        compose.runOnIdle {
            assertSame(source, ViewModelProvider(compose.activity)[BomImportSession::class.java].fileBytes.value)
        }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(context.getString(R.string.bom_exit_project_title)).assertIsDisplayed()
    }
}

