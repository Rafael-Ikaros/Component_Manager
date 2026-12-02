package com.componentvault.android.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.componentvault.android.model.OperationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class InventoryWorkbookService(
    private val databaseHelper: InventoryDatabaseHelper,
    private val inventoryImageStore: InventoryImageStore,
) {
    suspend fun exportInventoryWorkbook(): ByteArray = withContext(Dispatchers.IO) {
        databaseHelper.readableDatabase.use { db ->
            db.beginTransaction()
            try {
                val snapshot = readWorkbookSnapshot(db)
                val images = snapshot.components.mapNotNull { component ->
                    component.description?.let(inventoryImageStore::resolve)?.let { component.id to it }
                }.toMap()
                val bytes = InventoryWorkbookWriter.write(snapshot.copy(images = images))
                InventoryWorkbookCodec.parse(bytes)
                bytes
            } finally {
                db.endTransaction()
            }
        }
    }

    suspend fun previewInventoryWorkbook(bytes: ByteArray): InventoryRepository.WorkbookPreview =
        withContext(Dispatchers.IO) {
            val workbook = InventoryWorkbookCodec.parse(bytes)
            databaseHelper.readableDatabase.use { db ->
                db.beginTransaction()
                try {
                    val ids = querySet(db, "SELECT id FROM components")
                    val skus = querySet(db, "SELECT UPPER(sku) FROM components")
                    val movementIds = querySet(db, "SELECT id FROM stock_movements")
                    val conflictingComponents = workbook.movements
                        .filter { it.id in movementIds }
                        .map { it.componentId }
                        .toSet()
                    val fresh = freshComponents(workbook, ids, skus, conflictingComponents)
                    val warnings = buildList {
                        addAll(workbook.warnings)
                        if (conflictingComponents.isNotEmpty()) {
                            add("部分流水 ID 已存在；对应组件将按新记录合并规则跳过。")
                        }
                    }
                    val physicalLocations = backupLocations(workbook, fresh)
                    val existingLocations = querySet(db, "SELECT id FROM storage_locations")
                    InventoryRepository.WorkbookPreview(
                        workbook = workbook,
                        newComponentCount = fresh.size,
                        skippedComponentCount = workbook.components.size - fresh.size,
                        newLocationCount = physicalLocations.count { it.id !in existingLocations },
                        warnings = warnings,
                    )
                } finally {
                    db.endTransaction()
                }
            }
        }

    suspend fun restoreInventoryWorkbook(
        preview: InventoryRepository.WorkbookPreview,
    ): OperationResult = withContext(Dispatchers.IO) {
        val createdImages = mutableListOf<String>()
        runCatching {
            databaseHelper.writableDatabase.use { db ->
                db.beginTransaction()
                try {
                    val workbook = preview.workbook
                    check(!db.rawQuery(
                        "SELECT 1 FROM inventory_backup_imports WHERE fingerprint = ?",
                        arrayOf(workbook.fingerprint),
                    ).use { it.moveToFirst() }) { "该备份已经导入。" }

                    val ids = querySet(db, "SELECT id FROM components")
                    val skus = querySet(db, "SELECT UPPER(sku) FROM components")
                    val movementIds = querySet(db, "SELECT id FROM stock_movements")
                    val conflictingComponents = workbook.movements
                        .filter { it.id in movementIds }
                        .map { it.componentId }
                        .toSet()
                    val selected = freshComponents(workbook, ids, skus, conflictingComponents)
                        .map { attachImage(it, workbook, createdImages) }
                    val selectedIds = selected.map { it.id }.toSet()
                    val now = utcNow()
                    // The legacy workbook may contain categories/packages that do not
                    // exist in the current warehouse tree. Build the full current path
                    // before inserting inventory so each imported component can be
                    // assigned atomically to its own package leaf.
                    val packageLocations = selected.associate { component ->
                        val category = component.category.trim()
                        val packageName = component.packageName.trim()
                        val usableCategory = category.isNotBlank() && category !in setOf("未分类", "未指定类别")
                        val usablePackage = packageName.isNotBlank() && packageName !in setOf("未知封装", "未指定封装")
                        component.id to if (!component.deleted && usableCategory && usablePackage) {
                            WarehouseTreeRepository.ensureComponentPackageLeaf(
                                db = db,
                                category = category,
                                packageName = packageName,
                                now = now,
                                enqueueChanges = true,
                            )
                        } else null
                    }
                    val restorePhysicalStock = workbook.source == WorkbookSource.ComponentVault
                    val restoredAllocations = if (restorePhysicalStock) {
                        workbook.allocations.filter { it.componentId in selectedIds }.groupBy(WorkbookAllocation::componentId)
                    } else emptyMap()
                    if (restorePhysicalStock) {
                        backupLocations(workbook, selected).forEach { location ->
                            db.insertWithOnConflict("storage_locations", null, ContentValues().apply {
                                put("id", location.id)
                                put("name", location.name)
                                put("updated_at", location.updatedAt)
                                put("deleted", if (location.deleted) 1 else 0)
                            }, SQLiteDatabase.CONFLICT_IGNORE)
                        }
                    }
                    selected.forEach { component ->
                        val packageId = packageLocations[component.id]
                        db.insertOrThrow("components", null, ContentValues().apply {
                            put("id", component.id)
                            put("sku", component.sku)
                            put("name", component.name)
                            put("category", component.category)
                            put("package_name", component.packageName)
                            put("location", if (restorePhysicalStock) component.location else packageId.orEmpty())
                            put("description", component.description)
                            put("quantity", component.quantity)
                            put("min_stock", component.minStock)
                            put("updated_at", component.updatedAt)
                            put("deleted", if (component.deleted) 1 else 0)
                            put("base_updated_at", component.baseUpdatedAt)
                            put("inventory_unit_cost", component.inventoryUnitCost)
                        })
                        if (!component.deleted && packageId != null) {
                            db.insertWithOnConflict("component_group_assignments", null, ContentValues().apply {
                                put("component_id", component.id)
                                put("group_id", packageId)
                                put("classification_method", "automatic")
                                put("confidence", 100)
                                put("updated_at", now)
                                put("deleted", 0)
                            }, SQLiteDatabase.CONFLICT_REPLACE)
                            enqueueEntity(db, "component_group_assignment", component.id, now)
                        }
                        if (restorePhysicalStock) {
                            restoredAllocations[component.id].orEmpty().forEach { allocation ->
                                if (!component.deleted && allocation.quantity > 0) {
                                    val active = db.rawQuery("SELECT 1 FROM storage_locations WHERE id=? AND deleted=0",
                                        arrayOf(allocation.locationId)).use { it.moveToFirst() }
                                    check(active) { "备份的库存库位 ${allocation.locationId} 已停用，请先恢复该库位。" }
                                }
                                setAllocationQuantity(db, component.id, allocation.locationId, allocation.quantity)
                            }
                        } else if (!component.deleted && packageId != null) {
                            setAllocationQuantity(db, component.id, packageId, component.quantity)
                        }
                    }
                    if (workbook.source == WorkbookSource.ComponentVault) {
                        restoreOriginalMovements(db, workbook, selectedIds)
                    } else {
                        createInitialMovements(db, workbook, selected, packageLocations, now)
                    }
                    // Repair classification links without changing the restored stock.
                    InventoryClassificationService.classifyUnassigned(db, selectedIds)
                    selected.forEach { component ->
                        enqueueEntity(db, "component", component.id, component.updatedAt)
                    }
                    selected.forEach { component ->
                        val assigned = db.rawQuery(
                            "SELECT 1 FROM component_group_assignments WHERE component_id=? AND deleted=0",
                            arrayOf(component.id),
                        ).use { it.moveToFirst() }
                        if (assigned) verifyAllocationTotal(db, component.id, component.quantity)
                    }
                    db.insertOrThrow("inventory_backup_imports", null, ContentValues().apply {
                        put("fingerprint", workbook.fingerprint)
                        put("source", workbook.source.name)
                        put("imported_at", now)
                    })
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            OperationResult(
                true,
                "已新增导入 ${preview.newComponentCount} 个元器件；跳过 ${preview.skippedComponentCount} 个现有记录。",
            )
        }.getOrElse { error ->
            createdImages.forEach(inventoryImageStore::delete)
            OperationResult(false, error.message ?: "库存恢复失败。")
        }
    }

    private fun querySet(db: SQLiteDatabase, sql: String): Set<String> =
        db.rawQuery(sql, null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    private fun freshComponents(
        workbook: InventoryWorkbook,
        ids: Set<String>,
        skus: Set<String>,
        conflictingMovementComponents: Set<String>,
    ): List<WorkbookComponent> = workbook.components.filter {
        it.id !in ids && it.sku.uppercase() !in skus && it.id !in conflictingMovementComponents
    }

    private fun backupLocations(workbook: InventoryWorkbook, components: List<WorkbookComponent>): List<WorkbookLocation> {
        if (workbook.source != WorkbookSource.ComponentVault) return emptyList()
        val ids = components.mapTo(mutableSetOf(), WorkbookComponent::id)
        val locations = components.mapTo(mutableSetOf(), WorkbookComponent::location)
        workbook.allocations.filter { it.componentId in ids }.forEach { locations += it.locationId }
        workbook.movements.filter { it.componentId in ids }.forEach {
            it.locationId?.let(locations::add)
            it.destinationLocationId?.let(locations::add)
        }
        return workbook.locations.filter { it.id in locations }
    }

    private fun attachImage(
        component: WorkbookComponent,
        workbook: InventoryWorkbook,
        createdImages: MutableList<String>,
    ): WorkbookComponent {
        val image = workbook.images[component.id] ?: return component
        val marker = WorkbookImageCodec.marker(image)
        if (!inventoryImageStore.exists(marker)) createdImages += marker
        inventoryImageStore.persist(image)
        if (workbook.source == WorkbookSource.ComponentVault &&
            component.description?.lineSequence()?.any { it == marker } == true
        ) {
            return component
        }
        val description = component.description.orEmpty().lineSequence()
            .filterNot { it.startsWith("本地图片：") }
            .joinToString("\n")
            .trim()
            .let { base -> listOf(base, marker).filter { it.isNotBlank() }.joinToString("\n") }
        return component.copy(description = description)
    }

    private fun restoreOriginalMovements(
        db: SQLiteDatabase,
        workbook: InventoryWorkbook,
        selectedIds: Set<String>,
    ) {
        workbook.movements.filter { it.componentId in selectedIds }.forEach { movement ->
            db.insertOrThrow("stock_movements", null, ContentValues().apply {
                put("id", movement.id)
                put("component_id", movement.componentId)
                put("movement_type", movement.type)
                put("quantity", movement.quantity)
                put("reason", movement.reason)
                put("note", movement.note)
                put("happened_at", movement.happenedAt)
                put("updated_at", movement.updatedAt)
                put("deleted", if (movement.deleted) 1 else 0)
                put("location_id", movement.locationId)
                put("destination_location_id", movement.destinationLocationId)
                put("purchase_amount", movement.purchaseAmount)
                put("cost_amount", movement.costAmount)
            })
            enqueueEntity(db, "stock_movement", movement.id, movement.updatedAt)
        }
    }

    private fun createInitialMovements(
        db: SQLiteDatabase,
        workbook: InventoryWorkbook,
        selected: List<WorkbookComponent>,
        packageLocations: Map<String, String?>,
        now: String,
    ) {
        selected.filter { it.quantity > 0 }.forEach { component ->
            val id = "mov-" + randomId()
            db.insertOrThrow("stock_movements", null, ContentValues().apply {
                put("id", id)
                put("component_id", component.id)
                put("movement_type", "inbound")
                put("quantity", component.quantity)
                put("reason", "Legacy backup initial inventory")
                put("note", "Imported source fingerprint " + workbook.fingerprint)
                put("happened_at", now)
                put("updated_at", now)
                put("deleted", 0)
                putNull("location_id")
                put("destination_location_id", packageLocations[component.id])
            })
            enqueueEntity(db, "stock_movement", id, now)
        }
    }

    private fun readWorkbookSnapshot(db: SQLiteDatabase): InventoryWorkbook {
        val components = db.rawQuery(
            "SELECT id,sku,name,category,package_name,location,description,quantity,min_stock,updated_at,deleted,base_updated_at,inventory_unit_cost FROM components ORDER BY id",
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(WorkbookComponent(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                    cursor.getString(4), cursor.getString(5), cursor.getString(6), cursor.getInt(7),
                    cursor.getInt(8), cursor.getString(9), cursor.getInt(10) == 1, cursor.getString(11), cursor.getString(12),
                ))
            }
        }
        val locations = db.rawQuery(
            "SELECT id,name,updated_at,deleted FROM storage_locations ORDER BY id", null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(WorkbookLocation(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getInt(3) == 1,
                ))
            }
        }
        val allocations = db.rawQuery(
            "SELECT component_id,location_id,quantity FROM component_allocations ORDER BY component_id,location_id", null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(WorkbookAllocation(
                    cursor.getString(0), cursor.getString(1), cursor.getInt(2),
                ))
            }
        }
        val movements = db.rawQuery(
            "SELECT id,component_id,movement_type,quantity,reason,note,happened_at,updated_at,deleted,location_id,destination_location_id,purchase_amount,cost_amount FROM stock_movements ORDER BY id",
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(WorkbookMovement(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getInt(3),
                    cursor.getString(4), cursor.getString(5), cursor.getString(6), cursor.getString(7),
                    cursor.getInt(8) == 1, cursor.getString(9), cursor.getString(10), cursor.getString(11), cursor.getString(12),
                ))
            }
        }
        return InventoryWorkbook(
            WorkbookSource.ComponentVault, components, locations, allocations, movements, "", emptyList(),
        )
    }
}
