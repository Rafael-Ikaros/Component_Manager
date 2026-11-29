package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.componentvault.android.R
import com.componentvault.android.model.MovementQuickAction

@Composable
internal fun MovementScanModeDialog(onDismiss: () -> Unit, onSelect: (MovementQuickAction) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.scan_stock_choose_action)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.scan_stock_mode_help), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(
                    onClick = { onSelect(MovementQuickAction.Inbound) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp),
                ) {
                    Icon(painterResource(R.drawable.v2_plus), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.scan_stock_inbound), Modifier.padding(start = 8.dp))
                }
                OutlinedButton(
                    onClick = { onSelect(MovementQuickAction.Outbound) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(15.dp),
                ) {
                    Icon(painterResource(R.drawable.v2_minus), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.scan_stock_outbound), Modifier.padding(start = 8.dp))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(vaultStrings().common.actionBack) } },
    )
}
