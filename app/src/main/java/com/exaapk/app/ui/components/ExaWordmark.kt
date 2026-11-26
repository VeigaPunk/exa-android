package com.exaapk.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.exaapk.app.core.ThemeMode
import com.exaapk.app.ui.theme.ExaTheme

/** JetBrains Mono's x-height as a fraction of the em. */
private const val X_HEIGHT_EM = 0.55f

/**
 * The "exa" wordmark drawn in the theme's on-background colour. The layout box is
 * [height] tall with the x-height block centred in it.
 */
@Composable
fun ExaWordmark(modifier: Modifier = Modifier, height: Dp = 40.dp) {
    // Size the em so the lowercase letters fill most of the box.
    val emHeight = height * 1.18f
    val fontSize = with(LocalDensity.current) { emHeight.toSp() }
    Text(
        text = "exa",
        modifier = modifier
            .semantics { contentDescription = "Exa" }
            // Measure the text at its natural size (a fixed-height box clips the glyphs) and
            // place it by baseline: the letters have no ascenders or descenders.
            .layout { measurable, _ ->
                val placeable = measurable.measure(Constraints())
                val boxHeight = height.roundToPx()
                val xHeight = emHeight.toPx() * X_HEIGHT_EM
                val y = ((boxHeight - xHeight) / 2f + xHeight - placeable[FirstBaseline]).toInt()
                layout(placeable.width, boxHeight) { placeable.place(0, y) }
            },
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.displayLarge.copy(
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.04).em,
        ),
        maxLines = 1,
        softWrap = false,
    )
}

@Preview(name = "Wordmark")
@Composable
private fun ExaWordmarkPreview() {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        ExaTheme(ThemeMode.LIGHT) {
            Surface { ExaWordmark(Modifier.padding(16.dp)) }
        }
        ExaTheme(ThemeMode.DARK) {
            Surface { ExaWordmark(Modifier.padding(16.dp), height = 24.dp) }
        }
    }
}
