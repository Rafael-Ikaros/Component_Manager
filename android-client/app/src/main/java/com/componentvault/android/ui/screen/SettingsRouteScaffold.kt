package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable

@Composable
internal fun SettingsRouteScaffold(
    title: String,
    onBack: () -> Unit,
    caption: String? = null,
    navigationEnabled: Boolean = true,
    bottomBar: @Composable () -> Unit = {},
    headerActions: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = VaultRouteScaffold(
    title = title, onBack = onBack, subtitle = caption, navigationEnabled = navigationEnabled,
    bottomBar = bottomBar, actions = { headerActions() }, content = content,
)
