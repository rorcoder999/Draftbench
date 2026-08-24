package com.draftbench.tools.history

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
import com.draftbench.data.Journal
import com.draftbench.tools.ToolRegistry
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Features 44 and 50 — Recent Files, and the statistics drawn from the same log. */
@Composable
fun RecentScreen(showStatistics: Boolean = false) {
    val c = db
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val entries by remember(refresh) { mutableStateOf(Journal.read(context)) }
    val summary = remember(entries) { Journal.summarise(entries) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (showStatistics) {
            DbCard {
                Text(
                    "${summary.files}",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    "files produced · ${formatBytes(summary.totalBytes)} written" +
                        if (summary.totalPages > 0) " · ${summary.totalPages} pages" else "",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                summary.busiestTool?.let { tool ->
                    Text(
                        "Most used: ${ToolRegistry.byId(tool)?.title ?: tool} " +
                            "(${summary.busiestCount} times)",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                summary.since?.let {
                    Text(
                        "Since ${SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(it))}",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    "Counted on this device only. Nothing here has been sent anywhere, and " +
                        "nothing can be — the app has no network permission.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }

        if (entries.isEmpty()) {
            DbCard {
                Text("Nothing yet", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                Text(
                    "Files you create with Draftbench are listed here. This is a local log of " +
                        "names and sizes — it does not keep copies of your documents, and it " +
                        "cannot open a file you have since moved or deleted.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "${entries.size} recent",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    "Clear history",
                    color = c.alert,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable {
                        Journal.clear(context)
                        refresh++
                    },
                )
            }

            entries.forEach { entry ->
                DbCard {
                    Text(
                        entry.name,
                        color = c.textPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        buildString {
                            append(ToolRegistry.byId(entry.tool)?.title ?: entry.tool)
                            append(" · ")
                            append(formatBytes(entry.bytes))
                            if (entry.pages > 0) append(" · ${entry.pages} pages")
                        },
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(entry.at)),
                        color = c.textTertiary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
