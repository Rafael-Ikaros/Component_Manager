package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun SettingsRouteScaffold(
    title: String,
    onBack: () -> Unit,
    caption: String? = null,
    navigationEnabled: Boolean = true,
    bottomBar: @Composable () -> Unit = {},
    headerActions: @Composable () -> Unit = {},
    belowHeader: @Composable (() -> Unit)? = null,
    headerTopPadding: Dp = 0.dp,
    content: @Composable (PaddingValues) -> Unit,
) = VaultRouteScaffold(
    title = title, onBack = onBack, subtitle = caption, navigationEnabled = navigationEnabled,
    bottomBar = bottomBar, actions = { headerActions() }, belowTopBar = belowHeader,
    topBarTopPadding = headerTopPadding, content = content,
)
