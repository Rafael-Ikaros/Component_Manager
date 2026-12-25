package com.componentvault.android.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.componentvault.android.data.bom.BomPresetStore
import com.componentvault.android.data.bom.BomPresetCodec
import com.componentvault.android.data.bom.LocalImportLimits
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Local, offline PACK backup. The on-disk format intentionally matches the server PACK v1
 * contract, but export/import never reads the sync endpoint or requires an account.
 */
internal class InventoryPackLocalOperations(
    private val context: Context,
    private val database: InventoryDatabaseHelper,
) {
    fun export(uri: Uri, inventoryOnly: Boolean = false, legacyRfidTransport: Boolean = false) {
        val db = database.readableDatabase
        if (!inventoryOnly) check(replayPendingSidecars(context, db)) { PENDING_SIDECARS_MESSAGE }
        val tables = linkedMapOf<String, ByteArray>()
        val bomSnapshot = if (inventoryOnly) emptyList<JSONObject>() else BomPresetStore(java.io.File(context.filesDir, "bom-presets.json")).backupSnapshot()
        val bomAndroidChoices = JSONArray().apply {
            bomSnapshot.forEach { record ->
                record.optJSONObject("_android_legacy_choices")?.let { choices ->
                    put(JSONObject().put("id", record.optString("id")).put("choices", choices))
                }
            }
        }
        TABLES.forEach { table ->
            val rows = if (inventoryOnly && table == "bom_presets") emptyList() else if (table == "bom_presets") {
                // Keep the shared PACK v1 table schema server-compatible. Android-only
                // legacy choice metadata is stored in a separate optional ZIP entry.
                bomSnapshot.map { record -> JSONObject(record.toString()).apply { remove("_android_legacy_choices") }.let(::jsonObjectToMap) }
            } else readRows(db, table).map { row -> if (inventoryOnly && table == "components") row - "base_updated_at" else row }
            val compatibleRows = if (legacyRfidTransport && table == "filament_inventory") rows.map { it - FilamentRfidCompatibility.FIELD } else rows
            tables[table] = canonicalJson(compatibleRows).toByteArray(Charsets.UTF_8)
        }

        val photoStore = InventoryImageStore(context)
        val photoKeys = linkedSetOf<String>()
        for (table in listOf("components", "misc_inventory")) {
            // Scan decoded fields, not serialized JSON: a closing JSON quote or
            // escaped newline is not a photo-marker boundary.
            val rows = JSONArray(tables.getValue(table).toString(Charsets.UTF_8))
            val field = if (table == "components") "description" else "image_url"
            for (index in 0 until rows.length()) {
                PHOTO_MARKER.findAll(rows.getJSONObject(index).optString(field))
                    .forEach { photoKeys += it.groupValues[1] }
            }
        }
        val photos = linkedMapOf<String, ByteArray>()
        val photoManifest = JSONArray()
        photoKeys.sorted().forEach { key ->
            val bytes = photoStore.read(key)
            if (bytes == null || sha256(bytes) != key.substringBefore('.')) {
                photoManifest.put(JSONObject().put("key", key).put("missing", true))
            } else {
                photos[key] = bytes
                photoManifest.put(JSONObject().put("key", key).put("size_bytes", bytes.size)
                    .put("sha256", sha256(bytes)))
            }
        }

        val tableManifest = JSONObject()
        TABLES.forEach { table ->
            val rows = JSONArray(tables.getValue(table).toString(Charsets.UTF_8))
            tableManifest.put(table, JSONObject().put("count", rows.length())
                .put("sha256", sha256(tables.getValue(table))))
        }
        val quoteConfig = if (inventoryOnly) null else context.getSharedPreferences("filament_quote_calculator", Context.MODE_PRIVATE)
            .getString("config", null)
        val quoteConfigBytes = quoteConfig?.let { JSONObject().put("config", it).toString().toByteArray(Charsets.UTF_8) }
        val androidExtensions = JSONObject()
        quoteConfigBytes?.let { payload ->
            androidExtensions.put("filament_quote_calculator", JSONObject()
                .put("path", "metadata/filament-quote-calculator.json")
                .put("sha256", sha256(payload)))
        }
        val manifest = JSONObject()
            .put("format", FORMAT_ID)
            .put("format_version", FORMAT_VERSION)
            .put("application_version", runCatching { com.componentvault.android.BuildConfig.VERSION_NAME }.getOrDefault("unknown"))
            .put("created_at", utcNow())
            .put("photos", photoManifest)
            .put("tables", tableManifest)
            .put("android_extensions", androidExtensions)

        val output = context.contentResolver.openOutputStream(uri, "w")
            ?: error("无法创建 PACK 备份文件。")
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8)); zip.closeEntry()
            if (bomAndroidChoices.length() > 0) {
                zip.putNextEntry(ZipEntry("metadata/android-bom-choices.json"))
                zip.write(bomAndroidChoices.toString().toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
            quoteConfigBytes?.let { payload ->
                zip.putNextEntry(ZipEntry("metadata/filament-quote-calculator.json"))
                zip.write(payload); zip.closeEntry()
            }
            TABLES.forEach { table ->
                zip.putNextEntry(ZipEntry("data/$table.json")); zip.write(tables.getValue(table)); zip.closeEntry()
            }
            photos.forEach { (key, bytes) ->
                zip.putNextEntry(ZipEntry("resources/photos/$key")); zip.write(bytes); zip.closeEntry()
            }
        }
    }

    /** mode=replace restores the exact local snapshot; mode=merge upserts records by primary key. */
    fun restore(uri: Uri, mode: String, inventoryOnly: Boolean = false, expectedLocalRevision: String? = null): RestoreResult {
        require(mode == "merge" || mode == "replace") { "不支持的 PACK 恢复模式。" }
        val archiveBytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var count = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                count += read
                require(count <= MAX_PACK_BYTES) { "PACK 文件超过 128 MiB 限制。" }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: error("无法读取所选 PACK 文件。")
        val parsed = parseArchive(archiveBytes)
        val hasAllocations = "component_allocations" in parsed.tables
        require(mode != "replace" || hasAllocations) {
            "Replacing inventory requires a PACK with an allocation snapshot. Merge this legacy PACK instead."
        }
        val components = parsed.tables.getValue("components")
        require(components.map { it["id"] }.toSet().size == components.size) { "PACK contains duplicate component IDs." }
        val db = database.writableDatabase
        if (!inventoryOnly) check(replayPendingSidecars(context, db)) { PENDING_SIDECARS_MESSAGE }
        val bomStore = if (inventoryOnly) null else BomPresetStore(java.io.File(context.filesDir, "bom-presets.json"))
        val bomSnapshot = bomStore?.let { store ->
            val incoming = parsed.tables.getValue("bom_presets").map(::JSONObject)
            val merged = if (mode == "replace") incoming else {
                val current = store.backupSnapshot().associateBy { it.getString("id") }.toMutableMap()
                incoming.forEach { current[it.getString("id")] = it }
                current.values.toList()
            }
            validateBomSnapshot(merged)
            merged
        }

        var restoredRows = 0
        db.setForeignKeyConstraintsEnabled(false)
        try {
            db.beginTransaction()
            try {
                if (expectedLocalRevision != null) check(InventoryDirectionalTransfer.localState(db).getString("revision") == expectedLocalRevision) { context.getString(com.componentvault.android.R.string.transfer_changed) }
                val existingBrokenAllocations = brokenAllocationReferences(db)
                val localRfid = if (inventoryOnly) FilamentRfidCompatibility.localBindings(db) else emptyMap()
                if (mode == "replace") {
                    DELETE_ORDER.forEach { table -> db.delete(table, null, null) }
                    db.delete("sync_queue", null, null)
                }
                val eligibleComponents = components.filter { row ->
                    mode == "replace" || shouldApplyRow(db, "components", row)
                }.map { it["id"].toString() }.toSet()
                // Remove only the accepted primary keys before inserting any
                // component, so SKU swaps and soft-delete handoffs use the final set.
                // Foreign keys are disabled for the snapshot replacement as a whole.
                if (mode == "merge") {
                    eligibleComponents.forEach { id ->
                        db.delete("components", "id=?", arrayOf(id))
                        if (hasAllocations) db.delete("component_allocations", "component_id=?", arrayOf(id))
                    }
                }
                INSERT_ORDER.forEach { table ->
                    val rows = parsed.tables[table].orEmpty().filter { row ->
                        when (table) {
                            "components" -> row["id"].toString() in eligibleComponents
                            "component_allocations" -> row["component_id"].toString() in eligibleComponents
                            else -> !inventoryOnly || mode == "replace" || shouldApplyRow(db, table, row)
                        }
                    }
                    rows.forEach { row ->
                        var incoming = if (inventoryOnly && table == "components") row + ("base_updated_at" to row["updated_at"]) else row
                        if (inventoryOnly && table == "filament_inventory") {
                            incoming = jsonObjectToMap(
                                FilamentRfidCompatibility.preserveLocal(
                                    incoming = JSONObject(row),
                                    saved = localRfid[row["id"].toString()],
                                    allowRemoteConflictOverride = mode == "replace",
                                ),
                            )
                        }
                        upsert(db, table, incoming)
                        if (inventoryOnly) removeTransferredQueueEntry(db, table, row)
                    }
                    restoredRows += rows.size
                }
                // Older PACK files may predate the current RFID brand/material presets.
                // Re-normalize both trees before commit; custom user nodes remain intact.
                database.normalizeAfterPackRestore(db)
                require((brokenAllocationReferences(db) - existingBrokenAllocations).isEmpty()) {
                    "PACK references a missing component or allocation location."
                }
                validateAllocationTotals(db, eligibleComponents)
                if (bomSnapshot != null) {
                    enqueueSidecars(db, bomSnapshot, mode == "replace" || parsed.quoteConfig != null, parsed.quoteConfig)
                }
                // Keep existing originals and publish immutable new files before
                // the database commits references to them.
                if (parsed.photos.isNotEmpty()) {
                    val imageStore = InventoryImageStore(context)
                    parsed.photos.values.forEach { imageStore.persist(it) }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            db.setForeignKeyConstraintsEnabled(true)
        }
        val sidecarsPending = bomSnapshot != null && !replayPendingSidecars(context, db)
        return RestoreResult(restoredRows + parsed.tables.getValue("bom_presets").size, parsed.photos.size, mode, sidecarsPending)
    }

    private fun brokenAllocationReferences(db: SQLiteDatabase): Set<Pair<String, String>> =
        db.rawQuery(
            """
            SELECT a.component_id,a.location_id FROM component_allocations a
            LEFT JOIN components c ON c.id=a.component_id
            LEFT JOIN storage_locations l ON l.id=a.location_id
            WHERE c.id IS NULL OR l.id IS NULL
            """.trimIndent(), null,
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) } }

    private fun validateAllocationTotals(db: SQLiteDatabase, componentIds: Set<String>) {
        componentIds.forEach { id ->
            db.rawQuery(
                """
                SELECT c.sku FROM components c JOIN component_allocations a ON a.component_id=c.id
                WHERE c.id=? AND c.deleted=0 GROUP BY c.id HAVING c.quantity<>SUM(a.quantity)
                """.trimIndent(), arrayOf(id),
            ).use { cursor ->
                require(!cursor.moveToFirst()) { "PACK allocations do not match the quantity for SKU ${cursor.getString(0)}." }
            }
        }
    }

    private fun enqueueSidecars(db: SQLiteDatabase, bom: List<JSONObject>, applyQuote: Boolean, quoteConfig: String?) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS pending_pack_sidecars (
                id INTEGER PRIMARY KEY CHECK(id=1), bom_json TEXT, apply_quote INTEGER NOT NULL, quote_config TEXT
            )
        """.trimIndent())
        val bomJson = JSONArray().apply { bom.forEach { put(it) } }.toString()
        db.execSQL(
            "INSERT INTO pending_pack_sidecars(id,bom_json,apply_quote,quote_config) VALUES(1,?,?,?)",
            arrayOf(bomJson, if (applyQuote) 1 else 0, quoteConfig),
        )
    }

    private fun shouldApplyRow(db: SQLiteDatabase, table: String, row: Map<String, Any?>): Boolean {
        val incoming = row["updated_at"]?.toString() ?: return true
        val keys = PRIMARY_KEYS.getValue(table)
        return db.rawQuery("SELECT updated_at FROM $table WHERE " + keys.joinToString(" AND ") { "$it=?" },
            keys.map { row[it].toString() }.toTypedArray()).use { cursor ->
            !cursor.moveToFirst() || SyncProtocol.isRemoteAtLeastAsNew(cursor.getString(0), incoming)
        }
    }

    private fun removeTransferredQueueEntry(db: SQLiteDatabase, table: String, row: Map<String, Any?>) {
        val type = when (table) {
            "components" -> "component"
            "stock_movements" -> "stock_movement"
            "storage_locations" -> "storage_location"
            "inventory_groups" -> "inventory_group"
            "inventory_group_rules" -> "inventory_group_rule"
            "component_group_assignments" -> "component_group_assignment"
            "filament_inventory" -> "filament"
            "misc_inventory" -> "misc_item"
            "typed_inventory_movements" -> "typed_inventory_movement"
            else -> return
        }
        val id = row[if (table == "component_group_assignments") "component_id" else "id"].toString()
        val incoming = row["updated_at"]?.toString() ?: return
        db.rawQuery("SELECT entity_updated_at FROM sync_queue WHERE entity_type=? AND entity_id=?", arrayOf(type, id)).use { cursor ->
            if (cursor.moveToFirst() && SyncProtocol.isRemoteAtLeastAsNew(cursor.getString(0), incoming)) {
                db.delete("sync_queue", "entity_type=? AND entity_id=?", arrayOf(type, id))
            }
        }
    }

    private fun parseArchive(bytes: ByteArray): ParsedPack {
        require(bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()) { "所选文件不是有效的 ZIP/PACK 文件。" }
        val entries = linkedMapOf<String, ByteArray>()
        var expanded = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory) { "PACK 不允许包含目录条目。" }
                require(!entry.name.startsWith('/') && entry.name.split('/').none { it == ".." } && '\\' !in entry.name) {
                    "PACK 含有不安全的文件路径。"
                }
                require(entry.name !in entries) { "PACK 含有重复文件条目。" }
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    expanded += read
                    require(expanded <= MAX_UNCOMPRESSED_BYTES) { "PACK 解压后超过 256 MiB 限制。" }
                    out.write(buffer, 0, read)
                }
                entries[entry.name] = out.toByteArray()
            }
        }
        val manifest = JSONObject(entries["manifest.json"]?.toString(Charsets.UTF_8) ?: error("PACK 缺少 manifest.json。"))
        require(manifest.optString("format") == FORMAT_ID && manifest.optInt("format_version") == FORMAT_VERSION) {
            "不支持的 PACK 格式或版本。"
        }
        val tableManifest = manifest.optJSONObject("tables") ?: error("PACK 表清单无效。")
        val tables = linkedMapOf<String, List<Map<String, Any?>>>()
        TABLES.forEach { table ->
            val path = "data/$table.json"
            if (table == "component_allocations" && path !in entries && !tableManifest.has(table)) return@forEach
            val payload = entries[path] ?: error("PACK 缺少数据表：$table")
            val details = tableManifest.optJSONObject(table) ?: error("PACK 缺少 $table 的完整性信息。")
            require(sha256(payload) == details.optString("sha256")) { "PACK 数据完整性校验失败：$table" }
            val array = JSONArray(payload.toString(Charsets.UTF_8))
            require(array.length() <= MAX_ROWS && array.length() == details.optInt("count", -1)) { "PACK 数据表 $table 行数无效。" }
            tables[table] = List(array.length()) { jsonObjectToMap(array.getJSONObject(it)) }
        }
        // Validate BOM records before any database mutation, so a malformed preset
        // cannot leave a partially restored local inventory snapshot.
        validateBomSnapshot(tables.getValue("bom_presets").map(::JSONObject))
        val photos = linkedMapOf<String, ByteArray>()
        val photoList = manifest.optJSONArray("photos") ?: JSONArray()
        require(photoList.length() <= MAX_PHOTOS) { "PACK 图片清单过大。" }
        for (i in 0 until photoList.length()) {
            val item = photoList.getJSONObject(i)
            val key = item.optString("key")
            require(PHOTO_KEY.matches(key)) { "PACK 图片资源标识无效。" }
            if (item.optBoolean("missing")) continue
            val payload = entries["resources/photos/$key"] ?: error("PACK 缺少图片资源：$key")
            require(payload.size <= MAX_PHOTO_BYTES && payload.size == item.optInt("size_bytes") &&
                sha256(payload) == item.optString("sha256") && sha256(payload) == key.substringBefore('.')) {
                "PACK 图片完整性校验失败：$key"
            }
            require(WorkbookImageCodec.validateImage(payload) == key.substringAfter('.')) {
                "PACK photo format does not match its resource key."
            }
            photos[key] = payload
        }
        entries["metadata/android-bom-choices.json"]?.let { metadataBytes ->
            val metadata = JSONArray(metadataBytes.toString(Charsets.UTF_8))
            val choiceById = (0 until metadata.length()).mapNotNull { index ->
                val item = metadata.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                val choices = item.optJSONObject("choices") ?: return@mapNotNull null
                id.takeIf(String::isNotBlank)?.let { it to jsonObjectToMap(choices) }
            }.toMap()
            tables["bom_presets"] = tables.getValue("bom_presets").map { row ->
                val choices = choiceById[row["id"]?.toString()]
                if (choices == null) row else row + ("_android_legacy_choices" to choices)
            }
        }
        val quoteConfig = run {
            val extension = manifest.optJSONObject("android_extensions")?.optJSONObject("filament_quote_calculator")
                ?: return@run null
            val path = extension.optString("path")
            require(path == "metadata/filament-quote-calculator.json") { "PACK 报价配置路径无效。" }
            val payload = entries[path] ?: error("PACK 缺少报价计算器配置。")
            require(sha256(payload) == extension.optString("sha256")) { "PACK 报价计算器配置完整性校验失败。" }
            val raw = JSONObject(payload.toString(Charsets.UTF_8)).optString("config").takeIf(String::isNotBlank)
            raw?.let { JSONObject(it) } // validate before any local data is changed
            raw
        }
        return ParsedPack(tables, photos, quoteConfig)
    }

    private fun validateBomSnapshot(records: List<JSONObject>) {
        require(records.size <= LocalImportLimits.MAX_DATA_ROWS) { "BOM preset limit exceeded." }
        records.forEach(BomPresetCodec::validateRecord)
        require(records.map { it.getString("id") }.toSet().size == records.size) { "PACK contains duplicate BOM preset IDs." }
    }

    private fun readRows(db: android.database.sqlite.SQLiteDatabase, table: String): List<Map<String, Any?>> {
        return db.rawQuery("SELECT * FROM $table", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.rowMap()) }
        }
    }

    private fun Cursor.rowMap(): Map<String, Any?> = buildMap {
        for (index in 0 until columnCount) {
            put(getColumnName(index), when (getType(index)) {
                Cursor.FIELD_TYPE_NULL -> null
                Cursor.FIELD_TYPE_INTEGER -> getLong(index)
                Cursor.FIELD_TYPE_FLOAT -> getDouble(index)
                Cursor.FIELD_TYPE_BLOB -> android.util.Base64.encodeToString(getBlob(index), android.util.Base64.NO_WRAP)
                else -> getString(index)
            })
        }
    }

    private fun upsert(db: SQLiteDatabase, table: String, row: Map<String, Any?>) {
        val keys = PRIMARY_KEYS.getValue(table)
        require(keys.all(row::containsKey)) { "PACK 数据表 $table 缺少主键。" }
        val columns = db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) }
        }
        val values = ContentValues()
        row.forEach { (key, value) ->
            if (key !in columns) return@forEach // newer server builds may append sync-only columns
            when (value) {
                null -> values.putNull(key)
                is String -> values.put(key, value)
                is Int -> values.put(key, value)
                is Long -> values.put(key, value)
                is Double -> values.put(key, value)
                is Boolean -> values.put(key, if (value) 1 else 0)
                else -> values.put(key, value.toString())
            }
        }
        val conflict = if (table == "components") SQLiteDatabase.CONFLICT_ABORT else SQLiteDatabase.CONFLICT_REPLACE
        val inserted = db.insertWithOnConflict(table, null, values, conflict)
        check(inserted >= 0) { "写入 PACK 数据表 $table 失败。" }
    }

    private fun jsonObjectToMap(json: JSONObject): Map<String, Any?> = buildMap {
        json.keys().forEach { key -> put(key, jsonValue(json.get(key))) }
    }

    private fun jsonValue(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> jsonObjectToMap(value)
        is JSONArray -> List(value.length()) { index -> jsonValue(value.get(index)) }
        else -> value
    }

    private fun canonicalJson(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is String -> JSONObject.quote(value)
        is Boolean -> if (value) "true" else "false"
        is Number -> value.toString()
        is Map<*, *> -> value.entries.sortedBy { it.key.toString() }
            .joinToString(prefix = "{", postfix = "}", separator = ",") { "${JSONObject.quote(it.key.toString())}:${canonicalJson(it.value)}" }
        is Iterable<*> -> value.joinToString(prefix = "[", postfix = "]", separator = ",") { canonicalJson(it) }
        else -> JSONObject.quote(value.toString())
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    internal data class RestoreResult(val rows: Int, val photos: Int, val mode: String, val sidecarsPending: Boolean = false)
    private data class ParsedPack(
        val tables: Map<String, List<Map<String, Any?>>>,
        val photos: Map<String, ByteArray>,
        val quoteConfig: String?,
    ) {
        fun result(rowCount: Int, mode: String) = RestoreResult(rowCount, photos.size, mode)
    }

    companion object {
        private const val PENDING_SIDECARS_MESSAGE = "库存已恢复，BOM 或报价设置仍待写入。请检查设备存储后重新打开应用。"

        internal fun replayPendingSidecars(context: Context, db: SQLiteDatabase): Boolean {
            val queueExists = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='pending_pack_sidecars'", null,
            ).use { it.moveToFirst() }
            if (!queueExists || !db.rawQuery("SELECT 1 FROM pending_pack_sidecars WHERE id=1", null).use { it.moveToFirst() }) {
                return true
            }
            if (db.isReadOnly) return false
            return runCatching {
                // Acknowledge each store separately. Repeating a write after a crash
                // is safe because both operations replace with the same value.
                db.beginTransaction()
                try {
                    val bomJson = db.rawQuery("SELECT bom_json FROM pending_pack_sidecars WHERE id=1", null)
                        .use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    if (bomJson != null) {
                        val records = JSONArray(bomJson)
                        BomPresetStore(java.io.File(context.filesDir, "bom-presets.json"))
                            .restoreBackupSnapshot(List(records.length()) { records.getJSONObject(it) })
                        db.execSQL("UPDATE pending_pack_sidecars SET bom_json=NULL WHERE id=1")
                    }
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }

                db.beginTransaction()
                try {
                    db.rawQuery("SELECT apply_quote,quote_config FROM pending_pack_sidecars WHERE id=1", null).use { cursor ->
                        if (cursor.moveToFirst() && cursor.getInt(0) == 1) {
                            val editor = context.getSharedPreferences("filament_quote_calculator", Context.MODE_PRIVATE).edit()
                            val config = cursor.getString(1)
                            if (config == null) editor.remove("config") else editor.putString("config", config)
                            check(editor.commit()) { "Could not save restored quote settings." }
                        }
                    }
                    db.delete("pending_pack_sidecars", "id=1", null)
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }.onFailure { android.util.Log.w("InventoryPack", "PACK settings restore is pending", it) }.isSuccess
        }

        const val FORMAT_ID = "component-vault-pack"
        const val FORMAT_VERSION = 1
        const val MAX_PACK_BYTES = 128L * 1024 * 1024
        const val MAX_UNCOMPRESSED_BYTES = 256L * 1024 * 1024
        const val MAX_PHOTO_BYTES = 5 * 1024 * 1024
        const val MAX_ROWS = 200_000
        const val MAX_PHOTOS = 50_000
        val PHOTO_KEY = Regex("[0-9a-f]{64}\\.(?:png|jpg)")
        val PHOTO_MARKER = Regex("本地图片：[ \\t]*([0-9a-f]{64}\\.(?:png|jpg))(?=$|[\\s；;])")
        val TABLES = listOf("bom_presets", "components", "storage_locations", "component_allocations", "stock_movements",
            "inventory_groups", "inventory_group_rules", "component_group_assignments", "filament_inventory", "misc_inventory", "typed_inventory_movements")
        val PRIMARY_KEYS = mapOf(
            "bom_presets" to listOf("id"), "components" to listOf("id"), "storage_locations" to listOf("id"),
            "component_allocations" to listOf("component_id", "location_id"), "stock_movements" to listOf("id"),
            "inventory_groups" to listOf("id"), "inventory_group_rules" to listOf("id"),
            "component_group_assignments" to listOf("component_id"), "filament_inventory" to listOf("id"),
            "misc_inventory" to listOf("id"), "typed_inventory_movements" to listOf("id"),
        )
        val DELETE_ORDER = listOf("component_allocations", "stock_movements", "typed_inventory_movements", "component_group_assignments",
            "inventory_group_rules", "filament_inventory", "misc_inventory", "components", "storage_locations", "inventory_groups")
        val INSERT_ORDER = listOf("components", "storage_locations", "inventory_groups", "inventory_group_rules", "component_group_assignments",
            "stock_movements", "component_allocations", "filament_inventory", "misc_inventory", "typed_inventory_movements")
    }
}
