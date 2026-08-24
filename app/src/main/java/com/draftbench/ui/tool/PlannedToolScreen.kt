package com.draftbench.ui.tool

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.Tool
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db

/**
 * Shown for tools that are specified but not built yet.
 *
 * Deliberately states the position plainly rather than showing a fake UI. Spec
 * principle 5: removed and unbuilt features are named, not quietly missing.
 */
@Composable
fun PlannedToolScreen(tool: Tool) {
    val c = db
    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DbCard {
            Text(
                "Not built yet",
                color = c.alert,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "${tool.title} is fully specified — tool ${tool.number} of 57, category " +
                    "${tool.category.letter}: ${tool.category.title} — but no code exists for it yet.",
                color = c.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                tool.blurb,
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Only reachable from a stale deep link or a typo in the registry. */
@Composable
fun UnknownToolScreen(id: String) {
    val c = db
    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .padding(16.dp),
    ) {
        DbCard {
            Text("Unknown tool", color = c.alert, fontWeight = FontWeight.SemiBold)
            Text(
                "No tool is registered with the id \"$id\".",
                color = c.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
