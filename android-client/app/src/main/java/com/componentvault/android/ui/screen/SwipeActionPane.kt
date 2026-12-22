package com.componentvault.android.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun BoxScope.SwipeActionPane(
    width: Dp,
    seamDepth: Dp,
    seamColor: Color,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
) {
    Box(Modifier.matchParentSize(), contentAlignment = AbsoluteAlignment.CenterRight) {
        // Extend the nearest action behind the foreground card's rounded edge.
        Box(Modifier.width(width + seamDepth).fillMaxHeight().background(seamColor)) {
            Row(modifier.align(AbsoluteAlignment.CenterRight).width(width).fillMaxHeight(), content = actions)
        }
    }
}

@Composable
internal fun SwipeActionButton(
    label: Int,
    icon: Int,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.fillMaxHeight().background(containerColor).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon), contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
            Text(stringResource(label), color = contentColor, style = MaterialTheme.typography.labelSmall)
        }
    }
}
