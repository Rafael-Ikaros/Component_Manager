package com.componentvault.android.data

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FilamentRfidScanGateTest {
    @Test
    fun defaultDelayProtectsRapidTagSwitchesForNineHundredMilliseconds() {
        val gate = FilamentRfidScanGate()
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("AABB", 1_000))
        gate.finish("AABB", success = false)
        assertEquals(FilamentRfidScanGate.Decision.COOLDOWN, gate.tryStart("CCDD", 1_899))
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("CCDD", 1_900))
        gate.finish("CCDD", success = true)
    }

    @Test
    fun duplicateSuccessfulUidIsRejected() {
        val gate = FilamentRfidScanGate(minimumIntervalMillis = 500)
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("a1b2", 1_000))
        gate.finish("A1B2", success = true)
        assertTrue(gate.hasRead("a1b2"))
        assertEquals(FilamentRfidScanGate.Decision.DUPLICATE, gate.tryStart("A1B2", 2_000))
        assertEquals(1, gate.successfulCount())
    }

    @Test
    fun failedReadCanRetryAfterCooldown() {
        val gate = FilamentRfidScanGate(minimumIntervalMillis = 500)
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("00112233", 1_000))
        gate.finish("00112233", success = false)
        assertFalse(gate.hasRead("00112233"))
        assertEquals(FilamentRfidScanGate.Decision.COOLDOWN, gate.tryStart("00112233", 1_100))
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("00112233", 1_600))
        gate.finish("00112233", success = true)
        assertTrue(gate.hasRead("00112233"))
    }

    @Test
    fun scansAreSerializedAndCooldownProtectsRapidCallbacks() {
        val gate = FilamentRfidScanGate(minimumIntervalMillis = 500)
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("A", 1_000))
        assertEquals(FilamentRfidScanGate.Decision.BUSY, gate.tryStart("B", 1_100))
        gate.finish("A", success = false)
        assertEquals(FilamentRfidScanGate.Decision.COOLDOWN, gate.tryStart("B", 1_200))
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("B", 1_600))
    }

    @Test
    fun existingInventoryUidsCanBeSeededAndRemovedFromSessionDeduplication() {
        val gate = FilamentRfidScanGate()
        gate.markRead("aabbccdd")
        assertEquals(FilamentRfidScanGate.Decision.DUPLICATE, gate.tryStart("AABBCCDD", 1_000))
        gate.forget("aabbccdd")
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("AABBCCDD", 2_000))
    }

    @Test
    fun clearingBatchAllowsItsTagsToBeScannedAgain() {
        val gate = FilamentRfidScanGate()
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("11223344", 1_000))
        gate.finish("11223344", success = true)
        gate.clearSuccessful()
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("11223344", 2_000))
    }

    @Test
    fun clearingBatchKeepsUidsAlreadyPresentInLocalInventoryBlocked() {
        val gate = FilamentRfidScanGate()
        gate.markRead("AA BB CC DD")
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("11223344", 1_000))
        gate.finish("11223344", success = true)

        gate.clearSuccessful(preservedUids = listOf("aabbccdd"))

        assertEquals(FilamentRfidScanGate.Decision.DUPLICATE, gate.tryStart("AA BB CC DD", 2_000))
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("11223344", 3_000))
    }

    @Test
    fun blankUidIsRejectedWithoutLockingScanner() {
        val gate = FilamentRfidScanGate()
        assertEquals(FilamentRfidScanGate.Decision.INVALID_UID, gate.tryStart("   ", 1_000))
        assertEquals(FilamentRfidScanGate.Decision.ACCEPTED, gate.tryStart("ABCD", 2_000))
    }
}
