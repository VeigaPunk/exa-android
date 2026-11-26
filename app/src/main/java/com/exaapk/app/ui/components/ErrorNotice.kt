package com.exaapk.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.exaapk.app.core.ThemeMode
import com.exaapk.app.ui.theme.ExaTheme

/** Inline error with an optional retry action. */
@Composable
fun ErrorNotice(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ExaTheme.colors
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceRaised)
            .border(1.dp, colors.border, shape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = colors.danger, modifier = Modifier.size(20.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge, color = colors.accent)
            }
        }
    }
}

@Preview(name = "ErrorNotice", widthDp = 360)
@Composable
private fun ErrorNoticePreview() {
    Column {
        ExaTheme(ThemeMode.LIGHT) {
            Surface {
                ErrorNotice(
                    "You're out of Exa credits. Add credits at dashboard.exa.ai to keep searching.",
                    Modifier.padding(16.dp),
                    actionLabel = "Retry",
                    onAction = {},
                )
            }
        }
        ExaTheme(ThemeMode.DARK) {
            Surface { ErrorNotice("No internet connection.", Modifier.padding(16.dp), actionLabel = "Retry", onAction = {}) }
        }
    }
}
