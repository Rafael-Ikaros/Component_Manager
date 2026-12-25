package com.componentvault.android.ui.screen

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.componentvault.android.R
import com.componentvault.android.data.FilamentRfidDeliveryState
import com.componentvault.android.data.InventoryPreferenceKeys
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FilamentIdentifierBlockTest {
    @get:Rule val compose = createComposeRule()
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val identity get() = JSONObject().put("server_id", "server").put("account_id", "admin").put("inventory_scope", "admin:0")
    private fun preferences() = context.getSharedPreferences(InventoryPreferenceKeys.PREFS_NAME, Context.MODE_PRIVATE)
        .also { it.edit().clear().commit() }
    private fun bColor(): Color {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("filament_rfid_side_b").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single().layoutInput.style.color
    }

    @Test fun orangeBAndHintUpdateOnlyAfterReceipt() {
        val p = preferences()
        FilamentRfidDeliveryState.observe(p, identity, JSONObject())
        val scheme = lightColorScheme()
        compose.setContent { MaterialTheme(colorScheme = scheme) {
            FilamentIdentifierBlock("spool", "Bambu Lab", "CUSTOM", listOf("AABBCCDD", "11223344"))
        } }
        compose.onNodeWithText("CUSTOM").assertExists()
        compose.onNodeWithTag("filament_rfid_side_b").assertTextContains("11223344", substring = true)
        compose.onNodeWithTag("filament_rfid_delivery_hint").assertTextContains(context.getString(R.string.rfid_dual_legacy_hint))
        assertEquals(Color(0xFF9A4D00), bColor())
        compose.runOnIdle { FilamentRfidDeliveryState.observe(p, identity, JSONObject().put("filament_rfid_protocol", 1)) }
        compose.onNodeWithTag("filament_rfid_delivery_hint").assertTextContains(context.getString(R.string.rfid_dual_pending_hint))
        assertEquals(Color(0xFF9A4D00), bColor())
        compose.runOnIdle { FilamentRfidDeliveryState.acknowledge(p, mapOf("spool" to "[\"AABBCCDD\",\"11223344\"]")) }
        compose.onNodeWithTag("filament_rfid_delivery_hint").assertDoesNotExist()
        assertEquals(scheme.onSurface, bColor())
    }

    @Test fun singleTagDoesNotShowUploadWarning() {
        val p = preferences()
        FilamentRfidDeliveryState.observe(p, identity, JSONObject())
        val scheme = lightColorScheme()
        compose.setContent { MaterialTheme(colorScheme = scheme) {
            FilamentIdentifierBlock("spool", "Bambu Lab", "RFID:AABBCCDD", listOf("AABBCCDD"))
        } }
        compose.onNodeWithTag("filament_rfid_delivery_hint").assertDoesNotExist()
        assertEquals(scheme.onSurface, bColor())
    }

    @Test fun clearSecondTagShowsConfirmationDialogAndInvokesCallback() {
        val p = preferences()
        FilamentRfidDeliveryState.observe(p, identity, JSONObject().put("filament_rfid_protocol", 1))
        var cleared = 0
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                FilamentIdentifierBlock(
                    id = "spool",
                    brand = "Bambu Lab",
                    sku = "RFID:AABBCCDD",
                    tags = listOf("AABBCCDD", "11223344"),
                    onClearSecondTag = { cleared++ },
                )
            }
        }
        compose.onNodeWithTag("filament_rfid_clear_side_b").assertExists().performClick()
        compose.onNodeWithText(context.getString(R.string.rfid_dual_clear_side_b_confirm, "AABBCCDD")).assertExists()
        compose.onNodeWithTag("filament_rfid_clear_side_b_confirm").performClick()
        compose.runOnIdle { assertEquals(1, cleared) }
    }
}
