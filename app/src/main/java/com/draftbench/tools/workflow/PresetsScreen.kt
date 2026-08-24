package com.draftbench.tools.workflow

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.PresetStore
import com.draftbench.tools.ToolRegistry
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Feature 45 — Templates & Presets. */
@Composable
fun PresetsScreen() {
    val c = db
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val presets by remember(refresh) { mutableStateOf(PresetStore.all(context)) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (presets.isEmpty()) {
            DbCard {
                Text("No presets yet", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                Text(
                    "Set a tool up the way you like it, then use \"Save as preset\" on that " +
                        "tool. It comes back here, and one tap in the tool applies it again.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    "Presets are stored on this device only, as plain settings — no documents " +
                        "and nothing identifying.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        } else {
            presets.groupBy { it.tool }.forEach { (toolId, group) ->
                Text(
                    ToolRegistry.byId(toolId)?.title ?: toolId,
                    color = c.textTertiary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(start = 4.dp),
                )
                group.forEach { preset ->
                    DbCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                preset.name,
                                color = c.textPrimary,
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "Delete",
                                color = c.alert,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.clickable {
                                    PresetStore.delete(context, preset.id)
                                    refresh++
                                },
                            )
                        }
                        Text(
                            preset.values.entries.take(4)
                                .joinToString(" · ") { "${it.key} ${it.value}" },
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Text(
                            SimpleDateFormat("d MMM yyyy", Locale.getDefault())
                                .format(Date(preset.createdAt)),
                            color = c.textTertiary,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}
