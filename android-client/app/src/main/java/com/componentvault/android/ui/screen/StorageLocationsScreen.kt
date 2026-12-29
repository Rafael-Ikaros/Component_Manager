package com.componentvault.android.ui.screen

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.model.OperationResult
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.model.StorageLocationSaveIntent

@Composable
internal fun StorageLocationsScreen(
    locations: List<StorageLocationRecord>,
    onDismiss: () -> Unit,
    onSave: (String, String, StorageLocationSaveIntent, (OperationResult) -> Unit) -> Unit,
    onDelete: (String, (OperationResult) -> Unit) -> Unit,
    onPrintLabel: (StorageLocationRecord) -> Unit = {},
    tabs: @Composable (Boolean) -> Unit = {},
) {
    val byId = remember(locations) { locations.associateBy { it.id } }
    WarehouseLocationsScreen(
        locations = remember(locations) { locations.map { WarehouseLocationRow(it.id, it.name, it.id) } },
        onDismiss = onDismiss,
        onSave = onSave,
        onDelete = onDelete,
        onPrintLabel = { id -> byId[id]?.let(onPrintLabel) },
        tabs = tabs,
        allowCreate = true,
        emptyTitle = R.string.locations_empty_title,
    )
}

internal data class WarehouseLocationRow(
    val id: String,
    val name: String,
    val supporting: String?,
    val fromMigration: Boolean = false,
    val parentId: String? = null,
    val hasStock: Boolean = true,
)

