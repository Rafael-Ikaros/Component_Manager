package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.model.InventoryTransferDirection
import com.componentvault.android.model.InventoryTransferMode
import com.componentvault.android.model.InventoryTransferReview

@Composable
internal fun InventoryTransferConfirmDialog(
    review: InventoryTransferReview,
    onCancel: () -> Unit,
    onConfirm: (InventoryTransferMode) -> Unit,
) {
    val pushing = review.direction == InventoryTransferDirection.Push
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(if (pushing) R.string.transfer_push_title else R.string.transfer_pull_title)) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (review.warehouseChanged) Text(stringResource(R.string.transfer_warehouse_changed))
                if (review.hasData) {
                    Text(stringResource(if (pushing) R.string.transfer_push_target else R.string.transfer_pull_target))
                }
                if (review.warehouseChanged && review.inventoryScope.isNotEmpty()) {
                    Text(stringResource(if (review.inventoryScope.startsWith("shared:"))
                        R.string.transfer_shared_warehouse else R.string.transfer_private_warehouse))
                }
                Text(stringResource(R.string.transfer_counts,
                    review.counts["components"] ?: 0, review.counts["filament_inventory"] ?: 0,
                    review.counts["misc_inventory"] ?: 0,
                    (review.counts["stock_movements"] ?: 0) + (review.counts["typed_inventory_movements"] ?: 0)))
                Text(stringResource(R.string.transfer_merge_help))
                Text(stringResource(if (pushing) R.string.transfer_replace_server_help else R.string.transfer_replace_local_help),
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onConfirm(InventoryTransferMode.Merge) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.transfer_merge))
                }
                OutlinedButton(onClick = { onConfirm(InventoryTransferMode.Replace) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.transfer_replace))
                }
                TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (pushing) R.string.transfer_cancel_push else R.string.transfer_cancel_pull))
                }
            }
        },
    )
}
