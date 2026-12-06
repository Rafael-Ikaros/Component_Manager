package com.componentvault.android.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.componentvault.android.R
import com.componentvault.android.data.PublicProductImageStore
import com.componentvault.android.data.InventoryImageStore
import com.componentvault.android.model.InventoryListItemUiState
import com.componentvault.android.model.InventorySortOption
import com.componentvault.android.model.StockMovementRecord
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.ui.theme.LocalVaultWarning
import androidx.compose.animation.core.animate
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun displayLocationName(
    locationId: String,
    storageLocations: List<StorageLocationRecord>,
    emptyLabel: String,
): String = when {
    locationId.isBlank() -> emptyLabel
    else -> storageLocations.firstOrNull { it.id == locationId }?.name?.takeIf { it.isNotBlank() }
        ?.substringAfterLast(" / ") ?: locationId
}

/** The compact-phone inventory action matches the full-width button in the component inventory dock. */
@Composable
internal fun inventoryContentEdge(): Dp = if (LocalConfiguration.current.screenWidthDp <= 340) 15.dp else 18.dp

@Composable
internal fun InventoryAddImportDockButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth()
            .padding(horizontal = inventoryContentEdge(), vertical = 8.dp)
            .heightIn(min = 48.dp)
            .testTag("inventory_add_import_dock_button"),
        shape = RoundedCornerShape(15.dp),
    ) {
        Icon(painterResource(R.drawable.v2_plus), contentDescription = null, modifier = Modifier.size(17.dp))
        Text(stringResource(R.string.shell_add_import), Modifier.padding(start = 6.dp))
    }
}

/** Extended action used when the adaptive navigation layout has no compact bottom dock. */
@Composable
internal fun InventoryAddImportFloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    ExtendedFloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        text = { Text(stringResource(R.string.shell_add_import)) },
        icon = { Icon(painterResource(R.drawable.v2_plus), contentDescription = null) },
        containerColor = colors.primary,
        contentColor = colors.onPrimary,
    )
}

@Composable
internal fun StatusBanner(
    message: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    if (message.isBlank()) {
        return
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = contentColor,
        )
    }
}

@Composable
internal fun SectionPane(
    title: String?,
    supporting: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!title.isNullOrBlank() || !supporting.isNullOrBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!title.isNullOrBlank()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!supporting.isNullOrBlank()) {
                    Text(
                        text = supporting,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                }
            }
            content()
        }
    }
}

