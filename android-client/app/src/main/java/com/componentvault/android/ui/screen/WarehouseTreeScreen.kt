package com.componentvault.android.ui.screen

import com.componentvault.android.R

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.componentvault.android.data.InventoryDatabaseHelper
import com.componentvault.android.data.WarehouseTreeRepository
import com.componentvault.android.data.enqueueEntity
import com.componentvault.android.data.randomId
import com.componentvault.android.data.utcNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class WarehouseNode(
    val id: String,
    val name: String,
    val parentId: String?,
    val type: String,
    val source: String,
    val sortOrder: Int,
    val isPartsLocation: Boolean,
)

internal enum class WarehouseManagementPage(val label: Int) {
    Components(R.string.warehouse_management_storage_tab),
    Parts(R.string.warehouse_management_parts_tab),
    Tree(R.string.warehouse_management_tree_tab),
}

@Composable
internal fun WarehouseManagementTabs(
    selectedPage: WarehouseManagementPage,
    enabled: Boolean,
    onSelectPage: (WarehouseManagementPage) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().selectableGroup().horizontalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WarehouseManagementPage.entries.forEach { page ->
            WarehouseTabPill(stringResource(page.label), page == selectedPage, enabled) { onSelectPage(page) }
        }
    }
}

@Composable
private fun WarehouseTabPill(label: String, isSelected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(min = 48.dp).semantics { selected = isSelected }
    if (isSelected) {
        Button(onClick = onClick, modifier = modifier, enabled = enabled, shape = CircleShape) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled, shape = CircleShape) { Text(label) }
    }
}

