package com.draftbench.tools.pdf

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.draftbench.tools.image.ImageBatch
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.HandoffOffer
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch

/** Feature 15 — PDF Search. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfSearchScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<PdfToolkit.Info?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }

    var query by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }
    var ignoreCase by remember { mutableStateOf(true) }
    var results by remember { mutableStateOf<PdfToolkit.SearchResult?>(null) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            results = null
        }
    }

    LaunchedEffect(source, password) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfToolkit.read(context, uri, password.ifBlank { null }) }
            .onSuccess { info = it; openError = null }
            .onFailure { openError = it.message; info = null }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        HandoffOffer(
            accepts = "application/pdf",
            onAccept = { handedUri, handedName ->
                source = handedUri
                sourceName = handedName
            },
        )
        PdfDropzone(
            name = sourceName,
            subtitle = info?.let { "${it.pages} pages" } ?: "Find text across every page",
            onPick = { pick.launch(arrayOf("application/pdf")) },
        )

        openError?.let {
            DbCard {
                Text("Could not open", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                if (it.contains("password", true)) {
                    PdfLabel("Password")
                    PdfField(password, "Document password", isPassword = true) { password = it }
                }
            }
        }

        if (info != null) {
            DbCard {
                PdfLabel("Search for")
                PdfField(query, if (useRegex) "invoice\\s+\\d+" else "invoice") { query = it }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    PdfChip("Ignore case", ignoreCase) { ignoreCase = !ignoreCase }
                    PdfChip("Regular expression", useRegex) { useRegex = !useRegex }
                }
            }

            Button(
                onClick = {
                    val uri = source ?: return@Button
                    scope.launch {
                        progress = 0 to (info?.pages ?: 1)
                        searchError = null
                        runCatching {
                            PdfToolkit.search(
                                context, uri, password.ifBlank { null }, query, useRegex, ignoreCase,
                            ) { done, total -> progress = done to total }
                        }.onSuccess { results = it }
                            .onFailure { searchError = it.message; results = null }
                        progress = null
                    }
                },
                enabled = query.isNotBlank() && progress == null,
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
                Text(if (progress != null) "Searching…" else "Search", fontWeight = FontWeight.SemiBold)
            }
        }

        progress?.let { (done, total) ->
            ThinProgress(if (total == 0) 0f else done.toFloat() / total)
            Text(
                "Page $done of $total",
                color = c.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        searchError?.let {
            DbCard {
                Text("Search failed", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }

        results?.let { r ->
            if (r.isImageOnly) {
                DbCard {
                    Text(
                        "This PDF has no text layer",
                        color = c.alert,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Every page is an image — a scan or a photograph of a document. " +
                            "There is nothing to search. Draftbench has no OCR, so it cannot " +
                            "read text out of pictures.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            } else {
                DbCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "${r.matches.size} match${if (r.matches.size == 1) "" else "es"}",
                            color = if (r.matches.isEmpty()) c.textSecondary else c.success,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "${r.pagesWithText} of ${r.totalPages} pages have text",
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (r.pagesWithText < r.totalPages) {
                        Text(
                            "${r.totalPages - r.pagesWithText} page(s) are images and were not searched.",
                            color = c.alert,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }

                r.matches.groupBy { it.page }.forEach { (page, matches) ->
                    DbCard {
                        Text(
                            "Page $page · ${matches.size} match${if (matches.size == 1) "" else "es"}",
                            color = c.accentLight,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        matches.take(6).forEach { match ->
                            Text(
                                match.context,
                                color = c.textSecondary,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
