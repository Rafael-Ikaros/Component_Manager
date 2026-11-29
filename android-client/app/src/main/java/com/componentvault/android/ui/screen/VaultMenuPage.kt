package com.componentvault.android.ui.screen

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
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
internal fun VaultMenuPage(
    title: String,
    actions: List<VaultMenuAction>,
    onBack: () -> Unit,
    subtitle: String? = null,
    intro: String? = null,
) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    Scaffold(
        topBar = { VaultScreenHeader(title, caption = subtitle, onBack = onBack) },
        containerColor = colors.background,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        ) {
            intro?.let {
                Text(it, color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 22.sp,
                    modifier = Modifier.padding(bottom = 18.dp))
            }
            VaultMenuActionList(actions)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddComponentEntrySheet(
    onDismiss: () -> Unit,
    onImportComponent: () -> Unit,
    onImportBom: () -> Unit,
    onBatchJlc: () -> Unit,
    onRestoreBackup: (() -> Unit)? = null,
    onManual: (() -> Unit)? = null,
) {
    val componentActions = listOfNotNull(
        VaultMenuAction(R.string.import_menu_single, R.string.import_menu_single_hint, R.drawable.v2_scan_text, onImportComponent),
        VaultMenuAction(R.string.import_menu_batch, R.string.import_menu_batch_hint, R.drawable.v2_boxes, onBatchJlc),
        onManual?.let {
            VaultMenuAction(R.string.v2_manual_entry, R.string.v2_manual_entry_summary, R.drawable.v2_pencil, it)
        },
    )
    val otherActions = listOfNotNull(
        VaultMenuAction(R.string.import_menu_bom, R.string.import_menu_bom_hint, R.drawable.v2_file_spreadsheet, onImportBom),
        onRestoreBackup?.let {
            VaultMenuAction(R.string.v2_restore_stock, R.string.v2_restore_stock_summary, R.drawable.v2_folder_open, it)
        },
    )
    val maxContentHeight = (LocalConfiguration.current.screenHeightDp * 0.56f).dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxContentHeight)
                .verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.shell_add_import),
                modifier = Modifier.padding(horizontal = 4.dp),
                style = MaterialTheme.typography.titleLarge,
            )
            VaultMenuActionList(componentActions, compact = true)
            VaultMenuActionList(otherActions, compact = true)
        }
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