@Composable
internal fun WarehouseTreeScreen(
    onDismiss: () -> Unit,
    onPrintLabel: (String, String) -> Unit = { _, _ -> },
    onInventoryChanged: () -> Unit = {},
    includeFilament: Boolean = false,
    tabs: @Composable (Boolean) -> Unit = {},
) {
    val text = rememberFeatureText()
    val context = LocalContext.current
    val helper = remember { InventoryDatabaseHelper(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf(emptyList<WarehouseNode>()) }
    var expandedNodeIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val listState = rememberLazyListState()
    var editorVisible by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<WarehouseNode?>(null) }
    var name by remember { mutableStateOf("") }
    var parentId by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<WarehouseNode?>(null) }
    var editActionsTarget by remember { mutableStateOf<WarehouseNode?>(null) }
    var operationMessage by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    DisposableEffect(helper) { onDispose { helper.close() } }

    LaunchedEffect(refresh) {
        groups = withContext(Dispatchers.IO) {
            val rows = mutableListOf<WarehouseNode>()
            helper.readableDatabase.rawQuery(
                "SELECT id,name,parent_id,inventory_type,source,sort_order,source_key FROM inventory_groups " +
                    "WHERE deleted=0 ORDER BY sort_order,name COLLATE NOCASE,id",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) rows += WarehouseNode(
                    cursor.getString(0), cursor.getString(1),
                    if (cursor.isNull(2)) null else cursor.getString(2),
                    cursor.getString(3), cursor.getString(4), cursor.getInt(5),
                    cursor.getString(6)?.startsWith(WarehouseTreeRepository.PARTS_LOCATION_KEY_PREFIX) == true,
                )
            }
            rows
        }
    }

    fun mutate(action: (SQLiteDatabase) -> Unit) {
        busy = true
        operationMessage = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    helper.writableDatabase.beginTransaction()
                    try {
                        action(helper.writableDatabase)
                        helper.writableDatabase.setTransactionSuccessful()
                    } finally {
                        helper.writableDatabase.endTransaction()
                    }
                }
                operationMessage = text.get(R.string.feature_warehouse_tree_updated_413)
                failed = false
                refresh++
                onInventoryChanged()
            } catch (error: Exception) {
                operationMessage = error.message ?: text.get(R.string.feature_warehouse_tree_operation_failed_414)
                failed = true
            } finally {
                busy = false
            }
        }
    }

    val visibleRootIds = if (includeFilament) {
        setOf("lcsc-component-library", "filament-warehouse-root", "misc-warehouse-root")
    } else {
        setOf("lcsc-component-library", "misc-warehouse-root")
    }
    val scopedGroups = groups.filter { node -> groups.rootOf(node) in visibleRootIds }

    val availableParents = scopedGroups.filter { node ->
        !node.isPartsLocation && (node.id in visibleRootIds || node.parentId in visibleRootIds)
    }.sortedWith(compareBy<WarehouseNode> { it.sortOrder }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id })
    val selectedParent = availableParents.firstOrNull { it.id == parentId }

    SettingsRouteScaffold(
        title = text.get(R.string.feature_warehouse_categories_415),
        onBack = onDismiss,
        navigationEnabled = !busy,
        headerTopPadding = 8.dp,
        belowHeader = { tabs(!busy) },
        headerActions = {
            Button(
                onClick = {
                    editing = null
                    name = ""
                    parentId = null
                    editorVisible = true
                },
                enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(15.dp),
            ) { Text(text.get(R.string.feature_add_category_416)) }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            operationMessage?.let {
                Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
            }
            Spacer(Modifier.height(4.dp))
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val ordered = scopedGroups.visibleWarehouseTree(expandedNodeIds.toSet())
                items(ordered, key = { it.id }) { node ->
                    val depth = scopedGroups.countDepth(node)
                    val isRoot = node.id in visibleRootIds
                    Row(
                        Modifier.fillMaxWidth().padding(start = (depth * 18).dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        VaultCard(Modifier.weight(1f)) {
                            Row(
                                Modifier.padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val hasChildren = scopedGroups.any { it.parentId == node.id }
                                val expanded = node.id in expandedNodeIds
                                val expandAction = stringResource(if (expanded) R.string.warehouse_tree_collapse else R.string.warehouse_tree_expand)
                                val branchModifier = if (hasChildren) {
                                    Modifier.clickable(enabled = !busy, role = Role.Button, onClickLabel = expandAction) {
                                        expandedNodeIds = if (expanded) expandedNodeIds - node.id else expandedNodeIds + node.id
                                    }
                                } else Modifier
                                Row(
                                    Modifier.weight(1f).heightIn(min = 48.dp).then(branchModifier)
                                        .padding(start = 4.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (hasChildren) {
                                        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                                        Icon(
                                            painterResource(if (expanded) R.drawable.v2_chevron_down else R.drawable.v2_chevron_right),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp).rotate(if (rtl && !expanded) 180f else 0f),
                                        )
                                    } else {
                                        Spacer(Modifier.size(20.dp))
                                    }
                                    Text(
                                        if (node.source == "builtin") text.displayGroupPath(node.name) else node.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        val path = groups.pathOf(node).joinToString(" / ")
                                        onPrintLabel(node.id, path)
                                    },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                ) { Text(text.get(R.string.feature_label_418)) }
                                if (!isRoot) {
                                    TextButton(
                                        onClick = { editActionsTarget = node },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                    ) { Text(text.get(R.string.feature_edit_397)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editorVisible) {
        AlertDialog(
            onDismissRequest = { if (!busy) editorVisible = false },
            title = { Text(if (editing == null) text.get(R.string.feature_add_warehouse_category_419) else text.get(R.string.feature_rename_category_420)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    VaultFormField(value = name, onValueChange = { name = it }, label = { Text(text.get(R.string.feature_category_name_123)) }, singleLine = true)
                    if (editing == null) {
                        WarehouseCategoryParentPicker(
                            parents = availableParents,
                            current = selectedParent,
                            onSelect = { parentId = it },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !busy && (editing != null || selectedParent != null), onClick = {
                    val newName = name.trim()
                    val now = utcNow()
                    val existing = editing
                    if (existing != null) {
                        mutate { db ->
                            // Rename the tree node first so the SQL below resolves the
                            // new hierarchy labels. Inventory rows keep stable group IDs.
                            db.execSQL("UPDATE inventory_groups SET name=?,updated_at=? WHERE id=? AND deleted=0", arrayOf(newName, now, existing.id))
                            val parent = groups.firstOrNull { it.id == existing.parentId }
                            val rootId = groups.rootOf(existing)

                            fun changedIds(sql: String, args: Array<String>): List<String> =
                                db.rawQuery(sql, args).use { cursor ->
                                    buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
                                }

                            when {
                                // Component type (level 1): update all assigned component
                                // categories and all child package location display names.
                                existing.type == "component" && parent?.id == WarehouseTreeRepository.COMPONENT_ROOT_ID -> {
                                    val ids = changedIds(
                                        "SELECT DISTINCT c.id FROM components c LEFT JOIN component_group_assignments a " +
                                            "ON a.component_id=c.id AND a.deleted=0 LEFT JOIN inventory_groups leaf " +
                                            "ON leaf.id=a.group_id AND leaf.deleted=0 " +
                                            "WHERE c.deleted=0 AND (leaf.parent_id=? OR (c.category=? AND NOT EXISTS " +
                                            "(SELECT 1 FROM component_group_assignments active WHERE active.component_id=c.id AND active.deleted=0)))",
                                        arrayOf(existing.id, existing.name),
                                    )
                                    db.execSQL(
                                        "UPDATE components SET category=?,updated_at=? WHERE deleted=0 AND (id IN (" +
                                            "SELECT a.component_id FROM component_group_assignments a JOIN inventory_groups leaf " +
                                            "ON leaf.id=a.group_id AND leaf.deleted=0 WHERE a.deleted=0 AND leaf.parent_id=?) " +
                                            "OR (category=? AND NOT EXISTS (SELECT 1 FROM component_group_assignments active " +
                                            "WHERE active.component_id=components.id AND active.deleted=0)))",
                                        arrayOf(newName, now, existing.id, existing.name),
                                    )
                                    ids.forEach { enqueueEntity(db, "component", it, now) }
                                    val packageLocations = db.rawQuery(
                                        "SELECT package.id,package.name FROM inventory_groups package " +
                                            "JOIN inventory_groups kind ON kind.id=package.parent_id AND kind.deleted=0 " +
                                            "WHERE package.parent_id=? AND package.deleted=0",
                                        arrayOf(existing.id),
                                    ).use { cursor -> buildList {
                                        while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1))
                                    } }
                                    packageLocations.forEach { (locationId, packageName) ->
                                        db.execSQL(
                                            "UPDATE storage_locations SET name=?,updated_at=? WHERE id=? AND name=? AND deleted=0",
                                            arrayOf("$newName / $packageName", now, locationId, "${existing.name} / $packageName"),
                                        )
                                    }
                                }

                                // Component package (level 2): update package_name on all
                                // assigned components and keep the legacy location name.
                                existing.type == "component" && parent?.parentId == WarehouseTreeRepository.COMPONENT_ROOT_ID -> {
                                    val ids = changedIds(
                                        "SELECT DISTINCT c.id FROM components c LEFT JOIN component_group_assignments a " +
                                            "ON a.component_id=c.id AND a.deleted=0 WHERE c.deleted=0 AND " +
                                            "(a.group_id=? OR (c.category=? AND c.package_name=? AND NOT EXISTS " +
                                            "(SELECT 1 FROM component_group_assignments active WHERE active.component_id=c.id AND active.deleted=0)))",
                                        arrayOf(existing.id, parent.name, existing.name),
                                    )
                                    db.execSQL(
                                        "UPDATE components SET package_name=?,updated_at=? WHERE deleted=0 AND " +
                                            "(id IN (SELECT component_id FROM component_group_assignments WHERE group_id=? AND deleted=0) " +
                                            "OR (category=? AND package_name=? AND NOT EXISTS (SELECT 1 FROM component_group_assignments active " +
                                            "WHERE active.component_id=components.id AND active.deleted=0)))",
                                        arrayOf(newName, now, existing.id, parent.name, existing.name),
                                    )
                                    ids.forEach { enqueueEntity(db, "component", it, now) }
                                    db.execSQL(
                                        "UPDATE storage_locations SET name=?,updated_at=? WHERE id=? AND name=? AND deleted=0",
                                        arrayOf("${parent.name} / $newName", now, existing.id, "${parent.name} / ${existing.name}"),
                                    )
                                }

                                // Filament brand (level 1): a material leaf can be shared
                                // by several brands, but every record under this brand
                                // carries the brand label as denormalized inventory data.
                                existing.type == "misc" && rootId == WarehouseTreeRepository.FILAMENT_ROOT_ID &&
                                    parent?.id == WarehouseTreeRepository.FILAMENT_ROOT_ID -> {
                                    val ids = changedIds(
                                        "SELECT id FROM filament_inventory WHERE deleted=0 AND group_id IN " +
                                            "(SELECT id FROM inventory_groups WHERE parent_id=? AND deleted=0)",
                                        arrayOf(existing.id),
                                    )
                                    db.execSQL(
                                        "UPDATE filament_inventory SET brand=?,updated_at=? WHERE deleted=0 AND group_id IN " +
                                            "(SELECT id FROM inventory_groups WHERE parent_id=? AND deleted=0)",
                                        arrayOf(newName, now, existing.id),
                                    )
                                    ids.forEach { enqueueEntity(db, "filament", it, now) }
                                }

                                // Filament material (level 2): update all stock records
                                // assigned to this leaf, while preserving their brand.
                                existing.type == "misc" && rootId == WarehouseTreeRepository.FILAMENT_ROOT_ID &&
                                    parent?.parentId == WarehouseTreeRepository.FILAMENT_ROOT_ID -> {
                                    val ids = changedIds(
                                        "SELECT id FROM filament_inventory WHERE deleted=0 AND group_id=?",
                                        arrayOf(existing.id),
                                    )
                                    db.execSQL(
                                        "UPDATE filament_inventory SET material=?,updated_at=? WHERE deleted=0 AND group_id=?",
                                        arrayOf(newName, now, existing.id),
                                    )
                                    ids.forEach { enqueueEntity(db, "filament", it, now) }
                                }
                            }
                            enqueueEntity(db, "inventory_group", existing.id, now)
                        }
                    } else {
                        selectedParent?.let { parent ->
                            val type = if (parent.type == "component") "component" else "misc"
                            val newId = "warehouse-${randomId()}"
                            mutate { db ->
                                val activeParent = db.rawQuery(
                                    "SELECT 1 FROM inventory_groups WHERE id=? AND deleted=0 AND COALESCE(parent_id,'')=? " +
                                        "AND COALESCE(source_key,'') NOT LIKE 'parts-location:%'",
                                    arrayOf(parent.id, parent.parentId.orEmpty()),
                                ).use { it.moveToFirst() }
                                check(activeParent) { text.get(R.string.feature_select_a_valid_parent_category_423) }
                                db.insertOrThrow("inventory_groups", null, ContentValues().apply {
                                    put("id", newId); put("inventory_type", type); put("parent_id", parent.id)
                                    put("name", newName); put("source", "custom"); put("sort_order", 0)
                                    put("updated_at", now); put("deleted", 0)
                                })
                                enqueueEntity(db, "inventory_group", newId, now)
                                if (type == "component" && parent.parentId != null) {
                                    val fullName = "${parent.name} / $newName"
                                    db.insertWithOnConflict("storage_locations", null, ContentValues().apply {
                                        put("id", newId); put("name", fullName); put("updated_at", now); put("deleted", 0)
                                    }, SQLiteDatabase.CONFLICT_REPLACE)
                                }
                            }
                        }
                    }
                    editorVisible = false
                }) { Text(text.get(R.string.feature_save_117)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { editorVisible = false }) { Text(text.get(R.string.feature_cancel_119)) } },
        )
    }

    editActionsTarget?.let { node ->
        AlertDialog(
            onDismissRequest = { if (!busy) editActionsTarget = null },
            title = { Text(text.get(R.string.feature_edit_category_424)) },
            text = { Text(text.get(R.string.feature_value_nchoose_an_action_425, node.name)) },
            confirmButton = {
                TextButton(onClick = {
                    editing = node
                    name = node.name
                    editorVisible = true
                    editActionsTarget = null
                }) { Text(text.get(R.string.feature_rename_426)) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = !busy, onClick = {
                        deleteTarget = node
                        editActionsTarget = null
                    }) { Text(text.get(R.string.feature_delete_188)) }
                    TextButton(onClick = { editActionsTarget = null }) { Text(text.get(R.string.feature_cancel_119)) }
                }
            },
        )
    }

    deleteTarget?.let { node ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text(text.get(R.string.feature_delete_category_427)) },
            text = { Text(text.get(R.string.feature_delete_value_categories_with_children_or_inventory_cannot_be_delet_428, node.name)) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    mutate { db ->
                        check(WarehouseTreeRepository.deleteUnusedGroup(db, node.id)) {
                            text.get(R.string.feature_category_still_contains_children_or_inventory_reassign_them_first_429)
                        }
                    }
                    deleteTarget = null
                }) { Text(text.get(R.string.feature_delete_188)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { deleteTarget = null }) { Text(text.get(R.string.feature_cancel_119)) } },
        )
    }
}

private fun List<WarehouseNode>.countDepth(node: WarehouseNode): Int {
    var current = node
    var depth = 0
    val seen = mutableSetOf<String>()
    while (current.parentId != null && seen.add(current.id)) {
        current = firstOrNull { it.id == current.parentId } ?: break
        depth++
    }
    return depth
}

private fun List<WarehouseNode>.rootOf(node: WarehouseNode): String? {
    var current = node
    val seen = mutableSetOf<String>()
    while (seen.add(current.id)) {
        if (current.id in setOf("lcsc-component-library", "filament-warehouse-root", "misc-warehouse-root")) return current.id
        current = firstOrNull { it.id == current.parentId } ?: return null
    }
    return null
}

private fun List<WarehouseNode>.pathOf(node: WarehouseNode): List<String> {
    val result = mutableListOf<String>()
    var current: WarehouseNode? = node
    val seen = mutableSetOf<String>()
    while (current != null && seen.add(current.id)) {
        result.add(0, current.name)
        current = firstOrNull { it.id == current?.parentId }
    }
    return result
}

@Composable
private fun WarehouseCategoryParentPicker(
    parents: List<WarehouseNode>,
    current: WarehouseNode?,
    onSelect: (String?) -> Unit,
) {
    val text = rememberFeatureText()
    val children = parents.filter { it.parentId == current?.id }
    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.warehouse_create_parent_heading),
            style = MaterialTheme.typography.titleSmall,
        )
        if (current != null) {
            Text(
                text.get(R.string.feature_add_under_value_421, text.displayGroupPath(parents.pathOf(current).joinToString(" / "))),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp),
            )
            TextButton(onClick = { onSelect(current.parentId) }) {
                Text(stringResource(if (current.parentId == null) R.string.warehouse_create_back_to_roots
                    else R.string.warehouse_create_back_to_parent))
            }
        }
        if (children.isNotEmpty()) {
            HorizontalDivider()
            key(current?.id) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
                    items(children, key = { it.id }) { child ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                .testTag("warehouse_parent_${child.id}")
                                .clickable(role = Role.Button) { onSelect(child.id) }
                                .padding(vertical = 6.dp, horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (child.source == "builtin") text.displayGroupPath(child.name) else child.name,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (current == null) {
                                Icon(painterResource(R.drawable.v2_chevron_right), null, Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

private fun List<WarehouseNode>.visibleWarehouseTree(expanded: Set<String>): List<WarehouseNode> {
    val roots = listOf("lcsc-component-library", "filament-warehouse-root", "misc-warehouse-root")
    val result = mutableListOf<WarehouseNode>()
    fun visit(parentId: String) {
        if (parentId !in expanded) return
        filter { it.parentId == parentId }
            .sortedWith(compareBy<WarehouseNode> { it.sortOrder }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id })
            .forEach { child ->
                result += child
                visit(child.id)
            }
    }
    roots.forEach { id -> firstOrNull { it.id == id }?.let { root -> result += root; visit(root.id) } }
    return result
}