@Composable
internal fun WarehouseLocationsScreen(
    locations: List<WarehouseLocationRow>?,
    onDismiss: () -> Unit,
    onSave: (String, String, StorageLocationSaveIntent, (OperationResult) -> Unit) -> Unit,
    onDelete: (String, (OperationResult) -> Unit) -> Unit,
    onPrintLabel: (String) -> Unit,
    tabs: @Composable (Boolean) -> Unit,
    allowCreate: Boolean = false,
    groupByParent: Boolean = false,
    allParents: List<Pair<String, String>> = emptyList(),
    emptyTitle: Int,
    onAddLocation: (() -> Unit)? = null,
    headerActions: @Composable (Boolean) -> Unit = {},
) {
    var editor by remember { mutableStateOf<LocationEditor?>(null) }
    var deleteTarget by remember { mutableStateOf<WarehouseLocationRow?>(null) }
    var operationMessage by remember { mutableStateOf("") }
    var operationFailed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var revealedId by remember { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var expandedParents by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val listState = rememberLazyListState()
    val matchingLocations = remember(locations, search) {
        val query = search.trim()
        locations.orEmpty().filter {
            it.name.contains(query, ignoreCase = true) || it.id.contains(query, ignoreCase = true) ||
                it.supporting?.contains(query, ignoreCase = true) == true
        }
    }
    val locationsByParent = if (groupByParent) matchingLocations.groupBy { requireNotNull(it.parentId) } else emptyMap()
    val visibleParents = if (allParents.isEmpty()) {
        locationsByParent.map { (id, children) -> id to children.first().supporting.orEmpty() }
    } else {
        allParents.filter { (id, name) -> id in locationsByParent || name.contains(search.trim(), ignoreCase = true) }
    }
    val stockedParentIds = locations.orEmpty().filter { it.hasStock }.mapNotNull { it.parentId }.toSet()
    val value = editor
    if (value != null) {
        LocationEditorPage(
            initial = value,
            busy = busy,
            onDismiss = { if (!busy) editor = null },
            onSave = { code, name, setError ->
                busy = true
                val intent = if (value.isEditing) StorageLocationSaveIntent.Edit else StorageLocationSaveIntent.Create
                onSave(code, name, intent) { result ->
                    busy = false
                    if (result.isSuccess) {
                        editor = null
                        operationMessage = result.message
                        operationFailed = false
                    } else {
                        setError(result.message)
                    }
                }
            },
        )
    } else {
        SettingsRouteScaffold(
            title = stringResource(R.string.locations_title),
            caption = locations?.let { stringResource(R.string.v2_locations_count, it.size) },
            onBack = onDismiss,
            navigationEnabled = !busy,
            headerTopPadding = 8.dp,
            belowHeader = { tabs(!busy) },
            headerActions = { headerActions(!busy) },
        ) { padding ->
            val showAdd = allowCreate || onAddLocation != null
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!locations.isNullOrEmpty() || allParents.isNotEmpty()) {
                        SettingsTextField(
                            value = search,
                            onValueChange = {
                                search = it
                                revealedId = null
                                listState.requestScrollToItem(0)
                            },
                            label = { Text(stringResource(R.string.v2_locations_search)) },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.testTag("locations_search"),
                            trailingIcon = if (search.isNotEmpty()) {
                                {
                                    IconButton(onClick = {
                                        search = ""
                                        revealedId = null
                                        listState.requestScrollToItem(0)
                                    }, enabled = !busy) {
                                        Icon(painterResource(R.drawable.v2_x), stringResource(R.string.v2_locations_clear_search),
                                            modifier = Modifier.size(18.dp))
                                    }
                                }
                            } else null,
                        )
                    }
                    if (operationMessage.isNotBlank()) {
                        Text(
                            operationMessage,
                            color = if (operationFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("locations_operation_message")
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    val locationContent: @Composable (WarehouseLocationRow) -> Unit = { location ->
                        WarehouseLocationCard(
                            location = if (groupByParent) location.copy(supporting = null) else location,
                            enabled = !busy,
                            revealed = revealedId == location.id,
                            onReveal = { open ->
                                if (open) revealedId = location.id
                                else if (revealedId == location.id) revealedId = null
                            },
                            onEdit = {
                                revealedId = null
                                operationMessage = ""
                                editor = LocationEditor(location.id, location.name, isEditing = true)
                            },
                            onPrint = { onPrintLabel(location.id) },
                            onDelete = {
                                revealedId = null
                                deleteTarget = location
                            },
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth().testTag("locations_list"),
                        state = listState,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = if (showAdd) 88.dp else 20.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (locations != null && matchingLocations.isEmpty() && visibleParents.isEmpty()) {
                            item {
                                Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        stringResource(
                                            if (locations.isNotEmpty() || allParents.isNotEmpty()) {
                                                R.string.v2_locations_no_matches
                                            } else emptyTitle,
                                        ),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    if (allowCreate && locations.isEmpty()) {
                                        Text(stringResource(R.string.locations_empty_description),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        if (groupByParent) {
                            visibleParents.forEach { (parentId, parentName) ->
                                val children = locationsByParent[parentId].orEmpty()
                                val searching = search.isNotBlank()
                                val expanded = searching || parentId in expandedParents
                                item(key = "parent_$parentId") {
                                    WarehouseLocationParent(
                                        name = parentName,
                                        expanded = expanded,
                                        hasChildren = children.isNotEmpty(),
                                        enabled = !busy && !searching && children.isNotEmpty(),
                                        hasStock = parentId in stockedParentIds,
                                        onToggle = {
                                            revealedId = null
                                            expandedParents = if (expanded) expandedParents - parentId else expandedParents + parentId
                                        },
                                    )
                                }
                                if (expanded) {
                                    items(children, key = { it.id }) { location ->
                                        Box(Modifier.padding(start = 12.dp)) { locationContent(location) }
                                    }
                                }
                            }
                        } else {
                            items(matchingLocations, key = { it.id }) { location -> locationContent(location) }
                        }
                    }
                }
                if (showAdd && !busy) {
                    val colors = MaterialTheme.colorScheme
                    ExtendedFloatingActionButton(
                        onClick = {
                            operationMessage = ""
                            if (allowCreate) editor = LocationEditor() else onAddLocation?.invoke()
                        },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("locations_add"),
                        icon = { Icon(painterResource(R.drawable.v2_plus), contentDescription = null) },
                        text = { Text(stringResource(R.string.locations_add)) },
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    )
                }
            }
        }
    }

    deleteTarget?.let { location ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text(stringResource(R.string.locations_delete_title)) },
            text = { Text(stringResource(R.string.locations_delete_description, location.name, location.id)) },
            confirmButton = {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        onDelete(location.id) { result ->
                            busy = false
                            deleteTarget = null
                            operationMessage = result.message
                            operationFailed = !result.isSuccess
                        }
                    },
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun WarehouseLocationParent(
    name: String,
    expanded: Boolean,
    hasChildren: Boolean,
    enabled: Boolean,
    hasStock: Boolean,
    onToggle: () -> Unit,
) {
    val expandLabel = stringResource(if (expanded) R.string.warehouse_tree_collapse else R.string.warehouse_tree_expand)
    val emptyLabel = stringResource(R.string.warehouse_location_no_stock)
    val colors = MaterialTheme.colorScheme
    val foreground = if (hasStock) colors.onSurface else colors.onSurfaceVariant
    VaultCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = expandLabel, onClick = onToggle)
                .semantics { if (!hasStock) stateDescription = emptyLabel }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(18.dp)) {
                if (hasChildren) {
                    Icon(
                        painterResource(if (expanded) R.drawable.v2_chevron_down else R.drawable.v2_chevron_right),
                        contentDescription = null,
                        tint = foreground,
                    )
                }
            }
            Text(name, style = MaterialTheme.typography.titleSmall, color = foreground)
        }
    }
}

@Composable
private fun WarehouseLocationCard(
    location: WarehouseLocationRow,
    enabled: Boolean,
    revealed: Boolean,
    onReveal: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onPrint: () -> Unit,
    onDelete: () -> Unit,
) {
    val actionWidth = 88.dp
    val revealWidth = with(LocalDensity.current) { actionWidth.toPx() }
    val animation = remember { Animatable(0f) }
    var draggingOffset by remember { mutableStateOf<Float?>(null) }
    var settling by remember { mutableStateOf(false) }
    val offset = draggingOffset ?: animation.value
    val updateReveal by rememberUpdatedState(onReveal)
    LaunchedEffect(revealed, settling, revealWidth) {
        if (settling) {
            draggingOffset?.let { animation.snapTo(it) }
            draggingOffset = null
            settling = false
        } else {
            animation.animateTo(if (revealed) -revealWidth else 0f)
        }
    }
    val cornerRadius = 14.dp
    val shape = RoundedCornerShape(cornerRadius)
    val colors = MaterialTheme.colorScheme
    val foreground = if (location.hasStock) colors.onSurface else colors.onSurfaceVariant
    val emptyLabel = stringResource(R.string.warehouse_location_no_stock)
    val deleteLabel = stringResource(R.string.action_delete)
    val label = rememberFeatureText().get(R.string.feature_label_418)

    Box(
        Modifier.fillMaxWidth().clip(shape)
            .pointerInput(enabled, revealed, revealWidth) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { draggingOffset = animation.value },
                    onDragEnd = {
                        val open = (draggingOffset ?: 0f) < -revealWidth / 2
                        updateReveal(open)
                        settling = true
                    },
                    onDragCancel = { settling = true },
                ) { change, delta ->
                    change.consume()
                    draggingOffset = ((draggingOffset ?: 0f) + delta).coerceIn(-revealWidth, 0f)
                }
            },
    ) {
        if (offset.roundToInt() < 0) {
            SwipeActionPane(width = actionWidth, seamDepth = cornerRadius, seamColor = colors.errorContainer) {
                SwipeActionButton(
                    label = R.string.action_delete,
                    icon = R.drawable.v2_trash2,
                    containerColor = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                    enabled = enabled && revealed,
                    onClick = onDelete,
                    modifier = Modifier.width(actionWidth).testTag("locations_delete_${location.id}"),
                )
            }
        }
        VaultCard(Modifier.fillMaxWidth().absoluteOffset { IntOffset(offset.roundToInt(), 0) }, shape = shape) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 56.dp).testTag("locations_edit_${location.id}")
                        .clickable(enabled = enabled, onClick = onEdit)
                        .semantics {
                            if (!location.hasStock) stateDescription = emptyLabel
                            if (enabled) customActions = listOf(CustomAccessibilityAction(deleteLabel) { onDelete(); true })
                        }.padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(location.name, style = MaterialTheme.typography.bodyLarge, color = foreground)
                        location.supporting?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        if (location.fromMigration) Text(
                            stringResource(R.string.stock_migration_location_origin),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(painterResource(R.drawable.v2_chevron_right), null, Modifier.size(16.dp), tint = foreground)
                }
                TextButton(
                    onClick = onPrint,
                    enabled = enabled,
                    modifier = Modifier.testTag("locations_print_${location.id}"),
                    colors = ButtonDefaults.textButtonColors(contentColor = if (location.hasStock) colors.primary else foreground),
                ) {
                    Text(label)
                }
            }
        }
    }
}

