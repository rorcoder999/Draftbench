package com.draftbench.tools.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.draftbench.tools.pdf.PdfChip
import com.draftbench.tools.pdf.PdfDropzone
import com.draftbench.tools.pdf.PdfField
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Feature 43 — File Manager.
 *
 * Works on a folder you grant access to, using the Storage Access Framework. That
 * means no broad storage permission: Draftbench can see the folder you point it
 * at and nothing else, and the grant is visible and revocable in system settings.
 */
private const val PREFS = "draftbench.files"
private const val KEY_TREE = "tree"

private enum class Sort(val label: String) { NAME("Name"), DATE("Newest"), SIZE("Largest") }

private data class Item(
    val uri: Uri,
    val name: String,
    val size: Long,
    val modified: Long,
    val mime: String,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileManagerScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var tree by remember { mutableStateOf(loadTree(context)) }
    var folderName by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<Item>>(emptyList()) }
    var sort by remember { mutableStateOf(Sort.DATE) }
    var filter by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var renaming by remember { mutableStateOf<Item?>(null) }
    var renameTo by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    val pickTree = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Persist the grant, or it dies with the process and the user has to
        // re-pick the same folder every launch.
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        saveTree(context, uri)
        tree = uri
        refresh++
    }

    LaunchedEffect(tree, refresh) {
        val target = tree ?: return@LaunchedEffect
        loading = true
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val dir = DocumentFile.fromTreeUri(context, target)
                folderName = dir?.name
                dir?.listFiles()?.filter { it.isFile }?.map {
                    Item(
                        uri = it.uri,
                        name = it.name ?: "unnamed",
                        size = it.length(),
                        modified = it.lastModified(),
                        mime = it.type ?: "application/octet-stream",
                    )
                }.orEmpty()
            }.getOrDefault(emptyList())
        }
        items = loaded
        loading = false
    }

    val visible = remember(items, sort, filter) {
        items
            .filter { filter.isBlank() || it.name.contains(filter, ignoreCase = true) }
            .sortedWith(
                when (sort) {
                    Sort.NAME -> compareBy { it.name.lowercase() }
                    Sort.DATE -> compareByDescending { it.modified }
                    Sort.SIZE -> compareByDescending { it.size }
                },
            )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PdfDropzone(
            name = folderName?.let { "$it · ${items.size} files" },
            subtitle = if (tree == null) {
                "Choose a folder to manage — only that folder becomes visible"
            } else {
                "Tap to choose a different folder"
            },
            onPick = { pickTree.launch(null) },
        )

        if (tree != null) {
            DbCard {
                PdfField(filter, "Filter by name") { filter = it }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    Sort.entries.forEach { option ->
                        PdfChip(option.label, sort == option) { sort = option }
                    }
                }
                Text(
                    "${visible.size} of ${items.size} shown · " +
                        formatBytes(visible.sumOf { it.size }),
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        if (loading) {
            Text("Reading folder…", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }

        visible.take(150).forEach { item ->
            DbCard {
                Text(
                    item.name,
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "${formatBytes(item.size)} · " +
                        SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
                            .format(Date(item.modified)),
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 2.dp),
                )

                if (renaming?.uri == item.uri) {
                    PdfField(renameTo, "New name") { renameTo = it }
                    Row(
                        Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Save",
                            color = c.accent,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clickable {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            DocumentFile.fromSingleUri(context, item.uri)
                                                ?.renameTo(renameTo) ?: false
                                        }.getOrDefault(false)
                                    }
                                    message = if (ok) "Renamed" else
                                        "This provider will not rename that file"
                                    renaming = null
                                    refresh++
                                }
                            },
                        )
                        Text(
                            "Cancel",
                            color = c.textTertiary,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clickable { renaming = null },
                        )
                    }
                } else {
                    Row(
                        Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Action("Share", c.accent) {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = item.mime
                                putExtra(Intent.EXTRA_STREAM, item.uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Share ${item.name}"))
                        }
                        Action("Open", c.textSecondary) {
                            val view = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(item.uri, item.mime)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(view) }
                        }
                        Action("Rename", c.textSecondary) {
                            renaming = item
                            renameTo = item.name
                        }
                        Action("Delete", c.alert) {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    runCatching {
                                        DocumentFile.fromSingleUri(context, item.uri)?.delete() ?: false
                                    }.getOrDefault(false)
                                }
                                message = if (ok) "Deleted ${item.name}" else "Could not delete"
                                refresh++
                            }
                        }
                    }
                }
            }
        }

        if (visible.size > 150) {
            Text(
                "Showing the first 150 of ${visible.size}. Narrow the filter to see the rest.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (tree != null && items.isEmpty() && !loading) {
            DbCard {
                Text("This folder is empty", color = c.textSecondary, fontWeight = FontWeight.Medium)
            }
        }

        message?.let {
            DbCard {
                Text(
                    it,
                    color = if (it.startsWith("Could") || it.contains("will not")) c.alert else c.success,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun Action(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        label,
        color = color,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clickable { onClick() },
    )
}

private fun loadTree(context: Context): Uri? {
    val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY_TREE, null) ?: return null
    val uri = Uri.parse(stored)
    // The grant can be revoked from system settings between launches.
    val held = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    return if (held) uri else null
}

private fun saveTree(context: Context, uri: Uri) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_TREE, uri.toString())
        .apply()
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_073_741_824 -> "%.2f GB".format(bytes / 1_073_741_824.0)
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
