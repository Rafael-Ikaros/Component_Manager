package com.componentvault.android.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.componentvault.android.R
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.InventoryListItemUiState
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.ui.theme.LocalVaultWarning

/** The caller retains selection and swipe action handling. */
@Composable
internal fun InventoryTabletListRowContent(
    item: InventoryListItemUiState,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    selectionMode: Boolean,
    storageLocations: List<StorageLocationRecord>,
    actions: List<VaultMenuAction> = emptyList(),
    showOverflow: Boolean = true,
) {
    InventoryFlatListRowContent(item, selected, modifier, onClick, selectionMode,
        storageLocations, actions, compact = true, showOverflow = showOverflow)
}

@Composable
internal fun InventoryDetailIdentity(component: ComponentRecord, onEditPhoto: (() -> Unit)? = null) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    var photoStatus by remember(component.id) { mutableStateOf(ProductThumbnailStatus.Loading) }
    val thumbnail: @Composable () -> Unit = {
        ProductThumbnail(
            sku = component.sku,
            imageUrl = component.productImageUrl,
            description = component.description,
            imageSize = 94.dp,
            imageHeight = 96.dp,
            compactPlaceholder = true,
            cornerRadius = 17.dp,
            crop = true,
            placeholderIconSize = 29.dp,
            placeholderGap = 7.dp,
            onStatusChanged = { photoStatus = it },
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 19.dp)
        .testTag("inventory_detail_identity")) {
        if (maxWidth < 280.dp || largeText) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                thumbnail()
                InventoryDetailIdentityText(component, photoStatus, onEditPhoto)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                thumbnail()
                Column(Modifier.weight(1f)) { InventoryDetailIdentityText(component, photoStatus, onEditPhoto) }
            }
        }
    }
}

@Composable
private fun InventoryDetailIdentityText(
    component: ComponentRecord,
    photoStatus: ProductThumbnailStatus,
    onEditPhoto: (() -> Unit)?,
) {
    val identity = remember(component.description) { com.componentvault.android.model.parseImportDescription(component.description) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val caption = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(component.name, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp),
            fontWeight = FontWeight.Medium)
        identity.model?.takeIf { it.isNotBlank() && !component.name.contains(it, ignoreCase = true) }?.let { model ->
            Text(model, style = caption, color = muted)
        }
        val specification = listOf(localizedCategoryLabel(component.category), component.packageName)
            .filter(String::isNotBlank).joinToString(" / ")
        Text(listOf(component.sku, specification).filter(String::isNotBlank).joinToString(" · "),
            style = caption, color = muted)
        identity.brand?.takeIf { it.isNotBlank() && !component.name.contains(it, ignoreCase = true) }?.let {
            Text(it, style = caption, color = muted)
        }
        Text(stringResource(when (photoStatus) {
            ProductThumbnailStatus.Loading -> R.string.v2_photo_loading
            ProductThumbnailStatus.Available -> R.string.v2_photo_available
            ProductThumbnailStatus.Pending -> R.string.inventory_photo_pending_sync
            ProductThumbnailStatus.Missing -> R.string.v2_photo_missing
        }), style = caption, color = muted)
        if (onEditPhoto != null) {
            TextButton(onClick = onEditPhoto, modifier = Modifier.heightIn(min = 48.dp)
                .testTag("inventory_detail_photo"),
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp)) {
                Text(stringResource(R.string.v2_photo_edit), fontSize = 13.sp)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InventoryTabletDetailSummary(
    component: ComponentRecord,
    onEditComponent: (String) -> Unit,
    onGenerateLabel: (ComponentRecord) -> Unit,
    onRecordMovement: (String) -> Unit,
    onDetailAction: ((String, InventoryDetailAction) -> Unit)? = null,
    showMovementShortcut: Boolean = true,
    stockLocations: @Composable () -> Unit,
) {
    val strings = vaultStrings()
    val warning = LocalVaultWarning.current
    val largeText = LocalDensity.current.fontScale >= 1.5f
    var expanded by remember(component.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 3.dp), verticalAlignment = Alignment.Bottom) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(component.quantity.toString(), style = MaterialTheme.typography.displaySmall.copy(fontSize = 44.sp, lineHeight = 48.sp),
                    fontWeight = FontWeight.Medium, modifier = Modifier.testTag("inventory_detail_quantity"))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.inventory_usage_remaining), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(strings.inventory.componentMinStock(component.minStock),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (component.isLowStock) Surface(color = warning.container, shape = MaterialTheme.shapes.extraSmall) {
                            Text(if (component.quantity == 0) stringResource(R.string.inventory_zero_stock) else strings.common.statusLowStock,
                                color = warning.foreground, style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                        }
                    }
                }
            }
            if (showMovementShortcut && onDetailAction != null) Box {
                IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp)
                    .testTag("inventory_detail_more")) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.inventory_ui_more_actions))
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuItem(text = { Text(strings.common.actionRecordMovement) },
                        onClick = { expanded = false; onRecordMovement(component.id) })
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("inventory_detail_stock_actions")) {
            val availableWidth = maxWidth
            if (onDetailAction == null) {
                Button(onClick = { onRecordMovement(component.id) }, Modifier.heightIn(min = 48.dp)) {
                    Text(strings.common.actionRecordMovement)
                }
            } else if (!largeText && availableWidth >= 260.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InventoryDetailAction.entries.forEach { action ->
                        InventoryDetailStockButton(action, Modifier.weight(1f), action != InventoryDetailAction.Outbound || component.quantity > 0) { onDetailAction(component.id, action) }
                    }
                }
            } else {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InventoryDetailAction.entries.forEach { action ->
                        InventoryDetailStockButton(action, Modifier.widthIn(max = availableWidth), action != InventoryDetailAction.Outbound || component.quantity > 0) { onDetailAction(component.id, action) }
                    }
                }
            }
        }
        stockLocations()
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column {
                InventoryDetailActionRow(stringResource(R.string.v2_edit_action), stringResource(R.string.inventory_edit_supporting),
                    R.drawable.v2_pencil, Modifier.testTag("inventory_detail_edit")) { onEditComponent(component.id) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                InventoryDetailActionRow(stringResource(R.string.v2_label_action), stringResource(R.string.inventory_label_supporting),
                    R.drawable.v2_tag, Modifier.testTag("inventory_detail_label")) { onGenerateLabel(component) }
            }
        }
    }
}

