package com.draftbench.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.draftbench.data.Journal
import com.draftbench.tools.Tool
import com.draftbench.tools.ToolRegistry
import com.draftbench.tools.ToolStatus
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.DraftbenchMark
import com.draftbench.ui.common.OfflineChip
import com.draftbench.ui.common.SectionLabel
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(
    onOpenTool: (Tool) -> Unit,
    onOpenGuarantees: () -> Unit,
) {
    val c = db
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val results = remember(query) { ToolRegistry.search(query) }
    val grouped = remember(results) { results.groupBy { it.category } }

    // The journal is a file read, so it happens off the main thread and once per
    // visit rather than on every recomposition.
    var recent by remember { mutableStateOf<List<Journal.Entry>>(emptyList()) }
    LaunchedEffect(Unit) {
        recent = withContext(Dispatchers.IO) { Journal.read(context).take(3) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DraftbenchMark(size = 26)
                Text(
                    "draftbench",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            OfflineChip(onClick = onOpenGuarantees)
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("Search ${ToolRegistry.tools.size} tools", color = c.textTertiary) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = c.textSecondary) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Filled.Clear, contentDescription = "Clear search", tint = c.textSecondary)
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = c.accent,
                unfocusedBorderColor = c.border,
                focusedContainerColor = c.surface,
                unfocusedContainerColor = c.surface,
                focusedTextColor = c.textPrimary,
                unfocusedTextColor = c.textPrimary,
                cursorColor = c.accent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )

        if (results.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No tool matches “$query”", color = c.textSecondary)
            }
            return@Column
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 168.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            // Only when browsing. During a search the grid should show matches and
            // nothing else.
            if (query.isEmpty() && recent.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionLabel("Recent")
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    RecentStrip(
                        entries = recent,
                        onOpenRecent = { ToolRegistry.byId("recent")?.let(onOpenTool) },
                    )
                }
            }

            grouped.forEach { (category, tools) ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionLabel("${category.letter} · ${category.title}")
                }
                items(tools, key = { it.id }) { tool ->
                    ToolCard(tool = tool, onClick = { onOpenTool(tool) })
                }
            }
        }
    }
}

/**
 * The last few things this app made, so the home screen opens on the user's own
 * work rather than a wall of 57 identical cards.
 *
 * Names only — no thumbnails. Rendering a preview would mean re-reading files the
 * user may since have moved or deleted, and a broken thumbnail is worse than none.
 */
@Composable
private fun RecentStrip(entries: List<Journal.Entry>, onOpenRecent: () -> Unit) {
    val c = db

    DbCard(onClick = onOpenRecent, contentPadding = PaddingValues(14.dp)) {
        entries.forEachIndexed { index, entry ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = if (index == 0) 0.dp else 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = entry.name,
                    color = c.textPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    // Not MiddleEllipsis, which would read better on a filename but
                    // only exists from Compose 1.8; this project is on the
                    // 2024.10.01 BOM.
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = relativeTime(entry.at),
                    color = c.textTertiary,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
        Text(
            "All recent files",
            color = c.accent,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/**
 * Coarse on purpose. The journal records a wall-clock instant, and the device
 * clock can move, so anything more precise than this would be pretending.
 */
private fun relativeTime(at: Long): String {
    val elapsed = System.currentTimeMillis() - at
    return when {
        elapsed < 0 -> "just now"
        elapsed < 60_000 -> "just now"
        elapsed < 3_600_000 -> "${elapsed / 60_000} min ago"
        elapsed < 86_400_000 -> "${elapsed / 3_600_000} h ago"
        elapsed < 7 * 86_400_000L -> "${elapsed / 86_400_000} d ago"
        else -> "earlier"
    }
}

@Composable
private fun ToolCard(tool: Tool, onClick: () -> Unit) {
    val c = db
    val ready = tool.status == ToolStatus.READY

    DbCard(onClick = onClick, contentPadding = PaddingValues(14.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = tool.number.toString().padStart(2, '0'),
                color = c.textTertiary,
                style = MaterialTheme.typography.labelSmall,
            )
            if (ready) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(c.success)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        "Ready",
                        color = c.onAccent,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Text(
            tool.title,
            color = if (ready) c.textPrimary else c.textSecondary,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            tool.blurb,
            color = c.textTertiary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
