package com.componentvault.android.ui.screen

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import com.componentvault.android.R
import com.componentvault.android.data.FilamentRfidDeliveryState
import com.componentvault.android.data.InventoryPreferenceKeys

@Composable
internal fun FilamentIdentifierBlock(
    id: String,
    brand: String,
    sku: String?,
    tags: List<String>,
    onClearSecondTag: (() -> Unit)? = null,
) {
    val text = rememberFeatureText()
    val value = sku?.takeIf(String::isNotBlank)
    if (tags.isEmpty() || (!brand.equals("Bambu Lab", true) && tags.size < 2)) {
        value?.let { ValueBlock(label = text.get(R.string.feature_filament_id_165), value = it) }
        return
    }
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(InventoryPreferenceKeys.PREFS_NAME, Context.MODE_PRIVATE) }
    var status by remember(preferences, id, tags) { mutableStateOf(FilamentRfidDeliveryState.status(preferences, id, tags)) }
    var confirmClearSideB by remember(id, tags) { mutableStateOf(false) }
    DisposableEffect(preferences, id, tags) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            status = FilamentRfidDeliveryState.status(preferences, id, tags)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        // Close the window between the initial read and registration.
        status = FilamentRfidDeliveryState.status(preferences, id, tags)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val limited = tags.size > 1 && status != FilamentRfidDeliveryState.Status.Confirmed
    val orange = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFFFB74D) else Color(0xFF9A4D00)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text.get(R.string.feature_filament_id_165), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        value?.takeUnless { it.startsWith("RFID:", true) }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) }
        Text(text.get(R.string.rfid_dual_side_a, tags.first()), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(text.get(R.string.rfid_dual_side_b, tags.getOrNull(1) ?: text.get(R.string.rfid_dual_unregistered)),
            modifier = Modifier.testTag("filament_rfid_side_b"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
            color = if (limited) orange else MaterialTheme.colorScheme.onSurface)
        if (limited) {
            val hint = when (status) {
                FilamentRfidDeliveryState.Status.LegacyServer -> R.string.rfid_dual_legacy_hint
                FilamentRfidDeliveryState.Status.Pending -> R.string.rfid_dual_pending_hint
                else -> R.string.rfid_dual_unknown_hint
            }
            Text(text.get(hint), modifier = Modifier.testTag("filament_rfid_delivery_hint"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (tags.size > 1 && onClearSecondTag != null) {
            TextButton(
                onClick = { confirmClearSideB = true },
                modifier = Modifier.testTag("filament_rfid_clear_side_b"),
            ) {
                Text(text.get(R.string.rfid_dual_clear_side_b))
            }
        }
    }
    if (confirmClearSideB) {
        AlertDialog(
            onDismissRequest = { confirmClearSideB = false },
            title = { Text(text.get(R.string.rfid_dual_clear_side_b)) },
            text = { Text(text.get(R.string.rfid_dual_clear_side_b_confirm, tags.first())) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearSideB = false
                        onClearSecondTag?.invoke()
                    },
                    modifier = Modifier.testTag("filament_rfid_clear_side_b_confirm"),
                ) { Text(text.get(R.string.rfid_dual_clear_side_b)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearSideB = false }) { Text(text.get(R.string.feature_cancel_119)) }
            },
        )
    }
}