@Composable
internal fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun EmptyPane(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ValueBlock(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}

private val InventoryCardShape = RoundedCornerShape(15.dp)

@Composable
internal fun InventoryListRow(
    item: InventoryListItemUiState,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    selectionMode: Boolean = false,
    onInbound: (() -> Unit)? = null,
    onOutbound: (() -> Unit)? = null,
    onTransfer: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    storageLocations: List<StorageLocationRecord> = emptyList(),
    compact: Boolean = false,
    onEdit: (() -> Unit)? = null,
    onLabel: (() -> Unit)? = null,
) {
    val actions = if (selectionMode) emptyList() else listOfNotNull(
        onInbound?.let { VaultMenuAction(R.string.inventory_quick_inbound, R.string.v2_inbound_hint, R.drawable.v2_plus, it) },
        onOutbound?.let { VaultMenuAction(R.string.inventory_quick_outbound, R.string.v2_outbound_hint, R.drawable.v2_minus, it) },
        onTransfer?.let { VaultMenuAction(R.string.inventory_quick_transfer, R.string.v2_transfer_hint, R.drawable.v2_arrow_left_right, it) },
        onEdit?.let { VaultMenuAction(R.string.v2_edit_action, R.string.inventory_edit_supporting, R.drawable.v2_pencil, it) },
        onLabel?.let { VaultMenuAction(R.string.v2_label_action, R.string.inventory_label_supporting, R.drawable.v2_tag, it) },
        onDelete?.let { VaultMenuAction(R.string.action_delete, R.string.v2_delete_hint, R.drawable.v2_trash2, it) },
    )
    if (actions.isNotEmpty()) {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val buttonWidth = ((maxWidth - 96.dp) / 4).coerceIn(48.dp, 56.dp)
            val revealWidth = buttonWidth * 4
            val revealPx = with(LocalDensity.current) { revealWidth.toPx() }
            var offsetPx by remember(item.id) { mutableFloatStateOf(0f) }
            val scope = rememberCoroutineScope()
            var settleJob by remember { mutableStateOf<Job?>(null) }
            val dragState = rememberDraggableState { delta ->
                offsetPx = (offsetPx + delta).coerceIn(-revealPx, 0f)
            }
            fun close() {
                settleJob?.cancel()
                offsetPx = 0f
            }
            val shape = if (compact) RectangleShape else InventoryCardShape
            Box(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.background)) {
                if (offsetPx < 0f) Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                    Row(
                    modifier = Modifier.width(revealWidth).fillMaxHeight()
                        .testTag("inventory_quick_actions"),
                ) {
                    val colors = MaterialTheme.colorScheme
                    listOf(
                        Triple(R.string.inventory_quick_inbound, Icons.Outlined.Add, onInbound) to
                            Pair(colors.primaryContainer, colors.onPrimaryContainer),
                        Triple(R.string.inventory_quick_outbound, Icons.Outlined.Remove, onOutbound) to
                            Pair(colors.secondaryContainer, colors.onSecondaryContainer),
                        Triple(R.string.inventory_quick_transfer, Icons.Outlined.SwapHoriz, onTransfer) to
                            Pair(colors.tertiaryContainer, colors.onTertiaryContainer),
                        Triple(R.string.action_delete, Icons.Outlined.Delete, onDelete) to
                            Pair(colors.errorContainer, colors.onErrorContainer),
                    ).forEachIndexed { index, (action, palette) ->
                        val (label, icon, callback) = action
                        Box(
                            modifier = Modifier.width(buttonWidth).fillMaxHeight()
                                .background(palette.first)
                                .clickable(enabled = callback != null, role = Role.Button) {
                                    close()
                                    callback?.invoke()
                                }
                                .testTag(listOf("inventory_quick_inbound", "inventory_quick_outbound",
                                    "inventory_quick_transfer", "inventory_quick_delete")[index]),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(icon, contentDescription = null, tint = palette.second)
                                Text(stringResource(label), color = palette.second,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                }
                InventoryListRowContent(item, selected,
                    Modifier.offset { IntOffset(offsetPx.roundToInt(), 0) }
                        .draggable(
                            state = dragState,
                            orientation = Orientation.Horizontal,
                            onDragStarted = { settleJob?.cancel() },
                            onDragStopped = {
                                val target = if (offsetPx <= -revealPx / 2) -revealPx else 0f
                                settleJob = scope.launch {
                                    animate(offsetPx, target) { value, _ -> offsetPx = value }
                                }
                            },
                        ).testTag("inventory_reveal_card"),
                    onClick = {
                        if (offsetPx < 0f) {
                            settleJob?.cancel()
                            settleJob = scope.launch { animate(offsetPx, 0f) { value, _ -> offsetPx = value } }
                        } else onClick()
                    }, selectionMode, storageLocations, compact, actions, showOverflow = offsetPx >= 0f)
            }
        }
    } else {
        InventoryListRowContent(item, selected, modifier, onClick, selectionMode, storageLocations, compact, actions)
    }
}
@Composable
private fun InventoryListRowContent(
    item: InventoryListItemUiState,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    selectionMode: Boolean,
    storageLocations: List<StorageLocationRecord>,
    compact: Boolean,
    actions: List<VaultMenuAction>,
    showOverflow: Boolean = true,
) {
    if (compact) {
        InventoryTabletListRowContent(item, selected, modifier, onClick, selectionMode, storageLocations, actions, showOverflow)
    } else {
        InventoryFlatListRowContent(item, selected, modifier, onClick, selectionMode, storageLocations, actions, showOverflow = showOverflow)
    }
}

/** Shares inventory identity, stock and actions between cards and the compact list. */
@Composable
internal fun InventoryFlatListRowContent(
    item: InventoryListItemUiState,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    selectionMode: Boolean,
    storageLocations: List<StorageLocationRecord>,
    actions: List<VaultMenuAction> = emptyList(),
    compact: Boolean = false,
    showOverflow: Boolean = true,
) {
    val strings = vaultStrings()
    val warning = LocalVaultWarning.current
    val colors = MaterialTheme.colorScheme
    val cardSelected = !compact && selected && selectionMode
    val narrow = !compact && LocalConfiguration.current.screenWidthDp <= 340
    val rowCaption = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val thumbWidth = if (narrow) 34.dp else 42.dp
    var menuExpanded by remember(item.id) { mutableStateOf(false) }
    val quantityDescription = stringResource(R.string.inventory_usage_remaining) + ": " + item.quantity
    val locationName = displayLocationName(item.inStockLocationIds.firstOrNull() ?: item.location,
        storageLocations, strings.common.labelNotConfigured)
    val extraLocations = (item.inStockLocationIds.size - 1).coerceAtLeast(0)
    val locationSuffix = if (extraLocations > 0) " +$extraLocations" else ""
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("inventory_row_${item.id}")
            .selectable(selected = selected, role = if (selectionMode) Role.Checkbox else Role.Button, onClick = onClick),
        shape = if (compact) RectangleShape else InventoryCardShape,
        border = if (compact) null else BorderStroke(
            width = 1.dp,
            color = if (cardSelected) lerp(colors.outlineVariant, colors.primary, 0.55f) else colors.outlineVariant,
        ),
        color = when {
            cardSelected -> lerp(colors.surface, colors.primaryContainer, 0.6f)
            !compact -> colors.surface
            selected && selectionMode -> colors.surfaceContainer
            selected -> colors.primaryContainer
            else -> colors.background
        },
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = if (compact) 80.dp else 92.dp)
                    .padding(start = if (compact) 0.dp else if (narrow) 7.dp else 9.dp)
                    .padding(vertical = 8.dp)
                    .then(if (compact) Modifier.testTag("inventory_tablet_row") else Modifier),
                horizontalArrangement = Arrangement.spacedBy(if (compact || narrow) 8.dp else 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProductThumbnail(sku = item.sku, imageUrl = item.productImageUrl,
                    description = item.description, imageSize = thumbWidth,
                    imageHeight = if (narrow) 44.dp else 49.dp, compactPlaceholder = true,
                    cornerRadius = if (narrow) 9.dp else 11.dp, crop = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall.copy(fontSize = if (narrow) 14.sp else 15.sp, lineHeight = 19.sp),
                        fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(item.sku, style = rowCaption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val specification = listOfNotNull(
                        localizedCategoryLabel(item.category).takeIf { it.isNotBlank() },
                        item.packageName.takeIf { it.isNotBlank() },
                        item.specificationSummary?.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    if (specification.isNotEmpty()) {
                        Text(specification, style = rowCaption, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(
                        Modifier.fillMaxWidth().testTag("inventory_row_location_${item.id}")
                            .semantics(mergeDescendants = true) { contentDescription = locationName + locationSuffix },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(locationName, modifier = Modifier.weight(1f, fill = false),
                            style = rowCaption, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (locationSuffix.isNotEmpty()) Text(locationSuffix, style = rowCaption,
                            color = colors.onSurfaceVariant)
                    }
                }
                Column(Modifier.widthIn(min = if (narrow) 53.dp else 60.dp, max = if (narrow) 64.dp else 78.dp), horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.inventory_usage_remaining), style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    Text(item.quantity.toString(), style = MaterialTheme.typography.headlineSmall.copy(fontSize = if (narrow) 21.sp else 23.sp, lineHeight = 27.sp),
                        color = if (!compact && !item.isLowStock) colors.primary else colors.onSurface,
                        fontWeight = if (compact) FontWeight.Medium else FontWeight.SemiBold,
                        modifier = Modifier.testTag("inventory_row_quantity_${item.id}")
                            .semantics { contentDescription = quantityDescription })
                    Text(strings.inventory.componentMinStock(item.minStock),
                        style = rowCaption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (item.isLowStock) Surface(color = warning.container, shape = RoundedCornerShape(6.dp)) {
                        Text(if (item.quantity == 0) stringResource(R.string.inventory_zero_stock) else strings.common.statusLowStock,
                            color = warning.foreground, style = rowCaption.copy(lineHeight = 16.sp),
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                    }
                    if (item.issuedQuantity > 0) {
                        Text(stringResource(R.string.inventory_usage_issued_value, item.issuedQuantity),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
                // Overflow owns its own touch target, never a second row under the quantity.
                if (selectionMode) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Checkbox(checked = selected, onCheckedChange = null)
                    }
                } else if (actions.isNotEmpty() && !showOverflow) {
                    Box(Modifier.size(48.dp))
                } else if (actions.isNotEmpty()) Box {
                    IconButton(onClick = { menuExpanded = true },
                        modifier = Modifier.size(48.dp).testTag("inventory_row_more_${item.id}")) {
                        Icon(painterResource(R.drawable.v2_ellipsis_vertical),
                            contentDescription = stringResource(R.string.inventory_ui_more_actions) + " · " + item.sku,
                            modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (menuExpanded) {
                        androidx.compose.ui.window.Dialog(
                            onDismissRequest = { menuExpanded = false },
                            properties = androidx.compose.ui.window.DialogProperties(
                                usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                            ),
                        ) {
                            VaultMenuPage(
                                title = stringResource(R.string.v2_component_actions),
                                intro = "${item.name} · ${item.sku}",
                                actions = actions.map { action ->
                                    action.copy(invoke = { menuExpanded = false; action.invoke() })
                                },
                                onBack = { menuExpanded = false },
                            )
                        }
                    }
                }
            }
            if (compact) HorizontalDivider(color = colors.outlineVariant)
        }
    }
}

internal enum class ProductThumbnailStatus { Loading, Available, Pending, Missing }

@Composable
internal fun ProductThumbnail(
    sku: String,
    imageUrl: String?,
    description: String = "",
    modifier: Modifier = Modifier,
    imageSize: Dp = 60.dp,
    compactPlaceholder: Boolean = false,
    cornerRadius: Dp = 10.dp,
    imageHeight: Dp = imageSize,
    crop: Boolean = false,
    placeholderIconSize: Dp = 19.dp,
    placeholderGap: Dp = 2.dp,
    onStatusChanged: ((ProductThumbnailStatus) -> Unit)? = null,
) {
    val context = LocalContext.current
    val imageStore = remember(context) { PublicProductImageStore.get(context) }
    val localStore = remember(context) { InventoryImageStore(context) }
    var bitmap by remember(sku, imageUrl, description) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var loading by remember(sku, imageUrl, description) { mutableStateOf(true) }
    val photoRevision by InventoryImageStore.revision.collectAsState()
    LaunchedEffect(sku, imageUrl, description, photoRevision) {
        loading = true
        bitmap = runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                localStore.resolve(description)?.let { bytes ->
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) sample *= 2
                    android.graphics.BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size,
                        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }
            } ?: if (localStore.key(description) == null) imageStore.load(sku, imageUrl) else null
        }.getOrNull()
        loading = false
    }

    val status = when {
        loading -> ProductThumbnailStatus.Loading
        bitmap != null -> ProductThumbnailStatus.Available
        localStore.key(description) != null -> ProductThumbnailStatus.Pending
        else -> ProductThumbnailStatus.Missing
    }
    androidx.compose.runtime.SideEffect { onStatusChanged?.invoke(status) }

    Surface(
        modifier = modifier.size(width = imageSize, height = imageHeight),
        shape = RoundedCornerShape(cornerRadius),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        val loadedBitmap = bitmap
        if (loadedBitmap != null) {
            Image(
                bitmap = loadedBitmap.asImageBitmap(),
                contentDescription = androidx.compose.ui.res.stringResource(
                    com.componentvault.android.R.string.product_image_description,
                    sku,
                ),
                modifier = if (crop) Modifier.fillMaxSize() else Modifier.padding(4.dp),
                contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
            )
        } else if (compactPlaceholder) {
            val descriptionText = when {
                loading -> stringResource(R.string.product_image_loading)
                localStore.key(description) != null -> stringResource(R.string.inventory_photo_pending_sync)
                else -> stringResource(R.string.product_image_unavailable)
            }
            Column(
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = descriptionText },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(placeholderGap, Alignment.CenterVertically),
            ) {
                Icon(painterResource(R.drawable.v2_image_off), contentDescription = null,
                    modifier = Modifier.size(placeholderIconSize), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (loading) "…" else stringResource(R.string.inventory_no_image_short),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = if (loading) {
                        androidx.compose.ui.res.stringResource(com.componentvault.android.R.string.product_image_loading)
                    } else if (localStore.key(description) != null) {
                        "照片待下载 / 请同步"
                    } else {
                        androidx.compose.ui.res.stringResource(com.componentvault.android.R.string.product_image_unavailable)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(6.dp),
                )
            }
        }
    }
}

@Composable
internal fun MovementHistoryRow(
    movement: StockMovementRecord,
    selected: Boolean,
    componentDeleted: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val strings = vaultStrings()
    val rowModifier = if (onClick == null) {
        modifier.fillMaxWidth()
    } else {
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    }

    Surface(
        modifier = rowModifier,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = movement.componentName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = movement.componentSku,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    MovementQuantityPill(movement)
                    Text(
                        text = formatShortLocalTimestamp(movement.happenedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MovementTypePill(movement.movementType)
                if (componentDeleted) InventoryTag(
                    text = stringResource(R.string.movements_deleted_component),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = movement.reason.ifBlank { strings.common.labelNoReasonRecorded },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun InventoryTag(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun MovementTypePill(movementType: String) {
    val label = movementTypeLabel(movementType)
    val colors = when (movementType.lowercase()) {
        "inbound" -> androidx.compose.material3.AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            labelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        "outbound" -> androidx.compose.material3.AssistChipDefaults.assistChipColors(
            containerColor = LocalVaultWarning.current.container,
            labelColor = LocalVaultWarning.current.foreground,
        )
        else -> androidx.compose.material3.AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }

    AssistChip(
        onClick = {},
        label = { Text(label) },
        colors = colors,
    )
}

@Composable
internal fun MovementQuantityPill(movement: StockMovementRecord) {
    val text = rememberFeatureText().movementQuantity(movement) ?: formatMovementQuantity(movement.quantityChange)
    val colors = when (movement.movementType.lowercase()) {
        "inbound" -> androidx.compose.material3.AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            labelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        "outbound" -> androidx.compose.material3.AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            labelColor = MaterialTheme.colorScheme.onErrorContainer,
        )
        else -> androidx.compose.material3.AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }

    AssistChip(
        onClick = {},
        label = { Text(text) },
        colors = colors,
    )
}

@Composable
internal fun RailDot(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(color = color, shape = RoundedCornerShape(99.dp)),
    )
}

@Composable
internal fun movementTypeLabel(movementType: String): String =
    if (movementType.equals("transfer", true)) {
        androidx.compose.ui.res.stringResource(com.componentvault.android.R.string.movement_type_transfer)
    } else {
        vaultStrings().movements.movementTypeLabel(movementType)
    }

@Composable
internal fun inventorySortLabel(sort: InventorySortOption): String =
    vaultStrings().inventory.sortLabel(sort)

@Composable
internal fun formatMovementQuantity(quantity: Long): String =
    vaultStrings().movements.movementQuantity(quantity)
