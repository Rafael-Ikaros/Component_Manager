package com.componentvault.android.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.componentvault.android.R
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.componentvault.android.model.LocalComponentSku
import com.componentvault.android.model.ComponentAllocationRecord
import com.componentvault.android.model.ComponentDraft
import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.MovementEntryDraft
import com.componentvault.android.model.OperationResult
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.model.StorageLocationKind

@Composable
internal fun ComponentEditorSurface(
    existing: ComponentRecord?,
    initialDraft: ComponentDraft? = null,
    availableCategories: List<String> = emptyList(),
    storageLocations: List<StorageLocationRecord> = emptyList(),
    layoutMode: InventoryLayoutMode,
    onDismiss: () -> Unit,
    onSave: (ComponentDraft, (OperationResult) -> Unit) -> Unit,
    onSaveAndGenerateLabel: ((ComponentDraft, (OperationResult) -> Unit) -> Unit)? = null,
    editingId: String? = existing?.id,
    expectedUpdatedAt: String? = existing?.updatedAt,
    photoFirst: Boolean = false,
    suggestedImportLocation: String = "",
) {
    val strings = vaultStrings()
    val isEditing = editingId != null
    val stateKey = editingId ?: initialDraft?.sku.orEmpty()
    var sku by rememberSaveable(stateKey) { mutableStateOf(existing?.sku ?: initialDraft?.sku.orEmpty()) }
    var name by rememberSaveable(stateKey) { mutableStateOf(existing?.name ?: initialDraft?.name.orEmpty()) }
    var category by rememberSaveable(stateKey) { mutableStateOf(existing?.category ?: initialDraft?.category.orEmpty()) }
    var packageName by rememberSaveable(stateKey) {
        mutableStateOf(existing?.packageName ?: initialDraft?.packageName.orEmpty())
    }
    var description by rememberSaveable(stateKey) {
        mutableStateOf(existing?.description ?: initialDraft?.description.orEmpty())
    }
    val photoSession = rememberComponentPhotoSession(
        stateKey = stateKey,
        openingDescription = existing?.description ?: initialDraft?.description.orEmpty(),
    )
    fun dismissEditor() {
        photoSession.finish(description, committed = false)
        onDismiss()
    }
    BackHandler(enabled = !layoutMode.prefersDialogForms, onBack = ::dismissEditor)
    var quantityText by rememberSaveable(stateKey) {
        mutableStateOf((existing?.quantity ?: initialDraft?.quantity ?: 0).toString())
    }
    var minStockText by rememberSaveable(stateKey) {
        mutableStateOf((existing?.minStock ?: initialDraft?.minStock ?: 0).toString())
    }
    var valuationIsTotal by rememberSaveable(stateKey) { mutableStateOf(initialDraft?.purchaseAmount != null) }
    fun valuationUnit(text: String): String? = com.componentvault.android.data.InventoryCost.text(com.componentvault.android.data.InventoryCost.decimal(text)?.let { if (valuationIsTotal) it.divide(java.math.BigDecimal(quantityText.toInt()), 16, java.math.RoundingMode.HALF_EVEN) else it })
    var valuationText by rememberSaveable(stateKey) { mutableStateOf((initialDraft?.purchaseAmount ?: initialDraft?.valuationUnitCost).orEmpty()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val physicalLocationRequired = stringResource(R.string.manual_storage_physical_required)
    var selectedLocation by rememberSaveable(stateKey) {
        mutableStateOf(
            when {
                initialDraft?.preferAutomaticLocation == true -> ""
                else -> (initialDraft?.location?.takeIf(String::isNotBlank) ?: suggestedImportLocation).takeIf { id ->
                    storageLocations.any { it.id == id && it.isSelectablePhysical }
                }
            },
        )
    }

    val componentKinds = availableCategories.filterNot { it == "待分配分类" }.distinct()
    val packageLocations = remember(category, storageLocations) {
        storageLocations.filter { location ->
            !location.deleted && (location.kind == null || location.kind == StorageLocationKind.Package) &&
                location.name.substringBefore(" / ", "") == category &&
                location.name.contains(" / ")
        }.sortedBy { it.name.substringAfterLast(" / ").lowercase() }
    }
    val resolvedLocation = remember(category, packageName, storageLocations) {
        com.componentvault.android.data.WarehouseTreeRepository.resolveComponentLocation(
            category, packageName, storageLocations,
        )
    }

    val title = if (!isEditing) {
        strings.forms.addComponentTitle
    } else {
        strings.forms.editComponentTitle
    }

    AdaptiveFormSurface(
        title = title,
        layoutMode = layoutMode,
        onDismiss = ::dismissEditor,
        saveLabel = if (onSaveAndGenerateLabel == null) {
            null
        } else {
            strings.common.actionSaveAndGenerateLabel
        },
        footerSaveLabel = strings.common.actionSave,
        onSave = {
            if (!isEditing && selectedLocation == null) {
                errorMessage = physicalLocationRequired
                return@AdaptiveFormSurface
            }
            sku = LocalComponentSku.ensure(sku)
            validateComponentDraft(
                strings = strings,
                existingId = editingId,
                expectedUpdatedAt = expectedUpdatedAt,
                sku = sku,
                name = name,
                category = category,
                packageName = packageName,
                location = if (isEditing) resolvedLocation.orEmpty() else selectedLocation.orEmpty(),
                description = description,
                quantityText = quantityText,
                minStockText = minStockText,
                onError = { errorMessage = it },
            )?.let { draft ->
                errorMessage = null
                val cost = runCatching { valuationUnit(valuationText) }.getOrElse { errorMessage = it.message; return@let }
                onSave(draft.copy(valuationUnitCost = cost.takeIf { isEditing }, valuationAmount = if (isEditing) purchaseTotal(valuationText,!valuationIsTotal,draft.quantity) else null, purchaseAmount = if (!isEditing) com.componentvault.android.data.InventoryCost.text(com.componentvault.android.data.InventoryCost.decimal(valuationText)?.let { if (valuationIsTotal) it else it.multiply(java.math.BigDecimal(draft.quantity)) }) else null)) { result ->
                    if (result.isSuccess) photoSession.finish(description, committed = true)
                    if (!result.isSuccess) {
                        errorMessage = result.message
                    }
                }
            }
        },
        onSecondarySave = {
            if (!isEditing && selectedLocation == null) {
                errorMessage = physicalLocationRequired
                return@AdaptiveFormSurface
            }
            sku = LocalComponentSku.ensure(sku)
            validateComponentDraft(
                strings = strings,
                existingId = editingId,
                expectedUpdatedAt = expectedUpdatedAt,
                sku = sku,
                name = name,
                category = category,
                packageName = packageName,
                location = if (isEditing) resolvedLocation.orEmpty() else selectedLocation.orEmpty(),
                description = description,
                quantityText = quantityText,
                minStockText = minStockText,
                onError = { errorMessage = it },
            )?.let { draft ->
                errorMessage = null
                val cost = runCatching { valuationUnit(valuationText) }.getOrElse { errorMessage = it.message; return@let }
                onSaveAndGenerateLabel?.invoke(draft.copy(valuationUnitCost = cost.takeIf { isEditing }, valuationAmount = if (isEditing) purchaseTotal(valuationText,!valuationIsTotal,draft.quantity) else null, purchaseAmount = if (!isEditing) com.componentvault.android.data.InventoryCost.text(com.componentvault.android.data.InventoryCost.decimal(valuationText)?.let { if (valuationIsTotal) it else it.multiply(java.math.BigDecimal(draft.quantity)) }) else null)) { result ->
                    if (result.isSuccess) photoSession.finish(description, committed = true)
                    if (!result.isSuccess) {
                        errorMessage = result.message
                    }
                }
            }
        },
    ) {
        if (photoFirst) item(key = "photo_first") {
            ComponentPhotoEditor(description, { description = it }, session = photoSession)
        }
        val compactEdit = isEditing && !layoutMode.prefersDialogForms
        item {
            SettingsFormSection(
                title = strings.forms.componentBasicTitle.takeUnless { compactEdit },
                supporting = strings.forms.componentBasicSubtitle.takeUnless { compactEdit },
            ) {
                SettingsTextField(
                    value = sku,
                    onValueChange = { sku = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.common.fieldSku) },
                    supportingText = { Text(androidx.compose.ui.res.stringResource(com.componentvault.android.R.string.component_internal_sku_help)) },
                    singleLine = true,
                )
                SettingsTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.common.fieldName) },
                    singleLine = true,
                )
                EditableChoiceField(
                    value = category,
                    onValueChange = {
                        if (category != it) packageName = ""
                        category = it
                    },
                    label = strings.common.fieldCategory,
                    options = componentKinds,
                    optionLabel = { localizedCategoryLabel(it) },
                    tag = "component_editor_category",
                    readOnly = false,
                )
                PackageLeafPicker(
                    value = packageName,
                    options = packageLocations,
                    onValueChange = { packageName = it },
                )
                Text(
                    "可直接输入新的元件种类和封装；保存或扫码入库时会自动补齐仓库树节点。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (compactEdit) {
                    SettingsTextField(
                        value = minStockText,
                        onValueChange = { minStockText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(strings.common.fieldMinimumStock) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    SettingsTextField(
                        value = description,
                        onValueChange = { description = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(strings.common.fieldDescription) },
                        minLines = 3,
                    )
                }
            }
        }
        item {
            SettingsFormSection(title = strings.forms.componentStockTitle) {
                QuantityInputField(
                    value = quantityText,
                    onValueChange = { quantityText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = strings.common.fieldQuantity,
                    minimum = 0,
                )
                if (!compactEdit) {
                    SettingsTextField(
                        value = minStockText,
                        onValueChange = { minStockText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(strings.common.fieldMinimumStock) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            }
        }
        item {
            SettingsFormSection(title = strings.forms.componentStorageTitle) {
                if (isEditing) {
                    ValueBlock(
                        label = stringResource(R.string.filter_location_label),
                        value = displayLocationName(existing?.location.orEmpty(), storageLocations, strings.common.labelNotConfigured),
                    )
                    Text(
                        stringResource(R.string.manual_storage_edit_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Box(Modifier.fillMaxWidth().testTag("component_editor_location")) {
                        GeneralImportLocationPicker(selectedLocation, { selectedLocation = it }, storageLocations)
                    }
                    val automaticLocation = storageLocations.firstOrNull { it.id == resolvedLocation }?.name
                    val hint = when {
                        selectedLocation == null -> physicalLocationRequired
                        !selectedLocation.isNullOrEmpty() -> stringResource(R.string.manual_storage_selected_hint)
                        automaticLocation != null -> stringResource(R.string.manual_storage_auto_preview, automaticLocation)
                        else -> stringResource(R.string.manual_storage_auto_hint)
                    }
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!photoFirst) ComponentPhotoEditor(description, { description = it }, session = photoSession)
                if (!compactEdit) {
                    SettingsTextField(
                        value = description,
                        onValueChange = { description = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(strings.common.fieldDescription) },
                        minLines = 3,
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !valuationIsTotal, onClick = { valuationIsTotal = false }, label = { Text(if (!isEditing) stringResource(R.string.inventory_purchase_unit) else stringResource(R.string.inventory_valuation_unit)) })
                FilterChip(selected = valuationIsTotal, onClick = { valuationIsTotal = true }, label = { Text(if (!isEditing) stringResource(R.string.inventory_purchase_total) else stringResource(R.string.inventory_valuation_total)) })
            }
            SettingsTextField(value = valuationText, onValueChange = { valuationText = it }, label = { Text(if (!isEditing) stringResource(R.string.movement_detail_paid) else if (valuationIsTotal) stringResource(R.string.inventory_valuation_total_cny) else stringResource(R.string.inventory_valuation_unit_cny)) }, supportingText = { Text(if (!isEditing) stringResource(R.string.inventory_purchase_unknown_hint) else stringResource(R.string.inventory_valuation_hint)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        if (!errorMessage.isNullOrBlank()) {
            item {
                Text(
                    text = errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun PackageLeafPicker(
    value: String,
    options: List<StorageLocationRecord>,
    onValueChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        SettingsTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().testTag("component_package_picker"),
            label = { Text("封装") },
            singleLine = true,
            trailingIcon = {
                IconButton(
                    onClick = { expanded = true },
                    enabled = options.isNotEmpty(),
                    modifier = Modifier.testTag("component_package_choices"),
                ) {
                    Icon(painterResource(R.drawable.v2_chevron_down), contentDescription = "选择已有封装", modifier = Modifier.size(16.dp))
                }
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { location ->
                val packageLabel = location.name.substringAfterLast(" / ")
                DropdownMenuItem(
                    text = { Text(packageLabel) },
                    modifier = Modifier.testTag("component_package_option_${location.id}"),
                    onClick = {
                        onValueChange(packageLabel)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun EditableChoiceField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    options: List<String>,
    optionLabel: @Composable (String) -> String,
    tag: String,
    readOnly: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        SettingsTextField(
            value = if (value in options) optionLabel(value) else value,
            onValueChange = if (readOnly) ({}) else onValueChange,
            readOnly = readOnly,
            modifier = Modifier.fillMaxWidth().testTag(tag),
            label = { Text(label) },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = { expanded = true }, enabled = options.isNotEmpty(),
                    modifier = Modifier.testTag("${tag}_choices")) {
                    Icon(painterResource(R.drawable.v2_chevron_down), contentDescription = label,
                        modifier = Modifier.size(16.dp))
                }
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 280.dp).widthIn(max = 320.dp)) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(optionLabel(option)) }, onClick = {
                    onValueChange(option)
                    expanded = false
                })
            }
        }
    }
}
private fun validateComponentDraft(
    strings: ComponentVaultStrings,
    existingId: String?,
    expectedUpdatedAt: String?,
    sku: String,
    name: String,
    category: String,
    packageName: String,
    location: String,
    description: String,
    quantityText: String,
    minStockText: String,
    onError: (String) -> Unit,
): ComponentDraft? {
    val quantity = quantityText.toIntOrNull()
    val minStock = minStockText.toIntOrNull()
    if (sku.isBlank() || name.isBlank() || category.isBlank() || packageName.isBlank()) {
        onError(strings.forms.componentRequiredFields)
        return null
    }
    if (quantity == null || minStock == null) {
        onError(strings.forms.invalidQuantityMinStock)
        return null
    }
    if (quantity < 0 || minStock < 0) {
        onError(strings.forms.componentNonNegative)
        return null
    }

    return ComponentDraft(
        id = existingId,
        expectedUpdatedAt = expectedUpdatedAt,
        sku = sku,
        name = name,
        category = category,
        packageName = packageName,
        location = location,
        description = description,
        quantity = quantity,
        minStock = minStock,
    )
}

internal data class MovementEditorState(
    val purchaseText: String = "",
    val purchaseIsUnit: Boolean = false,
    val movementType: String = "inbound",
    val quantityText: String = "1",
    val reason: String = "",
    val note: String = "",
    val locationId: String = "",
    val destinationLocationId: String = "",
    val errorMessage: String? = null,
)

private val MovementEditorStateSaver = listSaver<MovementEditorState, Any>(
    save = {
        listOf(it.purchaseText, it.purchaseIsUnit, it.movementType, it.quantityText,
            it.reason, it.note, it.locationId, it.destinationLocationId)
    },
    restore = {
        MovementEditorState(
            purchaseText = it[0] as String,
            purchaseIsUnit = it[1] as Boolean,
            movementType = it[2] as String,
            quantityText = it[3] as String,
            reason = it[4] as String,
            note = it[5] as String,
            locationId = it[6] as String,
            destinationLocationId = it[7] as String,
        )
    },
)

internal fun validateMovementEditorState(
    strings: ComponentVaultStrings,
    selectedComponentId: String?,
    state: MovementEditorState,
): Result<MovementEntryDraft> {
    return runCatching {
        val quantity = state.quantityText.toIntOrNull()
        if (selectedComponentId.isNullOrBlank() || state.reason.isBlank() || quantity == null) {
            throw IllegalStateException(strings.forms.chooseComponentTypeReason)
        }
        if (state.movementType == "adjustment" && quantity == 0) {
            throw IllegalStateException(strings.forms.adjustmentNonZero)
        }
        if (state.movementType != "adjustment" && quantity <= 0) {
            throw IllegalStateException(strings.forms.movementQuantityPositive)
        }
        if (state.locationId.isBlank()) throw IllegalStateException("请选择发生库存变动的封装。")
        if (state.movementType == "transfer" &&
            (state.destinationLocationId.isBlank() || state.destinationLocationId == state.locationId)
        ) throw IllegalStateException("调拨必须选择两个不同封装。")
        MovementEntryDraft(
            purchaseAmount = if (state.movementType == "inbound") com.componentvault.android.data.InventoryCost.text(com.componentvault.android.data.InventoryCost.decimal(state.purchaseText)?.let { if (state.purchaseIsUnit) it.multiply(java.math.BigDecimal(quantity)) else it }) else null,
            componentId = selectedComponentId,
            movementType = state.movementType,
            quantity = quantity,
            reason = state.reason,
            note = state.note,
            locationId = state.locationId,
            destinationLocationId = state.destinationLocationId.takeIf { state.movementType == "transfer" },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MovementTypeSelector(
    movementType: String,
    onMovementTypeChange: (String) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        listOf("inbound", "outbound", "adjustment", "transfer").forEach { type ->
            FilterChip(
                selected = movementType == type,
                onClick = { onMovementTypeChange(type) },
                label = { Text(movementTypeLabel(type)) },
            )
        }
    }
}

@Composable
internal fun MovementEntryFields(
    state: MovementEditorState,
    onStateChange: (MovementEditorState) -> Unit,
    storageLocations: List<StorageLocationRecord> = emptyList(),
    sourceLocations: List<StorageLocationRecord> = storageLocations,
    sourceQuantities: Map<String, Int> = emptyMap(),
    stockError: String? = null,
    sourceMessage: String? = null,
    onQuantityChange: (String) -> Unit = { onStateChange(state.copy(quantityText = it, errorMessage = null)) },
) {
    val strings = vaultStrings()
    SettingsFormSection(title = strings.forms.movementEntryTitle) {
        MovementLocationSelector(
            title = stringResource(R.string.movement_source_location),
            value = state.locationId,
            locations = sourceLocations,
            onSelect = { onStateChange(state.copy(locationId = it, errorMessage = null)) },
            quantities = sourceQuantities,
            selectedLocation = storageLocations.firstOrNull { it.id == state.locationId },
        )
        if (sourceMessage != null) Text(
            sourceMessage,
            color = MaterialTheme.colorScheme.error,
        )
        if (state.movementType == "transfer") {
            MovementLocationSelector(
                title = stringResource(R.string.movement_destination_location),
                value = state.destinationLocationId,
                locations = storageLocations.filterNot { it.id == state.locationId },
                onSelect = { onStateChange(state.copy(destinationLocationId = it, errorMessage = null)) },
            )
        }
        QuantityInputField(
            value = state.quantityText,
            onValueChange = onQuantityChange,
            modifier = Modifier.fillMaxWidth(),
            label = strings.common.fieldQuantity,
            minimum = if (state.movementType == "adjustment") Int.MIN_VALUE else 1,
            skipZero = state.movementType == "adjustment",
        )
        if (state.movementType == "transfer") {
            TransferQuantityShortcuts(sourceQuantities[state.locationId] ?: 0, onQuantityChange)
        }
        (state.errorMessage ?: stockError)?.takeIf { it.isNotBlank() }?.let { message ->
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (state.movementType == "inbound") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !state.purchaseIsUnit, onClick = { onStateChange(state.copy(purchaseIsUnit = false)) }, label = { Text(stringResource(R.string.inventory_purchase_total)) })
                FilterChip(selected = state.purchaseIsUnit, onClick = { onStateChange(state.copy(purchaseIsUnit = true)) }, label = { Text(stringResource(R.string.inventory_purchase_unit)) })
            }
            SettingsTextField(value = state.purchaseText, onValueChange = { onStateChange(state.copy(purchaseText = it, errorMessage = null)) }, label = { Text(if (state.purchaseIsUnit) stringResource(R.string.inventory_purchase_unit_cny) else stringResource(R.string.prototype_movement_paid)) }, supportingText = { Text(stringResource(R.string.inventory_purchase_unknown_hint)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            val entered = state.purchaseText.toBigDecimalOrNull()
            val count = state.quantityText.toIntOrNull()
            if (entered != null && count != null && count > 0) Text(if (state.purchaseIsUnit) stringResource(R.string.inventory_projected_purchase_total, entered.multiply(java.math.BigDecimal(count)).toPlainString()) else stringResource(R.string.inventory_projected_purchase_unit, entered.divide(java.math.BigDecimal(count), 16, java.math.RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()))
        }
        SettingsTextField(
            value = state.reason,
            onValueChange = {
                onStateChange(state.copy(reason = it, errorMessage = null))
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(strings.common.fieldReason) },
            singleLine = true,
        )
        SettingsTextField(
            value = state.note,
            onValueChange = {
                onStateChange(state.copy(note = it, errorMessage = null))
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(strings.common.fieldNote) },
            minLines = 2,
        )
        Text(
            text = strings.forms.movementEditorInstruction,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransferQuantityShortcuts(
    available: Int,
    onQuantityChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (available <= 0) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = { onQuantityChange("1") }, modifier = Modifier.testTag("transfer_qty_one")) {
            Text(stringResource(R.string.transfer_set_one))
        }
        TextButton(onClick = { onQuantityChange(available.toString()) }, modifier = Modifier.testTag("transfer_qty_all")) {
            Text(stringResource(R.string.transfer_set_all, available))
        }
    }
}

/** Display names to people; submit the stable ID selected from an active location. */
@Composable
internal fun MovementLocationSelector(
    title: String,
    value: String,
    locations: List<StorageLocationRecord>,
    quantities: Map<String, Int> = emptyMap(),
    selectedLocation: StorageLocationRecord? = null,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val active = locations.filterNot(StorageLocationRecord::deleted)
    @Composable
    fun locationLabel(location: StorageLocationRecord): String {
        val name = when (location.kind) {
            StorageLocationKind.Package -> stringResource(R.string.manual_storage_package_label, location.name)
            StorageLocationKind.NeedsReview -> stringResource(R.string.manual_storage_review_label, location.name)
            else -> location.name
        }
        val available = quantities[location.id] ?: return name
        return stringResource(R.string.movement_location_with_stock, name, available)
    }
    Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Box {
        MovementChoiceButton(
            label = (selectedLocation ?: active.firstOrNull { it.id == value })?.let { locationLabel(it) }
                ?: stringResource(R.string.importer_select_location),
            onClick = { expanded = true },
            enabled = active.isNotEmpty(),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 280.dp).widthIn(max = 320.dp),
        ) {
            active.sortedBy { !it.isSelectablePhysical }.forEach { location ->
                DropdownMenuItem(
                    text = { Text(locationLabel(location), maxLines = 2) },
                    onClick = { expanded = false; onSelect(location.id) },
                )
            }
        }
    }
}

@Composable
private fun MovementChoiceButton(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 49.dp),
        shape = RoundedCornerShape(13.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Icon(painterResource(R.drawable.v2_chevron_down), contentDescription = null,
            modifier = Modifier.padding(start = 7.dp).size(16.dp))
    }
}

@Composable
internal fun MovementEditorSurface(
    components: List<ComponentRecord>,
    selectedComponentId: String?,
    layoutMode: InventoryLayoutMode,
    initialMovementType: String? = null,
    allowManualComponentSelection: Boolean = true,
    onDismiss: () -> Unit,
    onSave: (MovementEntryDraft, (OperationResult) -> Unit) -> Unit,
    storageLocations: List<StorageLocationRecord> = emptyList(),
    allocations: List<ComponentAllocationRecord> = emptyList(),
) {
    var reviewing by rememberSaveable(selectedComponentId, initialMovementType) { mutableStateOf(false) }
    var transferQuantityOverride by rememberSaveable(selectedComponentId, initialMovementType) { mutableStateOf<String?>(null) }
    var reviewedTransferQuantity by rememberSaveable(selectedComponentId, initialMovementType) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val leave = {
        if (!saving) {
            if (reviewing) reviewing = false else onDismiss()
        }
    }
    BackHandler(enabled = !layoutMode.prefersDialogForms, onBack = leave)
    val strings = vaultStrings()
    val defaultReasons = listOf("inbound", "outbound", "adjustment", "transfer")
        .associateWith { movementTypeLabel(it) }
    var componentMenuExpanded by remember { mutableStateOf(false) }
    var chosenComponentId by rememberSaveable(selectedComponentId) { mutableStateOf(selectedComponentId) }
    val selectedComponent = if (chosenComponentId == null) components.firstOrNull()
        else components.firstOrNull { it.id == chosenComponentId }
    var editorState by rememberSaveable(initialMovementType, stateSaver = MovementEditorStateSaver) {
        mutableStateOf(
            MovementEditorState(
                movementType = initialMovementType ?: "inbound",
                reason = defaultReasons.getValue(initialMovementType ?: "inbound"),
            ),
        )
    }
    val activeLocations = storageLocations.filterNot(StorageLocationRecord::deleted)
    val quantities = allocations.asSequence()
        .filter { it.componentId == selectedComponent?.id }
        .associate { it.locationId to it.quantity }
    fun sourceOptions(type: String) = if (type == "outbound" || type == "transfer") {
        activeLocations.filter { (quantities[it.id] ?: 0) > 0 }
    } else activeLocations
    val sourceLocations = sourceOptions(editorState.movementType)
    val requiresStock = editorState.movementType == "outbound" || editorState.movementType == "transfer"
    val sourceId = editorState.locationId.ifBlank {
        sourceLocations.firstOrNull { it.id == selectedComponent?.location }?.id
            ?: if (requiresStock) sourceLocations.maxByOrNull { quantities[it.id] ?: 0 }?.id.orEmpty() else ""
    }
    val sourceIsValid = sourceLocations.any { it.id == sourceId }
    val available = quantities[sourceId] ?: 0
    val isTransfer = editorState.movementType == "transfer"
    val effectiveQuantity = if (isTransfer) {
        reviewedTransferQuantity.takeIf { reviewing } ?: transferQuantityOverride
            ?: available.takeIf { it > 0 }?.toString().orEmpty()
    } else editorState.quantityText
    val stateWithSource = editorState.copy(locationId = sourceId, quantityText = effectiveQuantity)
    val quantity = effectiveQuantity.toIntOrNull()
    val requested = when {
        quantity == null -> 0L
        requiresStock -> quantity.toLong()
        editorState.movementType == "adjustment" && quantity < 0 -> -quantity.toLong()
        else -> 0L
    }
    val stockError = if (sourceId.isNotBlank() && requested > available) {
        stringResource(R.string.movement_source_stock_insufficient, available, requested)
    } else null
    val sourceMessage = when {
        activeLocations.isEmpty() -> stringResource(R.string.movement_no_locations)
        requiresStock && sourceLocations.isEmpty() -> stringResource(R.string.movement_no_stock_locations)
        sourceId.isNotBlank() && !sourceIsValid && stockError == null ->
            stringResource(R.string.scan_stock_select_location)
        else -> null
    }

    val movementTitle = initialMovementType?.let { movementTypeLabel(it) } ?: strings.forms.recordStockMovementTitle
    AdaptiveFormSurface(
        title = if (reviewing) stringResource(R.string.prototype_movement_review) else movementTitle,
        caption = if (reviewing) stringResource(R.string.prototype_movement_review_hint) else null,
        layoutMode = layoutMode,
        onDismiss = leave,
        footerSaveLabel = if (reviewing) {
            stringResource(R.string.prototype_movement_confirm_action, movementTypeLabel(editorState.movementType))
        } else stringResource(R.string.prototype_movement_review),
        footerDismissLabel = stringResource(if (reviewing) R.string.prototype_movement_modify else R.string.action_cancel),
        onCancelReview = onDismiss.takeIf { reviewing },
        dismissEnabled = !saving,
        saveEnabled = !saving && selectedComponent != null && sourceIsValid && stockError == null,
        onSave = submit@{
            if (saving) return@submit
            validateMovementEditorState(
                strings = strings,
                selectedComponentId = selectedComponent?.id,
                state = stateWithSource,
            ).onSuccess { draft ->
                editorState = editorState.copy(locationId = sourceId, errorMessage = null)
                if (!reviewing) {
                    reviewedTransferQuantity = effectiveQuantity.takeIf { isTransfer }
                    reviewing = true
                } else {
                    saving = true
                    onSave(draft) { result ->
                        saving = false
                        if (!result.isSuccess) {
                            reviewing = false
                            editorState = editorState.copy(errorMessage = result.message)
                        }
                    }
                }
            }.onFailure { throwable ->
                editorState = editorState.copy(
                    errorMessage = throwable.message ?: strings.forms.chooseComponentTypeReason,
                )
            }
        },
    ) {
        if (reviewing) {
            item {
                val component = selectedComponent
                val from = displayLocationName(sourceId, activeLocations, strings.common.labelNotConfigured)
                val destinationId = editorState.destinationLocationId.takeIf { editorState.movementType == "transfer" }
                val to = destinationId?.let {
                    displayLocationName(it, activeLocations, strings.common.labelNotConfigured)
                }
                MovementReviewContent(
                    componentName = component?.name.orEmpty(),
                    sku = component?.sku.orEmpty(),
                    movementType = editorState.movementType,
                    location = from,
                    destination = to,
                    quantity = effectiveQuantity,
                    reason = editorState.reason,
                    note = editorState.note,
                    locationQuantity = available,
                    destinationQuantity = destinationId?.let { quantities[it] ?: 0 },
                    totalQuantity = component?.quantity,
                    purchaseAmount = if (editorState.movementType == "inbound" && quantity != null && quantity > 0)
                        purchaseTotal(editorState.purchaseText, editorState.purchaseIsUnit, quantity)
                    else null,
                )
                stockError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                sourceMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            return@AdaptiveFormSurface
        }
        item {
            SettingsFormSection(
                title = strings.forms.movementScopeTitle,
            ) {
                if (allowManualComponentSelection) {
                    Box {
                        MovementChoiceButton(
                            label = selectedComponent?.let { "${it.name} (${it.sku})" }
                                ?: strings.common.fieldComponent,
                            onClick = { componentMenuExpanded = true },
                            enabled = components.isNotEmpty(),
                        )
                        DropdownMenu(
                            expanded = componentMenuExpanded,
                            onDismissRequest = { componentMenuExpanded = false },
                            modifier = Modifier.heightIn(max = 280.dp).widthIn(max = 320.dp),
                        ) {
                            components.forEach { component ->
                                DropdownMenuItem(
                                    text = { Text("${component.name} (${component.sku})") },
                                    onClick = {
                                        if (component.id != selectedComponent?.id) transferQuantityOverride = null
                                        chosenComponentId = component.id
                                        componentMenuExpanded = false
                                        editorState = editorState.copy(locationId = "", errorMessage = null)
                                    },
                                )
                            }
                        }
                    }
                } else {
                    selectedComponent?.let { component ->
                        ValueBlock(label = strings.common.fieldName, value = component.name)
                        ValueBlock(label = strings.common.fieldSku, value = component.sku)
                        ValueBlock(label = strings.common.fieldCategory, value = localizedCategoryLabel(component.category))
                        ValueBlock(label = strings.common.fieldPackage, value = component.packageName)
                        ValueBlock(label = stringResource(R.string.filter_location_label), value = displayLocationName(
                            component.location, storageLocations, strings.common.labelNotConfigured,
                        ))
                        ValueBlock(
                            label = strings.movements.currentStockLabel,
                            value = component.quantity.toString(),
                        )
                    }
                }
                MovementTypeSelector(
                    movementType = editorState.movementType,
                    onMovementTypeChange = { movementType ->
                        editorState = editorState.copy(
                            movementType = movementType,
                            locationId = sourceId.takeIf { id -> sourceOptions(movementType).any { it.id == id } }.orEmpty(),
                            reason = if (editorState.reason.isBlank() ||
                                editorState.reason == defaultReasons[editorState.movementType]
                            ) defaultReasons.getValue(movementType) else editorState.reason,
                            errorMessage = null,
                        )
                    },
                )
            }
        }
        item {
            MovementEntryFields(
                state = stateWithSource,
                onStateChange = { editorState = it.copy(quantityText = editorState.quantityText) },
                storageLocations = activeLocations,
                sourceLocations = sourceLocations,
                sourceQuantities = if (requiresStock || editorState.movementType == "adjustment") {
                    activeLocations.associate { it.id to (quantities[it.id] ?: 0) }
                } else emptyMap(),
                stockError = stockError,
                sourceMessage = sourceMessage,
                onQuantityChange = { value ->
                    if (isTransfer) transferQuantityOverride = value
                    editorState = editorState.copy(
                        quantityText = if (isTransfer) editorState.quantityText else value,
                        errorMessage = null,
                    )
                },
            )
        }
    }
}

@Composable
internal fun MovementReviewContent(
    componentName: String,
    sku: String,
    movementType: String,
    location: String,
    destination: String?,
    quantity: String,
    reason: String,
    note: String,
    purchaseAmount: String?,
    locationQuantity: Int? = null,
    destinationQuantity: Int? = null,
    totalQuantity: Int? = null,
) {
    val strings = vaultStrings()
    val transfer = movementType == "transfer"
    val count = quantity.toLongOrNull()
    val sourceDelta = count?.let {
        if (transfer || movementType == "outbound") -it else it
    }
    Column {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(componentName, style = MaterialTheme.typography.titleMedium)
                Text(sku, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(movementTypeLabel(movementType), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(quantity, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        val source = if (locationQuantity != null && sourceDelta != null) {
            "$location\n${stockChangeText(locationQuantity, sourceDelta)}"
        } else location
        MovementReviewRow(
            if (transfer) stringResource(R.string.batch_transfer_source) else stringResource(R.string.filter_location_label),
            source,
        )
        if (transfer && destination != null && destinationQuantity != null && count != null) {
            MovementReviewRow(
                stringResource(R.string.movement_destination_location),
                "$destination\n${stockChangeText(destinationQuantity, count)}",
            )
        }
        if (totalQuantity != null && sourceDelta != null) {
            MovementReviewRow(
                stringResource(R.string.prototype_movement_total),
                stockChangeText(totalQuantity, if (transfer) 0L else sourceDelta),
            )
        }
        MovementReviewRow(strings.common.fieldReason, reason)
        if (note.isNotBlank()) MovementReviewRow(strings.common.fieldNote, note)
        if (movementType == "inbound") {
            MovementReviewRow(
                stringResource(R.string.prototype_movement_paid),
                purchaseAmount ?: stringResource(R.string.inventory_cost_unknown),
            )
        }
    }
}

internal fun stockChangeText(before: Int, delta: Long): String = "$before → ${before.toLong() + delta}"

@Composable
internal fun MovementReviewRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun MovementReviewNote() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(stringResource(R.string.prototype_movement_review_hint),
            Modifier.padding(horizontal = 15.dp, vertical = 13.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun DeleteComponentConfirmationDialog(
    component: ComponentRecord,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val strings = vaultStrings()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.forms.deleteConfirmTitle) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(component.name, style = MaterialTheme.typography.titleSmall)
                Text(component.sku)
                Text(strings.forms.deleteConfirmMessage)
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(strings.common.actionDelete)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.common.actionCancel)
            }
        },
    )
}

@Composable
internal fun AdaptiveFormSurface(
    title: String,
    layoutMode: InventoryLayoutMode,
    onDismiss: () -> Unit,
    saveLabel: String? = null,
    onSave: () -> Unit,
    onSecondarySave: (() -> Unit)? = null,
    saveEnabled: Boolean = true,
    footerSaveLabel: String? = null,
    footerTestTag: String? = null,
    footerDismissLabel: String? = null,
    dismissEnabled: Boolean = true,
    footerError: String? = null,
    onCancelReview: (() -> Unit)? = null,
    modal: Boolean = false,
    caption: String? = null,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val strings = vaultStrings()

    @Composable
    fun Header() {
        VaultScreenHeader(title = title, caption = caption, onBack = onDismiss) {
            if (footerSaveLabel == null) {
                TextButton(onClick = onDismiss, enabled = dismissEnabled) { Text(strings.common.actionCancel) }
                if (saveLabel != null && onSecondarySave != null) {
                    TextButton(onClick = onSecondarySave, enabled = saveEnabled) { Text(saveLabel) }
                }
                TextButton(onClick = onSave, enabled = saveEnabled) { Text(strings.common.actionSave) }
            }
        }
    }

    @Composable
    fun Footer() {
        if (footerSaveLabel == null) return
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column {
            footerError?.takeIf(String::isNotBlank)?.let { message ->
                Text(
                    text = message,
                    modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (saveLabel != null && onSecondarySave != null) {
                TextButton(
                    onClick = onSecondarySave,
                    enabled = saveEnabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(saveLabel) }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onDismiss,
                    enabled = dismissEnabled,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Text(footerDismissLabel ?: strings.common.actionBack)
                }
                Button(
                    onClick = onSave,
                    enabled = saveEnabled,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .then(if (footerTestTag == null) Modifier else Modifier.testTag(footerTestTag)),
                    shape = RoundedCornerShape(15.dp),
                ) { Text(footerSaveLabel) }
            }
            if (onCancelReview != null) {
                TextButton(
                    onClick = onCancelReview,
                    enabled = dismissEnabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.prototype_movement_cancel)) }
            }
        }
    }

    if (layoutMode.prefersDialogForms) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            // Keep the whole form in the visible dialog viewport when the IME opens.
            // Otherwise the window may pan the focused field and move its toolbar offscreen.
            Box(
                modifier = Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .heightIn(max = 860.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        Header()
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f).testTag("component_editor_fields"),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            content = content,
                        )
                        Footer()
                    }
                }
            }
        }
    } else {
        val page: @Composable () -> Unit = {
            Scaffold(
                topBar = { Header() },
                containerColor = MaterialTheme.colorScheme.background,
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f).testTag("component_editor_fields"),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = content,
                    )
                    Footer()
                }
            }
        }
        if (modal) {
            Dialog(
                onDismissRequest = onDismiss,
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
                content = page,
            )
        } else {
            page()
        }
    }
}
