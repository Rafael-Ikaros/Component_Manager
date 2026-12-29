package com.componentvault.android.data

import android.content.Context
import android.content.res.Configuration
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.provider.Settings
import androidx.annotation.StringRes
import com.componentvault.android.R
import com.componentvault.android.model.AppPreferences
import com.componentvault.android.model.AppLanguage
import com.componentvault.android.model.ComponentDraft
import com.componentvault.android.model.ComponentImportCandidate
import com.componentvault.android.model.ComponentImportResolution
import com.componentvault.android.model.ComponentOfficialLookupResult
import com.componentvault.android.model.ComponentOfficialMetadata
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.DashboardSnapshot
import com.componentvault.android.model.TypedLowStockItem
import com.componentvault.android.model.ImportLearningSummary
import com.componentvault.android.model.MovementEntryDraft
import com.componentvault.android.model.OperationResult
import com.componentvault.android.model.OcrEngineMode
import com.componentvault.android.model.MovementScanMatchStatus
import com.componentvault.android.model.MovementScanResolutionUiState
import com.componentvault.android.model.StockMovementRecord
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.model.StorageLocationKind
import com.componentvault.android.model.StorageLocationSaveIntent
import com.componentvault.android.model.ComponentAllocationRecord
import com.componentvault.android.model.SyncConfiguration
import com.componentvault.android.model.parseImportDescription
import com.componentvault.android.model.officialParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class ServerOfficialDetails(val description: String?, val parameters: Map<String, String>)

internal fun parseServerOfficialDetails(response: JSONObject): ServerOfficialDetails = ServerOfficialDetails(
    description = response.optString("description").trim()
        .takeUnless { response.isNull("description") || it.isBlank() },
    parameters = response.optJSONObject("parameters")?.let { values ->
        buildMap {
            values.keys().forEach { key ->
                val value = values.optString(key).trim()
                if (key.isNotBlank() && value.isNotBlank()) put(key.trim(), value)
            }
        }
    }.orEmpty(),
)

