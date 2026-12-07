package com.componentvault.android.ui.screen

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.componentvault.android.R

internal data class VaultMenuAction(
    @StringRes val label: Int,
    @StringRes val hint: Int,
    @DrawableRes val icon: Int,
    val invoke: () -> Unit,
)

@Composable
internal fun AddComponentEntrySheet(
    onDismiss: () -> Unit,
    onImportComponent: () -> Unit,
    onManual: () -> Unit,
    onBatchJlc: () -> Unit,
) {
    VaultQuickActionSheet(onDismiss) {
        Text(stringResource(R.string.shell_add_import), style = MaterialTheme.typography.titleLarge)
        VaultMenuActionList(listOf(
            VaultMenuAction(R.string.import_menu_single, R.string.import_menu_single_hint, R.drawable.v2_scan_text, onImportComponent),
            VaultMenuAction(R.string.import_menu_batch, R.string.import_menu_batch_hint, R.drawable.v2_boxes, onBatchJlc),
            VaultMenuAction(R.string.v2_manual_entry, R.string.v2_manual_entry_summary, R.drawable.v2_pencil, onManual),
        ), compact = true)
    }
}

@Composable
internal fun ComponentQuickActionSheet(title: String, summary: String, actions: List<VaultMenuAction>, onDismiss: () -> Unit) {
    VaultQuickActionSheet(onDismiss) {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        VaultMenuActionList(actions.map { action -> action.copy(invoke = { onDismiss(); action.invoke() }) }, compact = true)
    }
}

@Composable
private fun VaultMenuActionList(actions: List<VaultMenuAction>, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = colors.surface) {
        Column {
            actions.forEachIndexed { index, action ->
                if (index > 0) HorizontalDivider(
                    Modifier.padding(start = 51.dp, end = 16.dp), color = colors.outlineVariant,
                )
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = action.invoke)
                        .heightIn(min = if (compact) 56.dp else 77.dp)
                        .padding(horizontal = 16.dp, vertical = if (compact) 8.dp else 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(action.icon), null, Modifier.size(21.dp), tint = colors.onSurfaceVariant)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
                        Text(stringResource(action.label), fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(action.hint), fontSize = 13.sp, lineHeight = 19.5.sp, color = colors.onSurfaceVariant)
                    }
                    Icon(painterResource(R.drawable.v2_chevron_right), null, Modifier.size(15.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}