internal data class LocationEditor(
    val code: String = "",
    val name: String = "",
    val isEditing: Boolean = false,
)

@Composable
private fun LocationEditorPage(
    initial: LocationEditor,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, (String) -> Unit) -> Unit,
) {
    var code by remember(initial) { mutableStateOf(initial.code) }
    var name by remember(initial) { mutableStateOf(initial.name) }
    var error by remember(initial) { mutableStateOf("") }
    val codeInvalid = code.isBlank() || code.length > 120
    val nameInvalid = name.isBlank() || name.length > 200

    SettingsRouteScaffold(
        title = stringResource(if (initial.isEditing) R.string.locations_edit_title else R.string.locations_create_title),
        caption = if (initial.isEditing) stringResource(R.string.locations_code_immutable_hint) else null,
        navigationEnabled = !busy,
        onBack = onDismiss,
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (initial.isEditing) {
                Row(Modifier.fillMaxWidth().padding(vertical = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.locations_code_label), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(code, Modifier.testTag("locations_code"))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            } else {
                SettingsTextField(
                    value = code,
                    onValueChange = { code = it.trim(); error = "" },
                    label = { Text(stringResource(R.string.locations_code_label)) },
                    isError = codeInvalid && code.isNotEmpty(),
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("locations_code"),
                )
            }
            SettingsTextField(
                value = name,
                onValueChange = { name = it; error = "" },
                label = { Text(stringResource(R.string.locations_name_label)) },
                isError = nameInvalid && name.isNotEmpty(),
                enabled = !busy,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("locations_name"),
            )
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("locations_editor_error"))
            }
            if (busy) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text(stringResource(R.string.locations_saving))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                TextButton(
                    enabled = !busy, onClick = onDismiss,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.action_cancel)) }
                Button(
                    enabled = !busy && !codeInvalid && !nameInvalid,
                    onClick = { onSave(code.trim(), name.trim()) { error = it } },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp),
                ) { Text(stringResource(R.string.action_save)) }
            }
        }
    }
}
