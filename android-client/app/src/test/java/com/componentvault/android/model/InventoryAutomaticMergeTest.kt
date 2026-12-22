package com.componentvault.android.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InventoryAutomaticMergeTest {
    private val existing = InventoryTransferReview(
        InventoryTransferDirection.Push,
        mapOf("components" to 164, "filament_inventory" to 5, "stock_movements" to 445,
            "typed_inventory_movements" to 64),
        "remote", "local", "server", "account", 0,
    )

    @Test fun migrationNeedsReviewBeforeTheFirstAutomaticMerge() {
        assertTrue(existing.needsAutomaticMergeConfirmation)
    }

    @Test fun acknowledgedAutomaticPushDoesNotPromptForAnExistingDestination() {
        val review = existing.copy(automaticMergeAcknowledged = true)
        assertFalse(review.needsAutomaticMergeConfirmation)
        assertTrue(review.needsConfirmation) // Explicit push retains its mode selector.
    }

    @Test fun warehouseChangeStillRequiresReviewAfterAcknowledgement() {
        assertTrue(existing.copy(automaticMergeAcknowledged = true, warehouseChanged = true)
            .needsAutomaticMergeConfirmation)
        assertTrue(existing.copy(counts = emptyMap(), automaticMergeAcknowledged = true, warehouseChanged = true)
            .needsAutomaticMergeConfirmation)
    }

    @Test fun emptyDestinationCanMergeWithoutShowingAMigrationDialog() {
        assertFalse(existing.copy(counts = emptyMap()).needsAutomaticMergeConfirmation)
    }

    @Test fun pullNeverSkipsItsConfirmationBecauseAPushWasAcknowledged() {
        val pull = existing.copy(direction = InventoryTransferDirection.Pull, automaticMergeAcknowledged = true)
        assertTrue(pull.needsAutomaticMergeConfirmation)
        assertTrue(pull.needsConfirmation)
    }
}
