package com.componentvault.android.model

enum class InventoryTransferDirection { Push, Pull }
enum class InventoryTransferMode { Merge, Replace }

/** A reviewed destination snapshot. Both endpoint and inventory changes invalidate it. */
data class InventoryTransferReview(
    val direction: InventoryTransferDirection,
    val counts: Map<String, Int>,
    val destinationRevision: String,
    val localRevision: String,
    val serverId: String,
    val accountId: String,
    val configurationGeneration: Int,
    val inventoryScope: String = "",
    val warehouseChanged: Boolean = false,
    val automaticMergeAcknowledged: Boolean = false,
) {
    val hasData: Boolean get() = counts.values.any { it > 0 }
    val needsConfirmation: Boolean get() = warehouseChanged || hasData
    val needsAutomaticMergeConfirmation: Boolean
        get() = if (direction == InventoryTransferDirection.Push)
            warehouseChanged || (hasData && !automaticMergeAcknowledged)
        else needsConfirmation
}
