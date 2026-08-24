package com.draftbench.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.DbTheme
import com.draftbench.ui.theme.colors
import com.draftbench.ui.theme.db
import kotlin.math.roundToInt

/** Feature 54 — Themes & Text Size. */
@Composable
fun ThemeScreen(
    current: DbTheme,
    textScale: Float,
    onThemeChange: (DbTheme) -> Unit,
    onTextScaleChange: (Float) -> Unit,
) {
    val c = db
    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DbTheme.entries.forEach { theme ->
            val selected = theme == current
            DbCard(onClick = { onThemeChange(theme) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Swatch(theme)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(
                            theme.label + if (selected) "  ·  active" else "",
                            color = if (selected) c.accent else c.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            theme.description,
                            color = c.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        DbCard {
            Text(
                "Text size — ${(textScale * 100).roundToInt()}%",
                color = c.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Slider(
                value = textScale,
                onValueChange = onTextScaleChange,
                valueRange = 1f..2f,
                steps = 3,
                colors = SliderDefaults.colors(
                    thumbColor = c.accent,
                    activeTrackColor = c.accent,
                    inactiveTrackColor = c.border,
                ),
            )
            Text(
                "100 / 125 / 150 / 175 / 200%. The system font-size setting is respected on top of this.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Swatch(theme: DbTheme) {
    val p = theme.colors()
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .size(width = 44.dp, height = 28.dp)
            .background(p.background),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(50))
                .background(p.accent),
        )
        Box(
            Modifier
                .padding(start = 4.dp)
                .size(10.dp)
                .clip(RoundedCornerShape(50))
                .background(p.textPrimary),
        )
    }
}
