package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.data.CodeImportOverlap
import com.componentvault.android.data.CodeImportResolution

@Composable
internal fun BatchCodeImportDialog(
    busy: Boolean,
    error: String?,
    onText: (String) -> Unit,
    onXlsx: () -> Unit,
    onDismiss: () -> Unit,
    overlaps: List<CodeImportOverlap> = emptyList(),
    onResolve: (CodeImportResolution) -> Unit = {},
) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.batch_codes_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (overlaps.isNotEmpty()) {
                    Text(stringResource(R.string.batch_codes_overlap_hint))
                    overlaps.forEach { overlap ->
                        Text("${overlap.incoming.sku}：原有 ${overlap.existing.joinToString(" + ") { it.quantityText }}，导入 ${overlap.incoming.quantityText}。库位将根据分类和封装重新匹配。")
                        if (overlap.quantityChanges) overlap.existing.singleOrNull()?.purchaseAmount?.let { amount ->
                            Text(stringResource(R.string.batch_codes_overlap_amount_review, amount),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (overlaps.any { it.committed }) Text(stringResource(R.string.batch_codes_overlap_committed))
                    if (overlaps.any { it.ambiguousReplacement }) Text(stringResource(R.string.batch_codes_overlap_multiple))
                } else {
                    Text("粘贴 C 编码和数量，每行一条。导入后查询商品资料，并按识别到的元件种类与封装自动匹配仓库库位。")
                    OutlinedTextField(text, { if (it.length <= 64 * 1024) text = it },
                        label = { Text(stringResource(R.string.batch_codes_input)) },
                        placeholder = { Text("C25804 100\nC14663 50") }, minLines = 3, maxLines = 6,
                        enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("batch_codes_input"))
                    OutlinedButton(onClick = onXlsx, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.batch_codes_xlsx))
                    }
                    Text(stringResource(R.string.batch_codes_xlsx_hint), style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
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
            } else {
                TextButton(onClick = { onText(text) }, enabled = !busy && text.isNotBlank()) {
                    Text(stringResource(R.string.batch_codes_parse))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
