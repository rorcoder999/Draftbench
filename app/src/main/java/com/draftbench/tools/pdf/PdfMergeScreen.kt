package com.draftbench.tools.pdf

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Handoff
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageBatch
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Run {
    data object Idle : Run
    data class Working(val done: Int, val total: Int) : Run
    data class Done(val pages: Int) : Run
    data class Failed(val message: String) : Run
}

/** Feature 7 — Batch PDF Merge. */
@Composable
fun PdfMergeScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var files by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var names by remember { mutableStateOf<Map<Uri, String>>(emptyMap()) }
    var pageCounts by remember { mutableStateOf<Map<Uri, Int>>(emptyMap()) }
    var state by remember { mutableStateOf<Run>(Run.Idle) }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            files = files + uris
            state = Run.Idle
        }
    }

    LaunchedEffect(files) {
        val missing = files.filter { it !in pageCounts }
        if (missing.isEmpty()) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            missing.associateWith { uri ->
                runCatching { PdfToolkit.read(context, uri).pages }.getOrDefault(-1)
            }
        }
        pageCounts = pageCounts + loaded
        names = names + missing.associateWith { ImageBatch.displayName(context, it) ?: "document.pdf" }
    }

    val totalPages = files.sumOf { (pageCounts[it] ?: 0).coerceAtLeast(0) }
    val unreadable = files.count { pageCounts[it] == -1 }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        scope.launch {
            state = Run.Working(0, files.size)
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    PdfToolkit.merge(context, files, out) { done, total ->
                        state = Run.Working(done, total)
                    }
                } ?: error("Could not open the destination file")
            }.onSuccess {
                state = Run.Done(it)
                Journal.recordSaved(context, "merge", target, it)
                Handoff.offer(
                    target,
                    ImageBatch.displayName(context, target) ?: "document.pdf",
                    "merge",
                    Handoff.MIME_PDF,
                )
            }.onFailure { state = Run.Failed(it.message ?: "Merge failed") }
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
            name = if (files.isEmpty()) null else "${files.size} PDFs · $totalPages pages",
            subtitle = if (files.isEmpty()) {
                "Choose two or more — they join in the order shown"
            } else {
                "Tap to add more"
            },
            onPick = { pick.launch(arrayOf("application/pdf")) },
        )

        if (unreadable > 0) {
            DbCard {
                Text(
                    "$unreadable file${if (unreadable == 1) "" else "s"} could not be opened",
                    color = c.alert,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Password-protected or damaged PDFs cannot be merged. Remove the " +
                        "password first with PDF Encryption.",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (files.isNotEmpty()) {
            DbCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Order", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Clear",
                        color = c.alert,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable { files = emptyList(); state = Run.Idle },
                    )
                }

                files.forEachIndexed { index, uri ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                names[uri] ?: "document.pdf",
                                color = c.textPrimary,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                            )
                            Text(
                                when (val n = pageCounts[uri]) {
                                    null -> "reading…"
                                    -1 -> "could not open"
                                    else -> "$n page${if (n == 1) "" else "s"}"
                                },
                                color = if (pageCounts[uri] == -1) c.alert else c.textTertiary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Arrow("▲", index > 0, "Move ${names[uri]} up") {
                            files = files.toMutableList().apply { add(index - 1, removeAt(index)) }
                        }
                        Arrow("▼", index < files.size - 1, "Move ${names[uri]} down") {
                            files = files.toMutableList().apply { add(index + 1, removeAt(index)) }
                        }
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { files = files.filterIndexed { i, _ -> i != index } },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("✕", color = c.alert, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        val working = state is Run.Working
        Button(
            onClick = { save.launch("merged-${System.currentTimeMillis() / 1000}.pdf") },
            enabled = files.size >= 2 && !working,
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
                if (working) "Merging…" else "Merge ${files.size} PDFs",
                fontWeight = FontWeight.SemiBold,
            )
        }

        when (val s = state) {
            is Run.Working -> ThinProgress(if (s.total == 0) 0f else s.done.toFloat() / s.total)
            is Run.Done -> DbCard {
                Text("Merged", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${s.pages} pages in one document. Text stays selectable — nothing was " +
                        "rasterised.",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            is Run.Failed -> DbCard {
                Text("Merge failed", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(s.message, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Run.Idle -> Unit
        }
    }
}

@Composable
private fun Arrow(glyph: String, enabled: Boolean, description: String, onClick: () -> Unit) {
    val c = db
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) c.surfaceAlt else c.background)
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph,
            color = if (enabled) c.accent else c.textTertiary,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