@Composable
private fun InventoryDetailStockButton(action: InventoryDetailAction, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val (label, icon, tag) = when (action) {
        InventoryDetailAction.Inbound -> Triple(R.string.inventory_quick_inbound, R.drawable.v2_plus, "inbound")
        InventoryDetailAction.Outbound -> Triple(R.string.inventory_quick_outbound, R.drawable.v2_minus, "outbound")
        InventoryDetailAction.Transfer -> Triple(R.string.inventory_transfer_short, R.drawable.v2_arrow_left_right, "transfer")
    }
    val content: @Composable RowScope.() -> Unit = {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(17.dp))
        Text(stringResource(label), Modifier.padding(start = 8.dp), fontSize = 13.sp)
    }
    val buttonModifier = modifier.heightIn(min = 48.dp).testTag("inventory_detail_$tag")
    val padding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
    val shape = RoundedCornerShape(15.dp)
    if (action == InventoryDetailAction.Inbound) {
        Button(onClick = onClick, modifier = buttonModifier, shape = shape, contentPadding = padding, content = content)
    } else {
        FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            modifier = buttonModifier,
            shape = shape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            contentPadding = padding,
            content = content,
        )
    }
}

@Composable
private fun InventoryDetailActionRow(
    title: String,
    supporting: String,
    icon: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 77.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.v2_chevron_right), contentDescription = null, modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Detail sections sit on the page, not a stack of nested cards. */
@Composable
internal fun InventoryDetailSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, lineHeight = 24.sp), fontWeight = FontWeight.Medium)
        content()
    }
}

/** Short fields share a row even on phones; large fonts and long text get full width. */
@Composable
internal fun InventoryDetailFieldGrid(fields: List<Pair<String, String>>) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("inventory_detail_field_grid")) {
        val twoColumns = maxWidth >= 260.dp && !largeText
        val rows = remember(fields, twoColumns) {
            buildList<List<Pair<String, String>>> {
                val pending = mutableListOf<Pair<String, String>>()
                fields.forEach { field ->
                    if (!twoColumns || field.second.length > 64 || '\n' in field.second) {
                        if (pending.isNotEmpty()) { add(pending.toList()); pending.clear() }
                        add(listOf(field))
                    } else {
                        pending += field
                        if (pending.size == 2) { add(pending.toList()); pending.clear() }
                    }
                }
                if (pending.isNotEmpty()) add(pending.toList())
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    row.forEach { (label, value) ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(label, fontSize = 12.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value.ifBlank { vaultStrings().common.labelNotConfigured },
                                fontSize = 15.sp, lineHeight = 22.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    if (twoColumns && row.size == 1 && row[0].second.length <= 64 && '\n' !in row[0].second) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
