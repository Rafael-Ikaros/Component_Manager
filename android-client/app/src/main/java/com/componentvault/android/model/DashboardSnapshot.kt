package com.componentvault.android.model

data class DashboardSnapshot(
    val componentCount: Int,
    val totalUnits: Int,
    val lowStockCount: Int,
    val movementCount: Int,
    val typedLowStockItems: List<TypedLowStockItem> = emptyList(),
    val filamentRecordCount: Int = 0,
    val partsRecordCount: Int = 0,
)

data class TypedLowStockItem(
    val id: String,
    val inventoryType: String,
    val name: String,
    val subtitle: String,
    val quantity: String,
    val unit: String,
    val minimum: String,
)

