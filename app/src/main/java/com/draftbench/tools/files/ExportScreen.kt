package com.draftbench.tools.files

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.pdf.PdfDropzone
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Feature 48 — Export & Share.
 *
 * Bundles several files into one ZIP, or hands them to the system share sheet.
 *
 * Note what this does not do: it never sends anything itself. The share sheet
 * passes the files to an app you choose, and that app owns the transport and its
 * own permissions. Draftbench has no networking of any kind.
 */
@Composable
fun ExportScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var files by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var names by remember { mutableStateOf<Map<Uri, String>>(emptyMap()) }
    var sizes by remember { mutableStateOf<Map<Uri, Long>>(emptyMap()) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            files = files + uris
            message = null
        }
    }

    LaunchedEffect(files) {
        val missing = files.filter { it !in names }
        if (missing.isEmpty()) return@LaunchedEffect
        names = names + missing.associateWith { ImageBatch.displayName(context, it) ?: "file" }
        sizes = sizes + missing.associateWith { ImageBatch.sizeOf(context, it) }
    }

    val totalBytes = files.sumOf { sizes[it] ?: 0L }

    val saveZip = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        scope.launch {
            progress = 0 to files.size
            runCatching {
                withContext(Dispatchers.IO) {
                    var written = 0L
                    context.contentResolver.openOutputStream(target)?.use { out ->
                        ZipOutputStream(out.buffered()).use { zip ->
                            val used = mutableSetOf<String>()
                            files.forEachIndexed { index, uri ->
                                progress = index to files.size
                                val base = names[uri] ?: "file-${index + 1}"
                                // Two files can share a name in different folders;
                                // a ZIP cannot have two entries with the same path.
                                var entryName = base
                                var suffix = 2
                                while (!used.add(entryName.lowercase())) {
                                    val stem = base.substringBeforeLast('.', base)
                                    val ext = base.substringAfterLast('.', "")
                                    entryName = if (ext.isEmpty()) "$stem-$suffix" else "$stem-$suffix.$ext"
                                    suffix++
                                }
                                zip.putNextEntry(ZipEntry(entryName))
                                context.contentResolver.openInputStream(uri)?.use { input ->
                                    written += input.copyTo(zip)
                                }
                                zip.closeEntry()
                            }
                        }
                    } ?: error("Could not write the archive")
                    written
                }
            }.onSuccess {
                Journal.record(context, "export", "archive.zip", it)
                message = "Archived ${files.size} files"
            }.onFailure { message = "Failed: ${it.message}" }
            progress = null
        }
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
            name = if (files.isEmpty()) null else "${files.size} files · ${formatBytes(totalBytes)}",
            subtitle = if (files.isEmpty()) {
                "Choose files to bundle or share"
            } else {
                "Tap to add more"
            },
            onPick = { pick.launch(arrayOf("*/*")) },
        )

        if (files.isNotEmpty()) {
            DbCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Selected", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Clear",
                        color = c.alert,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable { files = emptyList(); message = null },
                    )
                }
                files.take(20).forEach { uri ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            names[uri] ?: "…",
                            color = c.textPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Text(
                            formatBytes(sizes[uri] ?: 0L),
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (files.size > 20) {
                    Text(
                        "and ${files.size - 20} more",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            Button(
                onClick = { saveZip.launch("draftbench-${System.currentTimeMillis() / 1000}.zip") },
                enabled = progress == null,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.accent,
                    contentColor = c.onAccent,
                    disabledContainerColor = c.surfaceAlt,
                    disabledContentColor = c.textTertiary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text(
                    if (progress != null) "Archiving…" else "Bundle into one ZIP",
                    fontWeight = FontWeight.SemiBold,
                )
            }

            OutlinedButton(
                onClick = {
                    val share = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "*/*"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(share, "Share ${files.size} files"))
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Share as they are", color = c.accent)
            }
        }

        progress?.let { (done, total) ->
            ThinProgress(if (total == 0) 0f else done.toFloat() / total)
            Text("$done of $total", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }

        DbCard {
            Text("Draftbench does not send anything", color = c.textSecondary, fontWeight = FontWeight.Medium)
            Text(
                "Sharing hands the files to an app you pick, which does the sending with its " +
                    "own permissions. This app has no network access, so it could not upload " +
                    "them even if it wanted to.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        message?.let {
            DbCard {
                Text(
                    it,
                    color = if (it.startsWith("Failed")) c.alert else c.success,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