class InventoryRepository(
    context: Context,
) {
    internal data class WorkbookPreview(val workbook:InventoryWorkbook,val newComponentCount:Int,val skippedComponentCount:Int,val newLocationCount:Int,val warnings:List<String>)
    private val appContext = context.applicationContext
    private val databaseHelper = InventoryDatabaseHelper(appContext)
    private val inventoryImageStore = InventoryImageStore(appContext)
    private val workbookService = InventoryWorkbookService(databaseHelper, inventoryImageStore)
    private val bomReleaseCommitter = BomReleaseCommitter(databaseHelper)
    private val componentHubImporter = ComponentHubImporter(databaseHelper)
    internal fun searchPublicCatalog(keyword: String, language: AppLanguage) = catalogService.searchPublicCatalog(keyword, language)
    private val preferences: SharedPreferences = appContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )
    private val syncConfigurationLock = Any()
    private val syncService = InventorySyncService(appContext, databaseHelper, preferences, syncConfigurationLock)
    private val catalogService = InventoryImportCatalog(appContext, databaseHelper, preferences, syncService)
    private val writeService = InventoryWriteService(appContext, databaseHelper, catalogService)
    internal val stockMigration = StockMigrationService(appContext, writeService)
    internal val brandSuffix = InventoryBrandSuffixService(databaseHelper, ::loadComponents, catalogService) {
        listOf(
            preferences.getString(InventoryPreferenceKeys.BOUND_SERVER_ID, ""),
            preferences.getString(InventoryPreferenceKeys.BOUND_ACCOUNT_ID, ""),
            preferences.getString(InventoryPreferenceKeys.BOUND_INVENTORY_SCOPE, ""),
            preferences.getString(InventoryPreferenceKeys.SERVER_BASE_URL, ""),
            preferences.all[InventoryPreferenceKeys.SYNC_CONFIG_GENERATION],
        ).joinToString("\u001f")
    }

    init {
        ensureDefaultSettings()
        syncService.recoverInterruptedRun()
        catalogService.cleanupLookupCache()
        if (!preferences.getBoolean(InventoryPreferenceKeys.INVENTORY_PROTOCOL_MIGRATED, false)) {
            databaseHelper.writableDatabase.use { db ->
                db.beginTransaction()
                try {
                    db.rawQuery("SELECT id, updated_at FROM components", null).use { cursor ->
                        while (cursor.moveToNext()) enqueueEntity(db, "component", cursor.getString(0), cursor.getString(1))
                    }
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
            preferences.edit()
                .remove(InventoryPreferenceKeys.SYNC_CURSOR)
                .putBoolean(InventoryPreferenceKeys.INVENTORY_PROTOCOL_MIGRATED, true)
                .commit()
        }
    }

    suspend fun loadDashboardSnapshot(
        includeFilament: Boolean = loadAppPreferences().enableFilamentInventory,
    ): DashboardSnapshot = withContext(Dispatchers.IO) {
        databaseHelper.readableDatabase.use { db ->
            db.rawQuery(
                """
                SELECT
                    COUNT(*) AS component_count,
                    COALESCE(SUM(quantity), 0) AS total_units,
                    COALESCE(SUM(CASE WHEN quantity <= min_stock THEN 1 ELSE 0 END), 0) AS low_stock_count,
                    (SELECT COUNT(*) FROM filament_inventory WHERE deleted=0) AS filament_record_count,
                    (SELECT COUNT(*) FROM misc_inventory WHERE deleted=0) AS parts_record_count
                FROM components
                WHERE deleted = 0
                """.trimIndent(),
                null,
            ).use { cursor ->
                cursor.moveToFirst()
                DashboardSnapshot(
                    componentCount = cursor.getInt(cursor.getColumnIndexOrThrow("component_count")),
                    totalUnits = cursor.getInt(cursor.getColumnIndexOrThrow("total_units")),
                    lowStockCount = cursor.getInt(cursor.getColumnIndexOrThrow("low_stock_count")) + countTypedLowStock(db, includeFilament),
                    movementCount = countMovements(db, includeFilament),
                    typedLowStockItems = loadTypedLowStockItems(db, includeFilament),
                    filamentRecordCount = if (includeFilament) cursor.getInt(cursor.getColumnIndexOrThrow("filament_record_count")) else 0,
                    partsRecordCount = cursor.getInt(cursor.getColumnIndexOrThrow("parts_record_count")),
                )
            }
        }
    }

    suspend fun loadComponents(): List<ComponentRecord> = withContext(Dispatchers.IO) {
        databaseHelper.readableDatabase.use { db ->
            db.rawQuery(
                """
                SELECT
                    id,
                    sku,
                    name,
                    category,
                    package_name,
                    location,
                    COALESCE(description, '') AS description,
                    inventory_unit_cost,
                quantity,
                    min_stock,
                    updated_at,
                    deleted
                FROM components
                WHERE deleted = 0
                ORDER BY updated_at DESC, name COLLATE NOCASE ASC
                """.trimIndent(),
                null,
            ).use(::readComponents)
        }
    }

    suspend fun loadLowStockComponents(): List<ComponentRecord> = withContext(Dispatchers.IO) {
        databaseHelper.readableDatabase.use { db ->
            db.rawQuery(
                """
                SELECT
                    id,
                    sku,
                    name,
                    category,
                    package_name,
                    location,
                    COALESCE(description, '') AS description,
                    inventory_unit_cost,
                quantity,
                    min_stock,
                    updated_at,
                    deleted
                FROM components
                WHERE deleted = 0 AND quantity <= min_stock
                ORDER BY quantity ASC, updated_at DESC
                """.trimIndent(),
                null,
            ).use(::readComponents)
        }
    }

    suspend fun loadMovements(limit: Int = 200): List<StockMovementRecord> = withContext(Dispatchers.IO) {
        databaseHelper.readableDatabase.use { db ->
            val componentItems = db.rawQuery(
                """
                SELECT
                    m.id, m.component_id, COALESCE(c.sku, m.component_id) AS component_sku,
                    COALESCE(c.name, m.component_id) AS component_name, m.movement_type, m.quantity,
                    m.reason, COALESCE(m.note, '') AS note, m.happened_at, m.updated_at, m.deleted,
                    m.location_id, m.destination_location_id, m.purchase_amount, m.cost_amount,
                    'component' AS inventory_type, CAST(m.quantity AS TEXT) AS quantity_text, '' AS quantity_unit
                FROM stock_movements m
                LEFT JOIN components c ON c.id = m.component_id
                WHERE m.deleted = 0
                """.trimIndent(), null,
            ).use(::readMovements)
            val typedItems = db.rawQuery(
                """
                SELECT tm.id, tm.item_id AS component_id,
                    COALESCE(f.sku, m.sku, '') AS component_sku,
                    CASE WHEN tm.inventory_type='filament'
                        THEN COALESCE(f.brand,'') || ' ' || COALESCE(f.material,'') || ' ' || COALESCE(f.color_name,'')
                        ELSE COALESCE(m.name,'') END AS component_name,
                    $TYPED_MOVEMENT_KIND_SQL AS movement_type,
                    CAST(COALESCE(NULLIF(tm.quantity,''),'0') AS INTEGER) AS quantity,
                    tm.reason, COALESCE(tm.note,'') AS note, tm.happened_at, tm.updated_at, tm.deleted,
                    tm.source_group_id AS location_id, tm.destination_group_id AS destination_location_id,
                    NULL AS purchase_amount, NULL AS cost_amount, tm.inventory_type,
                    tm.quantity AS quantity_text, tm.unit AS quantity_unit
                FROM typed_inventory_movements tm
                LEFT JOIN filament_inventory f ON tm.inventory_type='filament' AND f.id=tm.item_id
                LEFT JOIN misc_inventory m ON tm.inventory_type='misc' AND m.id=tm.item_id
                WHERE tm.deleted=0
                """.trimIndent(), null,
            ).use(::readMovements)
            val locatedTypedItems = typedItems.map { movement ->
                fun path(id: String?): String? = id?.let { key ->
                    db.rawQuery("SELECT parent.name,leaf.name FROM inventory_groups leaf LEFT JOIN inventory_groups parent ON parent.id=leaf.parent_id WHERE leaf.id=?", arrayOf(key)).use { cursor ->
                        if (!cursor.moveToFirst()) null else listOfNotNull(cursor.getString(0), cursor.getString(1))
                            .filter(String::isNotBlank).joinToString(" - ")
                    }
                }
                fun transferPath(id: String?): String? =
                    path(id) ?: if (movement.movementType == "transfer") {
                        id?.let {
                            db.rawQuery("SELECT name FROM storage_locations WHERE id=?", arrayOf(id)).use {
                                if (it.moveToFirst()) it.getString(0) else id
                            }
                        }
                    } else null
                movement.copy(componentName = movement.componentName.trim().ifBlank { appContext.getString(if (movement.inventoryType == "filament") R.string.feature_filament_21 else R.string.feature_parts_23) },
                    sourceWarehousePath = transferPath(movement.locationId),
                    destinationWarehousePath = transferPath(movement.destinationLocationId))
            }
            (componentItems + locatedTypedItems).sortedWith(
                compareByDescending<StockMovementRecord> { it.happenedAt }.thenByDescending { it.updatedAt },
            ).take(limit.coerceAtLeast(1))
        }
    }

    suspend fun resolveComponentByScannedLabel(
        rawValue: String,
    ): MovementScanResolutionUiState = withContext(Dispatchers.IO) {
        val candidate = ComponentLabelCodec.parseScannedPayload(rawValue)
            ?: runCatching { ComponentImportParser.parseScannedQr(rawValue) }.getOrNull()
            ?: return@withContext MovementScanResolutionUiState(
                matchStatus = MovementScanMatchStatus.InvalidLabel,
                rawValue = rawValue.trim(),
            )

        databaseHelper.readableDatabase.use { db ->
            val matches = findActiveComponentsBySku(
                db = db,
                sku = candidate.sku,
            )

            when {
                matches.isEmpty() -> MovementScanResolutionUiState(
                    matchStatus = MovementScanMatchStatus.NotFound,
                    rawValue = rawValue.trim(),
                    parsedSku = candidate.sku,
                    parsedName = candidate.name,
                    parsedPackageName = candidate.packageName,
                    parsedLocation = extractWarehouseLocation(candidate),
                )

                matches.size == 1 -> MovementScanResolutionUiState(
                    matchStatus = MovementScanMatchStatus.Matched,
                    rawValue = rawValue.trim(),
                    parsedSku = candidate.sku,
                    parsedName = candidate.name,
                    parsedPackageName = candidate.packageName,
                    parsedLocation = extractWarehouseLocation(candidate),
                    matchedComponent = matches.single(),
                )

                else -> MovementScanResolutionUiState(
                    matchStatus = MovementScanMatchStatus.Ambiguous,
                    rawValue = rawValue.trim(),
                    parsedSku = candidate.sku,
                    parsedName = candidate.name,
                    parsedPackageName = candidate.packageName,
                    parsedLocation = extractWarehouseLocation(candidate),
                )
            }
        }
    }

    suspend fun loadImportLearningSummary(): ImportLearningSummary =
        catalogService.loadImportLearningSummary()

    suspend fun enrichImportCandidate(
        candidate: ComponentImportCandidate,
        appPreferences: AppPreferences,
        syncConfiguration: SyncConfiguration,
    ): ComponentImportResolution = catalogService.enrichImportCandidate(candidate, appPreferences, syncConfiguration)

    suspend fun lookupPartMetadata(
        syncConfiguration: SyncConfiguration,
        sku: String?,
        mpn: String?,
        name: String?,
        brand: String?,
        packageHint: String?,
        sourceType: String?,
    ): ComponentOfficialLookupResult = catalogService.lookupPartMetadata(
        syncConfiguration, sku, mpn, name, brand, packageHint, sourceType,
    )

    suspend fun clearImportLearningMappings(): OperationResult = catalogService.clearImportLearningMappings()

    internal fun readCachedLookup(sku: String, mpn: String, cacheScope: String? = null): ComponentOfficialMetadata? =
        catalogService.readCachedLookup(sku, mpn, cacheScope)

    internal fun cacheLookup(metadata: ComponentOfficialMetadata, cacheScope: String? = null) =
        catalogService.cacheLookup(metadata, cacheScope)


    internal fun clearLookupCache() = catalogService.clearLookupCache()

    fun loadSyncConfiguration(): SyncConfiguration = loadSyncConfiguration(appContext)

    internal fun loadSyncConfiguration(language: AppLanguage): SyncConfiguration =
        loadSyncConfiguration(contextForLanguage(language))

    private fun loadSyncConfiguration(textContext: Context): SyncConfiguration {
        ensureDefaultSettings()
        val generation = preferences.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0)
        val currentRun = preferences.getInt(InventoryPreferenceKeys.SYNC_RUN_GENERATION, 0) == generation
        val pending = syncService.pendingSummary()
        return SyncConfiguration(
            syncState = if (currentRun) preferences.getString(InventoryPreferenceKeys.SYNC_RUN_STATE, "").orEmpty() else "",
            syncPhase = if (currentRun) preferences.getString(InventoryPreferenceKeys.SYNC_RUN_PHASE, "").orEmpty() else "",
            syncSummary = syncService.summary(currentRun, pending, textContext),
            bomLastSyncedAt = if (preferences.getInt(InventoryPreferenceKeys.BOM_SUCCESS_GENERATION, 0) == generation)
                preferences.getString(InventoryPreferenceKeys.BOM_LAST_SYNCED_AT, "").orEmpty() else "",
            pendingInventory = pending.first,
            pendingBomPresets = pending.second,
            hasInventoryConflict = pending.first > 0 && preferences.getBoolean(InventoryPreferenceKeys.SYNC_INVENTORY_CONFLICT, false),
            deviceId = preferences.getString(InventoryPreferenceKeys.DEVICE_ID, "") ?: "",
            serverBaseUrl = preferences.getString(InventoryPreferenceKeys.SERVER_BASE_URL, "") ?: "",
            externalServerBaseUrl = preferences.getString(InventoryPreferenceKeys.EXTERNAL_SERVER_BASE_URL, "") ?: "",
            apiToken = preferences.getString(InventoryPreferenceKeys.API_TOKEN, "") ?: "",
            autoSyncEnabled = preferences.getBoolean(InventoryPreferenceKeys.AUTO_SYNC_ENABLED, false),
            lastSyncedAt = if (preferences.getInt(InventoryPreferenceKeys.INVENTORY_SUCCESS_GENERATION, 0) == generation)
                preferences.getString(InventoryPreferenceKeys.LAST_SYNCED_AT, textContext.getString(R.string.sync_never)).orEmpty()
                else textContext.getString(R.string.sync_never),
            lastSyncMessage = if (currentRun) preferences.getString(InventoryPreferenceKeys.LAST_SYNC_MESSAGE, textContext.getString(R.string.sync_no_sync_yet)).orEmpty()
                else textContext.getString(R.string.sync_no_sync_yet),
        )
    }

    fun loadAppPreferences(): AppPreferences {
        ensureDefaultSettings()
        return AppPreferences(
            defaultImportLocation = preferences.getString(KEY_DEFAULT_IMPORT_LOCATION, "").orEmpty(),
            lastImportLocation = preferences.getString(KEY_LAST_IMPORT_LOCATION, "").orEmpty(),
            rememberLastImportLocation = preferences.getBoolean(KEY_REMEMBER_LAST_IMPORT_LOCATION, true),
            defaultImportMinStock = preferences.getInt(KEY_DEFAULT_IMPORT_MIN_STOCK, 0),
            syncAfterLocalChanges = preferences.getBoolean(
                KEY_SYNC_AFTER_LOCAL_CHANGES,
                preferences.getBoolean(InventoryPreferenceKeys.AUTO_SYNC_ENABLED, false),
            ),
            enableLocalAutoRecognition = preferences.getBoolean(KEY_ENABLE_LOCAL_AUTO_RECOGNITION, true),
            preferAggressiveAutoRecognition = preferences.getBoolean(
                KEY_PREFER_AGGRESSIVE_AUTO_RECOGNITION,
                true,
            ),
            enableLocalImportLearning = preferences.getBoolean(KEY_ENABLE_LOCAL_IMPORT_LEARNING, true),
            enableServerJlcLookup = false,
            enablePublicJlcLookup = preferences.getBoolean("enable_public_jlc_lookup", true),
            enableFilamentInventory = preferences.getBoolean(KEY_ENABLE_FILAMENT_INVENTORY, false),
            ocrEngineMode = OcrEngineMode.fromStorageValue(
                preferences.getString(KEY_OCR_ENGINE_MODE, OcrEngineMode.Auto.storageValue),
            ),
            appLanguage = AppLanguage.fromStorageValue(
                preferences.getString(InventoryPreferenceKeys.APP_LANGUAGE, AppLanguage.ZhCn.storageValue),
            ),
        )
    }

    fun saveSyncConfiguration(
        serverBaseUrl: String,
        apiToken: String,
        autoSyncEnabled: Boolean,
        externalServerBaseUrl: String = "",
    ): OperationResult {
        ensureDefaultSettings()
        val normalizedServerUrl = serverBaseUrl.trim().trimEnd('/')
        synchronized(syncConfigurationLock) {
            val changed = normalizedServerUrl != preferences.getString(InventoryPreferenceKeys.SERVER_BASE_URL, "") ||
                apiToken.trim() != preferences.getString(InventoryPreferenceKeys.API_TOKEN, "") ||
                externalServerBaseUrl.trim().trimEnd('/') != preferences.getString(InventoryPreferenceKeys.EXTERNAL_SERVER_BASE_URL, "")
            preferences.edit().apply {
                if (changed) putInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION,
                    preferences.getInt(InventoryPreferenceKeys.SYNC_CONFIG_GENERATION, 0) + 1)
            }
                .putString(InventoryPreferenceKeys.SERVER_BASE_URL, normalizedServerUrl)
                .putString(InventoryPreferenceKeys.EXTERNAL_SERVER_BASE_URL, externalServerBaseUrl.trim().trimEnd('/'))
                .putString(InventoryPreferenceKeys.API_TOKEN, apiToken.trim())
                .putBoolean(InventoryPreferenceKeys.AUTO_SYNC_ENABLED, autoSyncEnabled)
                .commit()
        }

        return OperationResult(
            isSuccess = true,
            message = text(R.string.sync_settings_saved_local),
        )
    }

    fun saveAppPreferences(
        preferencesState: AppPreferences,
    ): OperationResult {
        ensureDefaultSettings()
        val languageChanged = loadAppPreferences().appLanguage != preferencesState.appLanguage
        if (languageChanged) clearLookupCache()
        preferences.edit()
            .putString(KEY_DEFAULT_IMPORT_LOCATION, preferencesState.defaultImportLocation.trim())
            .putBoolean(KEY_REMEMBER_LAST_IMPORT_LOCATION, preferencesState.rememberLastImportLocation)
            .putInt(KEY_DEFAULT_IMPORT_MIN_STOCK, preferencesState.defaultImportMinStock.coerceAtLeast(0))
            .putBoolean(KEY_SYNC_AFTER_LOCAL_CHANGES, preferencesState.syncAfterLocalChanges)
            .putBoolean(KEY_ENABLE_LOCAL_AUTO_RECOGNITION, preferencesState.enableLocalAutoRecognition)
            .putBoolean(
                KEY_PREFER_AGGRESSIVE_AUTO_RECOGNITION,
                preferencesState.preferAggressiveAutoRecognition,
            )
            .putBoolean(KEY_ENABLE_LOCAL_IMPORT_LEARNING, preferencesState.enableLocalImportLearning)
            .putBoolean(KEY_ENABLE_SERVER_JLC_LOOKUP, preferencesState.enableServerJlcLookup)
            .putBoolean("enable_public_jlc_lookup", preferencesState.enablePublicJlcLookup)
            .putBoolean(KEY_ENABLE_FILAMENT_INVENTORY, preferencesState.enableFilamentInventory)
            .putBoolean(KEY_AUTO_ENRICH_JLC_IMPORTS, preferencesState.enableServerJlcLookup)
            .putString(KEY_OCR_ENGINE_MODE, preferencesState.ocrEngineMode.storageValue)
            .putString(InventoryPreferenceKeys.APP_LANGUAGE, preferencesState.appLanguage.storageValue)
            .apply()

        // The Activity applies the locale after persistence. Resolve this immediate feedback
        // in the saved language so it survives that configuration change correctly.
        return OperationResult(
            isSuccess = true,
            message = contextForLanguage(preferencesState.appLanguage).getString(R.string.sync_settings_saved_local),
        )
    }

    private fun contextForLanguage(language: AppLanguage): Context {
        val locale = java.util.Locale.forLanguageTag(language.storageValue)
        val configuration = Configuration(appContext.resources.configuration).apply { setLocale(locale) }
        return appContext.createConfigurationContext(configuration)
    }


    fun rememberLastImportLocation(location: String) {
        preferences.edit().putString(KEY_LAST_IMPORT_LOCATION, location.trim()).apply()
    }

    suspend fun saveComponent(draft: ComponentDraft, useSelectedLocation: Boolean = false): OperationResult {
        val result = writeService.saveComponent(draft, useSelectedLocation)
        val requestedLocation = draft.location.trim()
        if (result.isSuccess && draft.id == null && requestedLocation.isNotEmpty()) {
            // A direct caller may supply a legacy name and fall back to the package leaf.
            if (useSelectedLocation || loadStorageLocations().any { it.id == requestedLocation }) {
                rememberLastImportLocation(requestedLocation)
            }
        }
        return result
    }

    suspend fun saveImportedComponent(
        draft: ComponentDraft,
        sourceCandidate: ComponentImportCandidate?,
        appPreferences: AppPreferences,
    ): OperationResult {
        val result = writeService.saveImportedComponent(draft, sourceCandidate, appPreferences)
        if (result.isSuccess && draft.location.isNotBlank() &&
            loadStorageLocations().any { it.id == draft.location && it.isSelectablePhysical }
        ) {
            rememberLastImportLocation(draft.location)
        }
        return result
    }

    suspend fun softDeleteComponent(componentId: String): OperationResult = writeService.softDeleteComponent(componentId)

    suspend fun recordMovement(draft: MovementEntryDraft): OperationResult = writeService.recordMovement(draft)

    internal suspend fun appendImportedStock(
        target: ExistingImportTarget, quantity: Int, locationId: String, purchaseAmount: String? = null,
    ): OperationResult = writeService.appendImportedStock(target, quantity, locationId, purchaseAmount)

    internal suspend fun loadBatchJlcReceipts(sessionId: String): Set<String> =
        writeService.loadBatchJlcReceipts(sessionId)

    internal suspend fun commitBatchJlc(
        sessionId: String, rows: List<BatchJlcRow>, importLocation: String? = null,
    ): OperationResult {
        val result = writeService.commitBatchJlc(sessionId, rows, importLocation)
        if (result.isSuccess && !importLocation.isNullOrBlank()) rememberLastImportLocation(importLocation)
        return result
    }

    suspend fun saveStorageLocation(
        id: String, name: String, intent: StorageLocationSaveIntent,
    ): OperationResult = writeService.saveStorageLocation(id, name, intent)

    suspend fun deleteStorageLocation(id: String): OperationResult = writeService.deleteStorageLocation(id)

    suspend fun recordMovementsBatch(drafts: List<MovementEntryDraft>): OperationResult =
        writeService.recordMovementsBatch(drafts)

    internal suspend fun transferComponentsBatch(
        sourceLocationId: String, destinationLocationId: String, lines: List<BatchTransferLine>,
    ): OperationResult = writeService.transferComponentsBatch(sourceLocationId, destinationLocationId, lines)

    suspend fun loadStorageLocations(): List<StorageLocationRecord> = withContext(Dispatchers.IO) {
        val helper = InventoryDatabaseHelper(appContext)
        try {
            helper.readableDatabase.rawQuery(
                """SELECT l.id, l.name, l.updated_at, l.deleted, ${WarehouseTreeRepository.STORAGE_LOCATION_KIND_SQL}
                   FROM storage_locations l WHERE l.deleted = 0 ORDER BY l.name, l.id""",
                null,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(StorageLocationRecord(
                        id = cursor.getString(0), name = cursor.getString(1),
                        updatedAt = cursor.getString(2), deleted = cursor.getInt(3) == 1,
                        kind = StorageLocationKind.valueOf(cursor.getString(4)),
                    ))
                }
            }
        } finally {
            helper.close()
        }
    }

    internal suspend fun loadComponentWarehouseFilterSnapshot(): WarehouseTreeRepository.ComponentFilterSnapshot =
        withContext(Dispatchers.IO) {
            databaseHelper.readableDatabase.use(WarehouseTreeRepository::componentFilterSnapshot)
        }

    /** Ensures the scanned category/package leaf exists before a batch row is reviewed. */
    internal suspend fun ensureComponentPackageLocation(category: String, packageName: String): String =
        withContext(Dispatchers.IO) {
            databaseHelper.writableDatabase.use { db ->
                db.beginTransaction()
                try {
                    val locationId = WarehouseTreeRepository.ensureComponentPackageLeaf(
                        db, category, packageName, utcNow(), enqueueChanges = true,
                    )
                    db.setTransactionSuccessful()
                    locationId
                } finally {
                    db.endTransaction()
                }
            }
        }

    internal suspend fun findExistingImportTarget(sku: String): ExistingImportTarget? = withContext(Dispatchers.IO) {
        val normalized = LcscPublicCatalog.normalizeSku(sku) ?: return@withContext null
        databaseHelper.readableDatabase.use { db ->
            db.rawQuery(
                "SELECT id,sku,quantity,updated_at,location FROM components WHERE UPPER(sku)=? AND deleted=0 LIMIT 2",
                arrayOf(normalized),
            ).use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val target = ExistingImportTarget(
                    cursor.getString(0), cursor.getString(1), cursor.getInt(2), cursor.getString(3), cursor.getString(4),
                )
                check(!cursor.moveToNext()) { "存在多个大小写不同但料号相同的活跃元器件，请先合并冲突记录。" }
                target
            }
        }
    }

    internal suspend fun exportInventoryWorkbook(): ByteArray = workbookService.exportInventoryWorkbook()

    internal suspend fun previewInventoryWorkbook(bytes: ByteArray): WorkbookPreview =
        workbookService.previewInventoryWorkbook(bytes)

    internal suspend fun restoreInventoryWorkbook(preview: WorkbookPreview): OperationResult =
        workbookService.restoreInventoryWorkbook(preview)

    suspend fun loadAllocations(componentId: String? = null): List<ComponentAllocationRecord> = withContext(Dispatchers.IO) {
        databaseHelper.readableDatabase.use { db ->
            db.rawQuery(
                """SELECT a.component_id, a.location_id, COALESCE(l.name, a.location_id), a.quantity
                   FROM component_allocations a LEFT JOIN storage_locations l ON l.id = a.location_id
                   WHERE (? = '' OR a.component_id = ?) ORDER BY a.quantity DESC, a.location_id""",
                arrayOf(componentId.orEmpty(), componentId.orEmpty()),
            ).use { cursor -> buildList {
                while (cursor.moveToNext()) add(ComponentAllocationRecord(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getInt(3),
                ))
            } }
        }
    }

    suspend fun loadIssuedQuantities(): Map<String, Long> = withContext(Dispatchers.IO) {
        databaseHelper.readableDatabase.use { db ->
            db.rawQuery(
                """
                SELECT component_id, COALESCE(SUM(ABS(CAST(quantity AS INTEGER))), 0) AS issued_quantity
                FROM stock_movements
                WHERE deleted = 0
                  AND LOWER(TRIM(movement_type)) = 'outbound'
                GROUP BY component_id
                """.trimIndent(),
                null,
            ).use { cursor ->
                buildMap {
                    val componentIdIndex = cursor.getColumnIndexOrThrow("component_id")
                    val issuedQuantityIndex = cursor.getColumnIndexOrThrow("issued_quantity")
                    while (cursor.moveToNext()) {
                        put(cursor.getString(componentIdIndex), cursor.getLong(issuedQuantityIndex))
                    }
                }
            }
        }
    }

    suspend fun testConnection(
        serverBaseUrl: String,
        apiToken: String,
        externalServerBaseUrl: String = "",
    ): OperationResult = syncService.testConnection(loadSyncConfiguration().copy(
        serverBaseUrl = serverBaseUrl.trim().trimEnd('/'),
        externalServerBaseUrl = externalServerBaseUrl.trim().trimEnd('/'),
        apiToken = apiToken.trim(),
    ))

    fun observeSyncStatus(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == InventoryPreferenceKeys.SYNC_RUN_STATE || key == InventoryPreferenceKeys.SYNC_RUN_PHASE ||
                key == InventoryPreferenceKeys.SYNC_INVENTORY_CONFLICT) onChange()
        }
        val photoPreferences = appContext.getSharedPreferences("photo-sync", Context.MODE_PRIVATE)
        val photoListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "state" || key == "ack" || key == "binding" || key == "configuration_generation") onChange()
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        photoPreferences.registerOnSharedPreferenceChangeListener(photoListener)
        // The returned unsubscribe closure retains both listeners until ViewModel.onCleared.
        return {
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
            photoPreferences.unregisterOnSharedPreferenceChangeListener(photoListener)
        }
    }

    suspend fun syncBomPresetsOnly() = syncService.syncBomOnly(::loadSyncConfiguration)

    fun cancelSyncRequests() = syncService.cancelActiveRequests()

    suspend fun prepareInventoryTransfer(direction: com.componentvault.android.model.InventoryTransferDirection) = syncService.prepareTransfer(direction)

    suspend fun transferInventory(review: com.componentvault.android.model.InventoryTransferReview, mode: com.componentvault.android.model.InventoryTransferMode) = syncService.transfer(review, mode)

    suspend fun runSync(): OperationResult = syncService.runSync(configuration = ::loadSyncConfiguration)

    internal suspend fun loadInventoryConflictReview() = syncService.loadConflictReview(::loadSyncConfiguration)

    internal suspend fun replayInventoryConflict(
        component: com.componentvault.android.model.InventoryConflictComponent,
        edits: List<com.componentvault.android.model.InventoryConflictMovementEdit>,
    ) = syncService.replayConflict(::loadSyncConfiguration, component, edits, writeService)

    internal suspend fun syncReviewedInventory(componentId: String, savedVersion: String) =
        syncService.runSync(reviewedComponentId = componentId, reviewedVersion = savedVersion, configuration = ::loadSyncConfiguration)

    suspend fun previewBomRelease(
        parsed: com.componentvault.android.data.bom.BomParseResult,
        selections: Map<String, String> = emptyMap(),
        searchQueries: Map<String, String> = emptyMap(),
        excludedKeys: Set<String> = emptySet(),
    ): com.componentvault.android.data.bom.BomReleasePreview = withContext(Dispatchers.IO) {
        val components = loadComponents()
        val inventory = components.map { component ->
            val parsedDescription = parseImportDescription(component.description)
            com.componentvault.android.data.bom.InventoryMatchCandidate(
                inventoryId = component.id,
                sku = component.sku,
                model = parsedDescription.model,
                packageName = component.packageName,
                displayName = component.name,
                active = !component.deleted,
                category = component.category,
                parameters = component.officialParameters(),
                inventoryUnitCost = component.inventoryUnitCost,
            )
        }
        val matches = com.componentvault.android.data.bom.BomInventoryMatcher.match(
            parsed.requirements.filterNot { it.identity.canonicalKey in excludedKeys },
            inventory.filter { it.active },
        )
        val componentsById = components.associateBy { it.id }
        val rawLines = matches.map { match ->
            val requirementKey = match.requirement.identity.canonicalKey
            val alternatives = if (match.kind == com.componentvault.android.data.bom.BomMatchKind.NONE) {
                com.componentvault.android.data.bom.BomElectricalAlternativeMatcher.suggest(match.requirement, inventory)
            } else null
            val selectedId = selections[requirementKey]
                ?: match.selectedInventoryId
            val component = selectedId?.let(componentsById::get)
                ?.takeUnless { it.deleted }
            val searchedCandidates = searchQueries[requirementKey]
                ?.let { query ->
                    com.componentvault.android.data.bom.BomInventoryMatcher.search(inventory, query)
                }.orEmpty()
            val selectedCandidate = component?.let {
                inventory.firstOrNull { candidate -> candidate.inventoryId == it.id }
            }
            com.componentvault.android.data.bom.BomReleaseLine(
                requirement = match.requirement,
                componentId = component?.id,
                componentSku = component?.sku,
                availableQuantity = component?.quantity ?: 0,
                expectedUpdatedAt = component?.updatedAt,
                candidates = (match.candidates + alternatives?.candidates.orEmpty() + searchedCandidates + listOfNotNull(selectedCandidate))
                    .distinctBy { it.inventoryId },
                candidateExplanation = alternatives?.explanation,
            )
        }
        val aggregated = com.componentvault.android.data.bom.BomReleaseAggregator.aggregate(rawLines)
        val allocations = loadAllocations().groupBy { it.componentId }
        com.componentvault.android.data.bom.BomReleasePreview(
            parsed = parsed,
            lines = aggregated.map { line ->
                val componentId = line.componentId ?: return@map line
                line.copy(allocationPlan = runCatching {
                    com.componentvault.android.data.bom.BomAllocationPlanner.plan(
                        line.requirement.requiredQuantity,
                        allocations[componentId].orEmpty().map { it.locationId to it.quantity },
                    )
                }.getOrDefault(emptyList()))
            },
            matchingLines = rawLines,
        )
    }

    suspend fun commitBomRelease(
        preview: com.componentvault.android.data.bom.BomReleasePreview,
        releaseId: String,
        batchId: String,
    ): com.componentvault.android.data.bom.BomReleaseResult =
        bomReleaseCommitter.commitBomRelease(preview, releaseId, batchId)

    suspend fun previewComponentHub(
        bytes: ByteArray,
        duplicatePolicy: com.componentvault.android.data.bom.ComponentHubDuplicatePolicy,
    ): com.componentvault.android.data.bom.ComponentHubParseResult = withContext(Dispatchers.IO) {
        val existingSkus = loadComponents().asSequence()
            .filterNot { it.deleted }
            .map { it.sku }
            .toSet()
        com.componentvault.android.data.bom.ComponentHubParser.parse(
            bytes = bytes,
            duplicatePolicy = duplicatePolicy,
            existingSkus = existingSkus,
        )
    }

    suspend fun importComponentHub(
        preview: com.componentvault.android.data.bom.ComponentHubParseResult,
    ): com.componentvault.android.data.bom.ComponentHubImportResult =
        componentHubImporter.importComponentHub(preview)

    private fun countTypedLowStock(db: SQLiteDatabase, includeFilament: Boolean): Int = db.rawQuery(
        if (includeFilament) {
            "SELECT " +
                "(SELECT COUNT(*) FROM filament_inventory WHERE deleted=0 AND CAST(min_stock_g AS REAL)>0 AND CAST(remaining_weight_g AS REAL)<=CAST(min_stock_g AS REAL)) + " +
                "(SELECT COUNT(*) FROM misc_inventory WHERE deleted=0 AND min_stock>0 AND quantity<=min_stock)"
        } else {
            "SELECT COUNT(*) FROM misc_inventory WHERE deleted=0 AND min_stock>0 AND quantity<=min_stock"
        },
        null,
    ).use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }

    private fun loadTypedLowStockItems(db: SQLiteDatabase, includeFilament: Boolean): List<TypedLowStockItem> {
        val result = mutableListOf<TypedLowStockItem>()
        val sql = if (includeFilament) {
            """
            SELECT * FROM (
                SELECT id, 'filament' AS inventory_type,
                    COALESCE(brand,'') || ' / ' || COALESCE(material,'') || ' / ' || COALESCE(color_name,'') AS name,
                    COALESCE(sku,'') AS subtitle, remaining_weight_g AS quantity, 'g' AS unit, min_stock_g AS minimum
                FROM filament_inventory
                WHERE deleted=0 AND CAST(min_stock_g AS REAL)>0 AND CAST(remaining_weight_g AS REAL)<=CAST(min_stock_g AS REAL)
                UNION ALL
                SELECT id, 'misc' AS inventory_type, name, COALESCE(sku,'') AS subtitle,
                    CAST(quantity AS TEXT) AS quantity, unit, CAST(min_stock AS TEXT) AS minimum
                FROM misc_inventory
                WHERE deleted=0 AND min_stock>0 AND quantity<=min_stock
            ) AS typed_low_stock
            ORDER BY CAST(quantity AS REAL) ASC
            LIMIT 6
            """.trimIndent()
        } else {
            """
            SELECT id, 'misc' AS inventory_type, name, COALESCE(sku,'') AS subtitle,
                CAST(quantity AS TEXT) AS quantity, unit, CAST(min_stock AS TEXT) AS minimum
            FROM misc_inventory
            WHERE deleted=0 AND min_stock>0 AND quantity<=min_stock
            ORDER BY CAST(quantity AS REAL) ASC
            LIMIT 6
            """.trimIndent()
        }
        db.rawQuery(sql, null).use { cursor ->
            while (cursor.moveToNext()) result += TypedLowStockItem(
                id = cursor.getString(0), inventoryType = cursor.getString(1), name = cursor.getString(2),
                subtitle = cursor.getString(3), quantity = cursor.getString(4), unit = cursor.getString(5),
                minimum = cursor.getString(6),
            )
        }
        return result
    }

    private fun countMovements(db: SQLiteDatabase, includeFilament: Boolean): Int {
        val typedFilter = if (includeFilament) "deleted=0" else "deleted=0 AND inventory_type!='filament'"
        db.rawQuery(
            "SELECT (SELECT COUNT(*) FROM stock_movements WHERE deleted=0) + " +
                "(SELECT COUNT(*) FROM typed_inventory_movements WHERE $typedFilter) AS movement_count",
            null,
        ).use { cursor ->
            cursor.moveToFirst()
            return cursor.getInt(cursor.getColumnIndexOrThrow("movement_count"))
        }
    }

    private fun readComponents(cursor: Cursor): List<ComponentRecord> {
        val items = mutableListOf<ComponentRecord>()
        while (cursor.moveToNext()) {
            items += ComponentRecord(
                id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                sku = cursor.getString(cursor.getColumnIndexOrThrow("sku")),
                name = cursor.getString(cursor.getColumnIndexOrThrow("name")),
                category = cursor.getString(cursor.getColumnIndexOrThrow("category")),
                packageName = cursor.getString(cursor.getColumnIndexOrThrow("package_name")),
                location = cursor.getString(cursor.getColumnIndexOrThrow("location")),
                description = cursor.getString(cursor.getColumnIndexOrThrow("description")),
                inventoryUnitCost = cursor.getString(cursor.getColumnIndexOrThrow("inventory_unit_cost")),
                    quantity = cursor.getInt(cursor.getColumnIndexOrThrow("quantity")),
                minStock = cursor.getInt(cursor.getColumnIndexOrThrow("min_stock")),
                updatedAt = cursor.getString(cursor.getColumnIndexOrThrow("updated_at")),
                deleted = cursor.getInt(cursor.getColumnIndexOrThrow("deleted")) == 1,
            )
        }
        return items
    }

    private fun readMovements(cursor: Cursor): List<StockMovementRecord> {
        val items = mutableListOf<StockMovementRecord>()
        while (cursor.moveToNext()) {
            items += StockMovementRecord(
                id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                componentId = cursor.getString(cursor.getColumnIndexOrThrow("component_id")),
                componentSku = cursor.getString(cursor.getColumnIndexOrThrow("component_sku")),
                componentName = cursor.getString(cursor.getColumnIndexOrThrow("component_name")),
                purchaseAmount = cursor.getString(cursor.getColumnIndexOrThrow("purchase_amount")),
                costAmount = cursor.getString(cursor.getColumnIndexOrThrow("cost_amount")),
                movementType = cursor.getString(cursor.getColumnIndexOrThrow("movement_type")),
                quantity = cursor.getInt(cursor.getColumnIndexOrThrow("quantity")),
                reason = cursor.getString(cursor.getColumnIndexOrThrow("reason")),
                note = cursor.getString(cursor.getColumnIndexOrThrow("note")),
                happenedAt = cursor.getString(cursor.getColumnIndexOrThrow("happened_at")),
                updatedAt = cursor.getString(cursor.getColumnIndexOrThrow("updated_at")),
                deleted = cursor.getInt(cursor.getColumnIndexOrThrow("deleted")) == 1,
                locationId = cursor.getString(cursor.getColumnIndexOrThrow("location_id")),
                destinationLocationId = cursor.getString(cursor.getColumnIndexOrThrow("destination_location_id")),
                inventoryType = cursor.getString(cursor.getColumnIndexOrThrow("inventory_type")) ?: "component",
                quantityText = cursor.getString(cursor.getColumnIndexOrThrow("quantity_text")),
                quantityUnit = cursor.getString(cursor.getColumnIndexOrThrow("quantity_unit")),
            )
        }
        return items
    }

    private fun findActiveComponentsBySku(
        db: SQLiteDatabase,
        sku: String,
    ): List<ComponentRecord> {
        return db.rawQuery(
            """
            SELECT
                id,
                sku,
                name,
                category,
                package_name,
                location,
                COALESCE(description, '') AS description,
                inventory_unit_cost,
                quantity,
                min_stock,
                updated_at,
                deleted
            FROM components
            WHERE deleted = 0 AND sku = ?
            ORDER BY updated_at DESC, name COLLATE NOCASE ASC
            """.trimIndent(),
            arrayOf(sku.trim()),
        ).use(::readComponents)
    }

    private fun extractWarehouseLocation(candidate: ComponentImportCandidate): String {
        return candidate.notes.firstOrNull {
            it.startsWith("Warehouse location: ") || it.startsWith("仓位：")
        }
            ?.removePrefix("Warehouse location: ")
            ?.removePrefix("仓位：")
            ?.trim()
            .orEmpty()
    }

    private fun ensureDefaultSettings() {
        val editor = preferences.edit()
        var changed = false

        if (!preferences.contains(InventoryPreferenceKeys.DEVICE_ID)) {
            editor.putString(InventoryPreferenceKeys.DEVICE_ID, defaultDeviceId())
            changed = true
        }
        if (!preferences.contains(InventoryPreferenceKeys.LAST_SYNCED_AT)) {
            editor.putString(InventoryPreferenceKeys.LAST_SYNCED_AT, text(R.string.sync_never))
            changed = true
        }
        if (!preferences.contains(InventoryPreferenceKeys.LAST_SYNC_MESSAGE)) {
            editor.putString(InventoryPreferenceKeys.LAST_SYNC_MESSAGE, text(R.string.sync_no_sync_yet))
            changed = true
        }
        if (!preferences.contains(KEY_DEFAULT_IMPORT_MIN_STOCK)) {
            editor.putInt(KEY_DEFAULT_IMPORT_MIN_STOCK, 0)
            changed = true
        }
        if (!preferences.contains(KEY_SYNC_AFTER_LOCAL_CHANGES)) {
            editor.putBoolean(
                KEY_SYNC_AFTER_LOCAL_CHANGES,
                preferences.getBoolean(InventoryPreferenceKeys.AUTO_SYNC_ENABLED, false),
            )
            changed = true
        }
        if (!preferences.contains(KEY_ENABLE_LOCAL_AUTO_RECOGNITION)) {
            editor.putBoolean(KEY_ENABLE_LOCAL_AUTO_RECOGNITION, true)
            changed = true
        }
        if (!preferences.contains(KEY_PREFER_AGGRESSIVE_AUTO_RECOGNITION)) {
            editor.putBoolean(KEY_PREFER_AGGRESSIVE_AUTO_RECOGNITION, true)
            changed = true
        }
        if (!preferences.contains(KEY_ENABLE_LOCAL_IMPORT_LEARNING)) {
            editor.putBoolean(KEY_ENABLE_LOCAL_IMPORT_LEARNING, true)
            changed = true
        }
        if (!preferences.contains(KEY_ENABLE_SERVER_JLC_LOOKUP)) {
            editor.putBoolean(
                KEY_ENABLE_SERVER_JLC_LOOKUP,
                if (preferences.contains(KEY_AUTO_ENRICH_JLC_IMPORTS)) {
                    preferences.getBoolean(KEY_AUTO_ENRICH_JLC_IMPORTS, false)
                } else {
                    false
                },
            )
            changed = true
        }
        if (!preferences.contains(KEY_AUTO_ENRICH_JLC_IMPORTS)) {
            editor.putBoolean(KEY_AUTO_ENRICH_JLC_IMPORTS, false)
            changed = true
        }
        if (!preferences.contains(KEY_OCR_ENGINE_MODE)) {
            editor.putString(KEY_OCR_ENGINE_MODE, OcrEngineMode.Auto.storageValue)
            changed = true
        }
        if (!preferences.contains(InventoryPreferenceKeys.APP_LANGUAGE)) {
            editor.putString(InventoryPreferenceKeys.APP_LANGUAGE, AppLanguage.ZhCn.storageValue)
            changed = true
        }
        if (changed) {
            editor.apply()
        }
    }

    private fun defaultDeviceId(): String {
        val androidId = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.ANDROID_ID,
        )
        return "android-${androidId?.takeLast(8) ?: "device"}"
    }

    private fun text(
        @StringRes resId: Int,
        vararg args: Any,
    ): String = appContext.getString(resId, *args)

    private fun String.isLikelyModelLike(
        sku: String,
        model: String?,
    ): Boolean {
        val normalized = trim()
        if (normalized.isBlank()) {
            return false
        }
        if (normalized.equals(sku.trim(), ignoreCase = true)) {
            return true
        }
        if (!model.isNullOrBlank() && normalized.equals(model.trim(), ignoreCase = true)) {
            return true
        }
        if (normalized.any { it.code in 0x4E00..0x9FFF } || normalized.any(Char::isWhitespace)) {
            return false
        }
        val alphaNumericCount = normalized.count(Char::isLetterOrDigit)
        val hasSeparator = normalized.any { it == '-' || it == '_' || it == '/' || it == '.' }
        return alphaNumericCount >= 5 && (hasSeparator || normalized.any(Char::isDigit))
    }

    private companion object {
        const val PREFS_NAME = InventoryPreferenceKeys.PREFS_NAME
        const val KEY_DEFAULT_IMPORT_LOCATION = "default_import_location"
        const val KEY_LAST_IMPORT_LOCATION = "last_import_location"
        const val KEY_REMEMBER_LAST_IMPORT_LOCATION = "remember_last_import_location"
        const val KEY_DEFAULT_IMPORT_MIN_STOCK = "default_import_min_stock"
        const val KEY_SYNC_AFTER_LOCAL_CHANGES = "sync_after_local_changes"
        const val KEY_ENABLE_LOCAL_AUTO_RECOGNITION = "enable_local_auto_recognition"
        const val KEY_PREFER_AGGRESSIVE_AUTO_RECOGNITION = "prefer_aggressive_auto_recognition"
        const val KEY_ENABLE_LOCAL_IMPORT_LEARNING = "enable_local_import_learning"
        const val KEY_ENABLE_SERVER_JLC_LOOKUP = "enable_server_jlc_lookup"
        const val KEY_ENABLE_FILAMENT_INVENTORY = "enable_filament_inventory"
        const val KEY_AUTO_ENRICH_JLC_IMPORTS = "auto_enrich_jlc_imports"
        const val KEY_OCR_ENGINE_MODE = "ocr_engine_mode"

    }
}
