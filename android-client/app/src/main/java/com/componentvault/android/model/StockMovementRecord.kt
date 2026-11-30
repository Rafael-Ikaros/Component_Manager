package com.componentvault.android.model

data class StockMovementRecord(
    val id: String,
    val componentId: String,
    val componentSku: String,
    val componentName: String,
    val movementType: String,
    val quantity: Int,
    val reason: String,
    val note: String,
    val happenedAt: String,
    val updatedAt: String,
    val deleted: Boolean,
    val purchaseAmount: String? = null,
    val costAmount: String? = null,
    val locationId: String? = null,
    val destinationLocationId: String? = null,
    val inventoryType: String = "component",
    val quantityText: String? = null,
    val quantityUnit: String? = null,
    val sourceWarehousePath: String? = null,
    val destinationWarehousePath: String? = null,
) {
    /** Stored inbound/outbound quantities are magnitudes; adjustment quantities are signed. */
    val quantityChange: Long
        get() = when (movementType.lowercase(java.util.Locale.ROOT)) {
            "inbound" -> kotlin.math.abs(quantity.toLong())
            "outbound" -> -kotlin.math.abs(quantity.toLong())
            "transfer" -> 0L
            else -> quantity.toLong()
        }

    /** Keeps fractional consumable quantities intact in history while preserving legacy counts. */
    val typedQuantityLabel: String?
        get() {
            if (inventoryType == "component") return null
            val raw = quantityText ?: return null
            val parsed = raw.toBigDecimalOrNull() ?: return "$raw ${quantityUnit.orEmpty()}".trim()
            if (movementType.equals("adjustment", ignoreCase = true) && parsed.compareTo(java.math.BigDecimal.ZERO) == 0 && (reason.contains("转移") || reason.contains("category transfer", ignoreCase = true))) {
                return "分类转移"
            }
            val signed = when (movementType.lowercase(java.util.Locale.ROOT)) {
                "inbound" -> parsed.abs()
                "outbound" -> parsed.abs().negate()
                else -> parsed
            }
            return signed.stripTrailingZeros().toPlainString() + quantityUnit?.let { " $it" }.orEmpty()
        }
}
