package com.componentvault.android.ui.screen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.componentvault.android.R
import com.componentvault.android.data.BatchJlcDraftStore
import com.componentvault.android.data.BatchJlcStatus
import com.componentvault.android.data.BatchJlcDraft
import com.componentvault.android.data.BatchCodeImportParser
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.InventoryRepository
import com.componentvault.android.model.AppPreferences
import com.componentvault.android.model.ComponentDraft
import com.componentvault.android.model.SyncConfiguration
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class BatchCodeImportUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var uiContext: android.content.Context
    private lateinit var repository: InventoryRepository
    private val sot23LocationId = "batch-test-package-sot23"
    private val smdLocationId = "batch-test-package-smd"
    private var committed = false

    @Before fun setup() = runBlocking {
        InventoryDatabaseHelper(context).let { helper ->
            try { context.deleteDatabase(helper.databaseName) } finally { helper.close() }
        }
        BatchJlcDraftStore(context).clear()
        repository = InventoryRepository(context)
        val helper = InventoryDatabaseHelper(context)
        try {
            val db = helper.writableDatabase
            val now = "2026-11-29T00:00:00Z"
            db.execSQL(
                "INSERT OR REPLACE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) " +
                    "VALUES('lcsc-root-ic','component','lcsc-component-library','集成电路','custom','ic',0,?,0)",
                arrayOf(now),
            )
            listOf(sot23LocationId to "SOT-23", smdLocationId to "SMD").forEach { (id, packageName) ->
                db.execSQL(
                    "INSERT OR REPLACE INTO inventory_groups(id,inventory_type,parent_id,name,source,source_key,sort_order,updated_at,deleted) " +
                        "VALUES(?,'component','lcsc-root-ic',?,'custom',?,0,?,0)",
                    arrayOf(id, packageName, "package:$packageName", now),
                )
                db.execSQL(
                    "INSERT OR REPLACE INTO storage_locations(id,name,updated_at,deleted) VALUES(?,?,?,0)",
                    arrayOf(id, "集成电路 / $packageName", now),
                )
            }
        } finally {
            helper.close()
        }
        assertTrue(repository.saveComponent(ComponentDraft(sku = "C70565", name = "Existing part", category = "集成电路",
            packageName = "SOT-23", location = sot23LocationId, description = "Existing metadata", quantity = 10, minStock = 1)).isSuccess)
    }

    private fun open() {
        compose.setContent {
            MaterialTheme {
                uiContext = androidx.compose.ui.platform.LocalContext.current
                BatchJlcInboundScreen(
                    appPreferences = AppPreferences(),
                    syncConfiguration = SyncConfiguration("test", "", "", false, "", ""),
                    onDismiss = {},
                    onCommitted = { committed = true },
                )
            }
        }
        // Wait for the first screen's actual loaded action. A Capture chip exists
        // before the draft is restored, so waiting for the chip alone races the
        // LaunchedEffect that converts legacy Ready rows to Pending.
        val scanEnabled = hasText(context.getString(R.string.batch_scan)) and isEnabled()
        val retryPendingEnabled = hasText(context.getString(R.string.batch_retry_pending)) and isEnabled()
        compose.waitUntil(15_000) {
            compose.onAllNodes(scanEnabled).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(retryPendingEnabled).fetchSemanticsNodes().isNotEmpty()
        }
        // The import action lives on the Capture tab, including when the restored
        // draft initially opens on Pending.
        compose.onNodeWithText(context.getString(R.string.batch_tab_capture, 0)).performClick()
        val action = hasText(context.getString(R.string.batch_codes_title))
        compose.onNodeWithTag("batch_inbound_list").performScrollToNode(action)
        compose.waitUntil(10_000) { compose.onAllNodes(action and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(action).performClick()
    }

    private fun parse() {
        // The dialog can render before the asynchronous draft load has finished.
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(context.getString(R.string.batch_codes_parse)) and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(context.getString(R.string.batch_codes_parse)).performClick()
    }

    @Test fun parsedCodesUseExistingMetadataAndOnlyCommitAfterReview() {
        open()
        compose.onNodeWithTag("batch_codes_input").performScrollTo().performTextReplacement("C70565 2\nC70565 3")
        parse()
        val store = BatchJlcDraftStore(context)
        waitForReviewedImport()
        val row = store.load().rows.single()
        assertEquals(BatchJlcStatus.Ready, row.status)
        assertEquals("5", row.quantityText)
        assertEquals("Existing part", row.name)
        assertEquals(sot23LocationId, row.location)
        assertEquals(10, runBlocking { repository.loadComponents().single().quantity })
        compose.onNodeWithText(context.getString(R.string.batch_commit)).performClick()
        compose.waitUntil(10_000) { committed }
        compose.onNodeWithTag("batch_inbound_list").performScrollToIndex(0)
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(context.getString(R.string.batch_tab_review, 0)) and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(BatchJlcStatus.Committed, store.load().rows.single().status)
        assertEquals(15, runBlocking { repository.loadComponents().single().quantity })
    }

    @Test fun invalidSecondLineLeavesDraftAndInventoryUnchanged() {
        open()
        compose.onNodeWithTag("batch_codes_input").performScrollTo().performTextReplacement("C70565 2\nC70565 0")
        parse()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("第 2 行：", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(BatchJlcDraftStore(context).load().rows.isEmpty())
        assertEquals(10, runBlocking { repository.loadComponents().single().quantity })
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun longPasteKeepsBothImportActionsVisibleAndParsesEveryLine() {
        open()
        val text = (1..20).joinToString("\n") { "C70565 1" }
        compose.onNodeWithTag("batch_codes_input").performScrollTo().performTextReplacement(text)

        compose.onNodeWithTag("batch_codes_xlsx").assertIsDisplayed()
        compose.onNodeWithTag("batch_codes_parse").assertIsDisplayed()
        parse()
        waitForReviewedImport()

        val quantity = context.getString(R.string.batch_selected_quantity, 20L)
        compose.onNodeWithTag("batch_inbound_list").performScrollToNode(hasText(quantity))
        compose.onNodeWithText(quantity).assertIsDisplayed()
        assertEquals("20", BatchJlcDraftStore(context).load().rows.single().quantityText)
        assertEquals(10, runBlocking { repository.loadComponents().single().quantity })
    }

    private fun openCorrectedImport() : BatchJlcDraft {
        runBlocking {
            for (sku in listOf("C123", "C456")) assertTrue(repository.saveComponent(ComponentDraft(
                sku = sku, name = sku, category = "集成电路", packageName = "SMD", location = smdLocationId,
                description = "", quantity = 10, minStock = 1)).isSuccess)
        }
        val original = BatchJlcDraft(rows = BatchCodeImportParser.text("C123 2\nC456 3", smdLocationId, setOf(smdLocationId))
            .mapIndexed { index, row ->
                row.copy(status = BatchJlcStatus.Ready, selected = index != 0, name = "Manual name $index",
                    category = "Manual category", packageName = "Manual package",
                    purchaseAmount = if (index == 0) "12.34" else "23.45")
            })
        BatchJlcDraftStore(context).save(original)
        open()
        compose.onNodeWithTag("batch_codes_input").performScrollTo().performTextReplacement("C123 2\nC456 4")
        parse()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(context.getString(R.string.batch_codes_replace))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(uiContext.getString(R.string.batch_codes_overlap_row, "C123", "2", "2"), substring = true).assertExists()
        compose.onNodeWithText(uiContext.getString(R.string.batch_codes_overlap_row, "C456", "3", "4"), substring = true).assertExists()
        compose.onNodeWithText(context.getString(R.string.batch_codes_overlap_amount_review, "23.45")).assertExists()
        val normalized = BatchJlcDraftStore(context).load()
        assertEquals(original.sessionId, normalized.sessionId)
        assertEquals(original.rows.map { it.copy(status = BatchJlcStatus.Pending, location = "") }, normalized.rows)
        return normalized
    }

    private fun waitForReviewedImport() {
        val commit = hasText(context.getString(R.string.batch_commit))
        compose.waitUntil(15_000) { compose.onAllNodes(commit).fetchSemanticsNodes().isNotEmpty() }
        val list = compose.onNodeWithTag("batch_inbound_list")
        list.performScrollToIndex(0)
        // The selected review tab is enabled once processing and draft saving finish.
        compose.waitUntil(15_000) {
            compose.onAllNodes(isSelected() and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(commit).assertIsNotEnabled()
        val automatic = hasText(context.getString(R.string.manual_storage_auto_action))
        list.performScrollToNode(automatic)
        compose.onNode(automatic).performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodes(commit and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun correctedReimportDoesNotChangeDraftBeforeChoiceAndReplaceUsesNewQuantities() {
        val original = openCorrectedImport()
        compose.onNodeWithTag("batch_codes_replace").performClick()
        waitForReviewedImport()
        val rows = BatchJlcDraftStore(context).load().rows
        assertEquals(listOf("2", "4"), rows.map { it.quantityText })
        assertEquals(listOf("C123", "C456"), rows.map { it.sku })
        assertEquals(original.rows.map { it.id }, rows.map { it.id })
        assertTrue(rows.all { it.status == BatchJlcStatus.Ready })
        assertTrue(rows.all { it.category == "集成电路" && it.packageName == "SMD" && it.location == smdLocationId })
        assertTrue(runBlocking { repository.loadComponents() }.all { it.quantity == 10 })
    }

    @Test fun explicitAppendRetainsOriginalRowsAndCancelLeavesThemUnchanged() {
        val original = openCorrectedImport()
        compose.onNodeWithText(context.getString(R.string.action_cancel)).performClick()
        assertEquals(original, BatchJlcDraftStore(context).load())
        parse()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(context.getString(R.string.batch_codes_append))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("batch_codes_append").performClick()
        waitForReviewedImport()
        val rows = BatchJlcDraftStore(context).load().rows
        assertEquals(mapOf("C123" to 4, "C456" to 7), rows.groupBy { it.sku }
            .mapValues { (_, values) -> values.sumOf { it.quantityText.toInt() } })
        assertEquals(4, rows.map { it.id }.distinct().size)
    }

    @Test fun committedOverlapDisablesReplacement() {
        val original = BatchJlcDraft(rows = BatchCodeImportParser.text("C70565 2")
            .map { it.copy(status = BatchJlcStatus.Committed) })
        BatchJlcDraftStore(context).save(original)
        open()
        compose.onNodeWithTag("batch_codes_input").performScrollTo().performTextReplacement("C70565 4")
        parse()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(context.getString(R.string.batch_codes_replace))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("batch_codes_replace").assertIsNotEnabled()
        assertEquals(original, BatchJlcDraftStore(context).load())
    }
}
