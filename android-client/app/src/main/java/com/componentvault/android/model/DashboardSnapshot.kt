package com.componentvault.android.model

data class DashboardSnapshot(
    val componentCount: Int,
    val totalUnits: Int,
    val lowStockCount: Int,
    val movementCount: Int,
    val typedLowStockItems: List<TypedLowStockItem> = emptyList(),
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

