package com.componentvault.android.data

import android.app.Application
import android.content.Context
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import com.componentvault.android.data.FilamentRfidDeliveryState.Status

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FilamentRfidDeliveryStateTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val tags = listOf("AABBCCDD", "11223344")
    private val json = "[\"AABBCCDD\",\"11223344\"]"
    private fun preferences() = context.getSharedPreferences("rfid-receipts", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    private fun identity(server: String = "server", scope: String = "admin:0") =
        JSONObject().put("server_id", server).put("account_id", "admin").put("inventory_scope", scope)
    private val modern get() = JSONObject().put("filament_rfid_protocol", 1)

    @Test fun oldServerStaysLimitedUntilUpgradeAndActualReceipt() {
        val p = preferences()
        assertEquals(Status.Unknown, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.observe(p, identity(), JSONObject())
        assertEquals(Status.LegacyServer, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.acknowledge(p, mapOf("spool" to json))
        assertEquals(Status.LegacyServer, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.observe(p, identity(), modern)
        assertEquals(Status.Pending, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.acknowledge(p, mapOf("spool" to json))
        val reopened = context.getSharedPreferences("rfid-receipts", Context.MODE_PRIVATE)
        assertEquals(Status.Confirmed, FilamentRfidDeliveryState.status(reopened, "spool", tags))
        assertEquals(Status.Pending, FilamentRfidDeliveryState.status(p, "spool", listOf(tags[0], "55667788")))
        FilamentRfidDeliveryState.observe(p, identity(), JSONObject())
        assertEquals(Status.LegacyServer, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.observe(p, identity(), modern)
        assertEquals(Status.Pending, FilamentRfidDeliveryState.status(p, "spool", tags))
    }

    @Test fun endpointAccountScopeAndConfigChangesInvalidateConfirmation() {
        val p = preferences()
        FilamentRfidDeliveryState.observe(p, identity(), modern)
        FilamentRfidDeliveryState.acknowledge(p, mapOf("spool" to json))
        p.edit().putInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 1).commit()
        assertEquals(Status.Unknown, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.observe(p, identity(), modern)
        assertEquals(Status.Pending, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.acknowledge(p, mapOf("spool" to json))
        FilamentRfidDeliveryState.observe(p, identity(server = "another-server"), modern)
        assertEquals(Status.Pending, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.acknowledge(p, mapOf("spool" to json))
        FilamentRfidDeliveryState.observe(p, identity(server = "another-server", scope = "shared:1"), modern)
        assertEquals(Status.Pending, FilamentRfidDeliveryState.status(p, "spool", tags))
        FilamentRfidDeliveryState.acknowledge(p, mapOf("spool" to json))
        p.edit().putString(InventoryPreferenceKeys.BOUND_ACCOUNT_ID, "different-account").commit()
        assertEquals(Status.Unknown, FilamentRfidDeliveryState.status(p, "spool", tags))
    }

    @Test fun missingAcceptedIdRevokesOldReceiptOnlyForAttemptedSpool() {
        val p = preferences()
        FilamentRfidDeliveryState.observe(p, identity(), modern)
        FilamentRfidDeliveryState.acknowledge(p, mapOf("spool" to json, "other" to json))
        FilamentRfidDeliveryState.acknowledge(p, emptyMap(), setOf("spool"))
        assertEquals(Status.Pending, FilamentRfidDeliveryState.status(p, "spool", tags))
        assertEquals(Status.Confirmed, FilamentRfidDeliveryState.status(p, "other", tags))
    }
}
