package com.componentvault.android.ui.screen

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.model.StorageLocationRecord

internal enum class LabelToolTemplate(
    @StringRes val title: Int,
    @StringRes val description: Int,
    val sample: String,
) {
    Component(R.string.label_tool_component, R.string.label_ui_component_desc, "R  0603   ▦"),
    ComponentCompact(R.string.label_ui_component_compact, R.string.label_ui_component_compact_desc, "R   ▦"),
    ComponentText(R.string.label_ui_component_text, R.string.label_ui_component_text_desc, "R  0603"),
    Text(R.string.label_tool_text, R.string.label_ui_text_desc, "Aa  123"),
    Qr(R.string.label_tool_qr, R.string.label_ui_qr_desc, "▦"),
    Free(R.string.label_tool_free, R.string.label_ui_free_desc, "Aa     ▦"),
}

@Composable
internal fun LocationLabelPicker(
    locations: List<StorageLocationRecord>,
    onSelect: (StorageLocationRecord) -> Unit,
    onBack: () -> Unit,
) {
    val visibleLocations = locations.filterNot(StorageLocationRecord::deleted)
    SettingsRouteScaffold(
        title = stringResource(R.string.v2_label_location),
        caption = stringResource(R.string.importer_select_location),
        onBack = onBack,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).consumeWindowInsets(padding).padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (visibleLocations.isEmpty()) {
                item {
                    Text(stringResource(R.string.locations_empty_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(visibleLocations, key = StorageLocationRecord::id) { location ->
                Surface(shape = RoundedCornerShape(20.dp)) {
                    SettingsSectionCard(
                        title = location.name.ifBlank { location.id },
                        supporting = location.id,
                        icon = R.drawable.v2_qr_code,
                        selected = false,
                        onClick = { onSelect(location) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun LabelToolTemplatePicker(
    onSelect: (LabelToolTemplate) -> Unit,
    onBack: () -> Unit,
    onOpenLocationLabels: (() -> Unit)? = null,
    onOpenPrinters: (() -> Unit)? = null,
    onOpenQueue: (() -> Unit)? = null,
) {
    SettingsRouteScaffold(
        title = stringResource(R.string.appearance_printing),
        caption = stringResource(R.string.appearance_printing_hint),
        onBack = onBack,
    ) { padding ->
        Column(
            Modifier.padding(padding).consumeWindowInsets(padding).verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (onOpenPrinters != null || onOpenQueue != null || onOpenLocationLabels != null) {
                Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
                    Column {
                        if (onOpenPrinters != null) {
                            SettingsSectionCard(
                                title = stringResource(R.string.v2_label_bluetooth),
                                supporting = stringResource(R.string.v2_label_bluetooth_hint),
                                icon = R.drawable.v2_printer,
                                selected = false,
                                onClick = onOpenPrinters,
                            )
                        }
                        if (onOpenQueue != null) {
                            if (onOpenPrinters != null) HorizontalDivider(Modifier.padding(start = 51.dp, end = 16.dp))
                            SettingsSectionCard(
                                title = stringResource(R.string.label_flow_queue_title),
                                supporting = stringResource(R.string.label_flow_queue_entry_hint),
                                icon = R.drawable.v2_tags,
                                selected = false,
                                onClick = onOpenQueue,
                            )
                        }
                        if (onOpenLocationLabels != null) {
                            if (onOpenPrinters != null || onOpenQueue != null) {
                                HorizontalDivider(Modifier.padding(start = 51.dp, end = 16.dp))
                            }
                            SettingsSectionCard(
                                title = stringResource(R.string.v2_label_location),
                                supporting = stringResource(R.string.v2_label_location_hint),
                                icon = R.drawable.v2_qr_code,
                                selected = false,
                                onClick = onOpenLocationLabels,
                            )
                        }
                    }
                }
            }
            LabelToolTemplate.entries.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { template ->
                        Surface(
                            onClick = { onSelect(template) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ) {
                                    Box(Modifier.heightIn(min = 38.dp).padding(6.dp), contentAlignment = Alignment.Center) {
                                        Text(template.sample, style = MaterialTheme.typography.titleMedium)
                                    }
                                }
                                Text(stringResource(template.title), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    stringResource(template.description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
