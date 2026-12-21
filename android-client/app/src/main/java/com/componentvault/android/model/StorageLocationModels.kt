package com.componentvault.android.model

data class StorageLocationRecord(
    val id: String,
    val name: String,
    val updatedAt: String,
    val deleted: Boolean = false,
    val kind: StorageLocationKind? = null,
) {
    val isSelectablePhysical: Boolean get() = !deleted && (kind == null || kind == StorageLocationKind.Physical)
}

enum class StorageLocationKind {
    Physical,
    Package,
    NeedsReview,
}

enum class StorageLocationSaveIntent {
    Create,
    Edit,
}

data class ComponentAllocationRecord(
    val componentId: String,
    val locationId: String,
    val locationName: String,
    val quantity: Int,
)
