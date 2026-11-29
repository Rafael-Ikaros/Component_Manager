package com.componentvault.android.ui.screen

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.componentvault.android.data.InventoryDatabaseHelper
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
)

@Composable
internal fun WarehouseTreeScreen(
    onDismiss: () -> Unit,
    onPrintLabel: (String, String) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val helper = remember { InventoryDatabaseHelper(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf(emptyList<WarehouseNode>()) }
    var expandedNodeIds by remember { mutableStateOf(emptySet<String>()) }
    var editorVisible by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<WarehouseNode?>(null) }
    var name by remember { mutableStateOf("") }
    var parentId by remember { mutableStateOf("lcsc-component-library") }
    var parentMenu by remember { mutableStateOf(false) }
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
                "SELECT id,name,parent_id,inventory_type,source,sort_order FROM inventory_groups WHERE deleted=0 ORDER BY sort_order,name COLLATE NOCASE,id",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) rows += WarehouseNode(
                    cursor.getString(0), cursor.getString(1),
                    if (cursor.isNull(2)) null else cursor.getString(2),
                    cursor.getString(3), cursor.getString(4), cursor.getInt(5),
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
                operationMessage = "仓库树已更新。"
                failed = false
                refresh++
            } catch (error: Exception) {
                operationMessage = error.message ?: "仓库树操作失败。"
                failed = true
            } finally {
                busy = false
            }
        }
    }

    // Preserve tree order for parent selection: root branches first, then their
    // first-level children in sort_order order. Depth is expressed with indentation.
    val availableParents = groups.orderedWarehouseTree().filter { node ->
        groups.rootOf(node) in setOf("lcsc-component-library", "filament-warehouse-root", "misc-warehouse-root") &&
            groups.countDepth(node) in 0..1
    }

    SecondaryPageScaffold(title = "仓库树管理", onBack = onDismiss, navigationEnabled = !busy) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    editing = null
                    name = ""
                    parentId = "lcsc-component-library"
                    editorVisible = true
                }, enabled = !busy) { Text("添加分类") }
            }
            operationMessage?.let {
                Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
            }
            Spacer(Modifier.height(4.dp))
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val ordered = groups.visibleWarehouseTree(expandedNodeIds)
                items(ordered, key = { it.id }) { node ->
                    val depth = groups.countDepth(node)
                    val isRoot = node.id in setOf("lcsc-component-library", "filament-warehouse-root", "misc-warehouse-root")
                    Row(
                        Modifier.fillMaxWidth().padding(start = (depth * 18).dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Card(Modifier.weight(1f)) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val hasChildren = groups.any { it.parentId == node.id }
                                TextButton(
                                    onClick = {
                                        expandedNodeIds = if (node.id in expandedNodeIds) expandedNodeIds - node.id else expandedNodeIds + node.id
                                    },
                                    enabled = hasChildren,
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                ) { Text(if (!hasChildren) "·" else if (node.id in expandedNodeIds) "▾" else "▸") }
                                Text(node.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                TextButton(
                                    onClick = {
                                        val path = groups.pathOf(node).joinToString(" / ")
                                        onPrintLabel(node.id, path)
                                    },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                ) { Text("标签") }
                                if (!isRoot) {
                                    TextButton(
                                        onClick = { editActionsTarget = node },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                    ) { Text("编辑") }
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
            title = { Text(if (editing == null) "添加仓库分类" else "重命名分类") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("分类名称") }, singleLine = true)
                    if (editing == null) {
                        Box {
                            OutlinedButton(onClick = { parentMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(groups.firstOrNull { it.id == parentId }?.let { "添加到：${it.name}" } ?: "选择上级分类")
                            }
                            DropdownMenu(expanded = parentMenu, onDismissRequest = { parentMenu = false }) {
                                availableParents.forEach { parent ->
                                    DropdownMenuItem(
                                        text = { Text("${"　".repeat(groups.countDepth(parent))}${parent.name}") },
                                        onClick = { parentId = parent.id; parentMenu = false },
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !busy, onClick = {
                    val newName = name.trim()
                    val now = utcNow()
                    val existing = editing
                    if (existing != null) {
                        mutate { db ->
                            db.execSQL("UPDATE inventory_groups SET name=?,updated_at=? WHERE id=? AND deleted=0", arrayOf(newName, now, existing.id))
                            // Keep the old component editor's package selector labels in sync.
                            val parent = groups.firstOrNull { it.id == existing.parentId }
                            if (existing.type == "component") {
                                if (parent?.parentId == "lcsc-component-library") {
                                    db.execSQL(
                                        "UPDATE storage_locations SET name=(SELECT kind.name || ' / ' || package.name " +
                                            "FROM inventory_groups package JOIN inventory_groups kind ON kind.id=package.parent_id " +
                                            "WHERE package.id=storage_locations.id) " +
                                            "WHERE id IN (SELECT id FROM inventory_groups WHERE parent_id=? AND deleted=0)",
                                        arrayOf(existing.id),
                                    )
                                } else if (parent?.parentId != null) {
                                    db.execSQL("UPDATE storage_locations SET name=? WHERE id=?", arrayOf("${parent.name} / $newName", existing.id))
                                }
                            }
                            enqueueEntity(db, "inventory_group", existing.id, now)
                        }
                    } else {
                        val parent = groups.firstOrNull { it.id == parentId }
                        if (parent == null) {
                            operationMessage = "请选择有效的上级分类。"
                            failed = true
                        } else {
                            val type = if (parent.type == "component") "component" else "misc"
                            val newId = "warehouse-${randomId()}"
                            mutate { db ->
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
                }) { Text("保存") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { editorVisible = false }) { Text("取消") } },
        )
    }

    editActionsTarget?.let { node ->
        AlertDialog(
            onDismissRequest = { if (!busy) editActionsTarget = null },
            title = { Text("编辑分类") },
            text = { Text("${node.name}\n选择要执行的操作。") },
            confirmButton = {
                TextButton(onClick = {
                    editing = node
                    name = node.name
                    editorVisible = true
                    editActionsTarget = null
                }) { Text("重命名") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = !busy, onClick = {
                        deleteTarget = node
                        editActionsTarget = null
                    }) { Text("删除") }
                    TextButton(onClick = { editActionsTarget = null }) { Text("取消") }
                }
            },
        )
    }

    deleteTarget?.let { node ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text("删除分类") },
            text = { Text("确定删除“${node.name}”吗？分类下存在子分类或库存记录时不能删除。") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val now = utcNow()
                    mutate { db ->
                        val usage = db.rawQuery(
                            "SELECT (SELECT COUNT(*) FROM inventory_groups WHERE parent_id=? AND deleted=0) + " +
                                "(SELECT COUNT(*) FROM component_group_assignments WHERE group_id=? AND deleted=0) + " +
                                "(SELECT COUNT(*) FROM filament_inventory WHERE group_id=? AND deleted=0) + " +
                                "(SELECT COUNT(*) FROM misc_inventory WHERE group_id=? AND deleted=0)",
                            arrayOf(node.id, node.id, node.id, node.id),
                        ).use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
                        check(usage == 0) { "分类仍包含子分类或库存记录，请先调整库存归属。" }
                        db.execSQL("UPDATE inventory_groups SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, node.id))
                        db.execSQL("UPDATE storage_locations SET deleted=1,updated_at=? WHERE id=?", arrayOf(now, node.id))
                        enqueueEntity(db, "inventory_group", node.id, now)
                    }
                    deleteTarget = null
                }) { Text("删除") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { deleteTarget = null }) { Text("取消") } },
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

private fun List<WarehouseNode>.orderedWarehouseTree(): List<WarehouseNode> {
    val roots = listOf("lcsc-component-library", "filament-warehouse-root", "misc-warehouse-root")
    val result = mutableListOf<WarehouseNode>()
    fun visit(parentId: String) {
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
