package com.componentvault.android.ui.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

@Composable
internal fun SecondaryPageScaffold(
    title: String,
    onBack: () -> Unit,
    navigationEnabled: Boolean = true,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = VaultRouteScaffold(
    title = title, onBack = onBack, modifier = pageEntranceMotion(Unit, rise = 8.dp),
    navigationEnabled = navigationEnabled, bottomBar = bottomBar, content = content,
)
