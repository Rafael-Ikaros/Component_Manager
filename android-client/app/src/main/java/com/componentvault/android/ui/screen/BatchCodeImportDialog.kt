package com.componentvault.android.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.componentvault.android.R
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.data.CodeImportOverlap
import com.componentvault.android.data.CodeImportResolution

@Composable
internal fun BatchCodeImportDialog(
    location: String,
    locations: List<StorageLocationRecord>,
    onLocationChange: (String) -> Unit,
    busy: Boolean,
    error: String?,
    onText: (String) -> Unit,
    onXlsx: () -> Unit,
    onDismiss: () -> Unit,
    overlaps: List<CodeImportOverlap> = emptyList(),
    onResolve: (CodeImportResolution) -> Unit = {},
) {
    var text by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.matchParentSize().clickable(
                    interactionSource = null, indication = null, enabled = !busy, onClick = onDismiss,
                ).clearAndSetSemantics {},
            )
            Surface(
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.batch_codes_title), style = MaterialTheme.typography.titleLarge)
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (overlaps.isNotEmpty()) {
                            Text(stringResource(R.string.batch_codes_overlap_hint))
                            overlaps.forEach { overlap ->
                                Text(stringResource(R.string.batch_codes_overlap_row, overlap.incoming.sku,
                                    overlap.incoming.location, overlap.existing.joinToString(" + ") { it.quantityText },
                                    overlap.incoming.quantityText))
                                if (overlap.quantityChanges) overlap.existing.singleOrNull()?.purchaseAmount?.let { amount ->
                                    Text(stringResource(R.string.batch_codes_overlap_amount_review, amount),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            if (overlaps.any { it.committed }) Text(stringResource(R.string.batch_codes_overlap_committed))
                            if (overlaps.any { it.ambiguousReplacement }) Text(stringResource(R.string.batch_codes_overlap_multiple))
                        } else {
                            Text(stringResource(R.string.batch_codes_hint))
                            if (!busy) ImportLocationPicker(location, onLocationChange, locations)
                            SettingsTextField(text, { if (it.length <= 64 * 1024) text = it },
                                label = { Text(stringResource(R.string.batch_codes_input)) },
                                placeholder = { Text("C25804 100\nC14663 50") }, minLines = 3, maxLines = 6,
                                enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("batch_codes_input"))
                            Text(stringResource(R.string.batch_codes_xlsx_hint), style = MaterialTheme.typography.bodySmall)
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                    if (overlaps.isNotEmpty()) Column {
                        TextButton(onClick = { onResolve(CodeImportResolution.Replace) },
                            enabled = !busy && overlaps.none { it.committed || it.ambiguousReplacement },
                            modifier = Modifier.testTag("batch_codes_replace")) {
                            Text(stringResource(R.string.batch_codes_replace))
                        }
                        TextButton(onClick = { onResolve(CodeImportResolution.Append) }, enabled = !busy,
                            modifier = Modifier.testTag("batch_codes_append")) {
                            Text(stringResource(R.string.batch_codes_append))
                        }
                        TextButton(onClick = onDismiss, enabled = !busy) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                onXlsx()
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("batch_codes_xlsx"),
                            shape = RoundedCornerShape(15.dp),
                        ) { Text(stringResource(R.string.batch_codes_xlsx)) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.action_cancel))
                            }
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    onText(text)
                                },
                                enabled = !busy && text.isNotBlank(),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("batch_codes_parse"),
                                shape = RoundedCornerShape(15.dp),
                            ) { Text(stringResource(R.string.batch_codes_parse)) }
                        }
                    }
                }
            }
        }
    }
}
