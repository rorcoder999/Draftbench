package com.draftbench.tools.pdftoimages

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private sealed interface Run {
    data object Idle : Run
    data class Working(val done: Int, val total: Int) : Run
    data class Done(val report: PdfToImagesEngine.Report) : Run
    data class Failed(val message: String) : Run
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfToImagesScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pdf by remember { mutableStateOf<Uri?>(null) }
    var pdfName by remember { mutableStateOf<String?>(null) }
    var pages by remember { mutableStateOf<Int?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    var options by remember { mutableStateOf(PdfToImagesEngine.Options()) }
    var state by remember { mutableStateOf<Run>(Run.Idle) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pdf = uri
        pdfName = ImageBatch.displayName(context, uri)
        state = Run.Idle
        // Open it immediately: an encrypted PDF should fail here, on selection,
        // not after the user has picked a folder and pressed go.
        runCatching { PdfToImagesEngine.pageCount(context, uri) }
            .onSuccess { pages = it; openError = null }
            .onFailure { pages = null; openError = it.message }
    }

    val selectedCount = remember(options.pageRange, pages) {
        pages?.let { PdfToImagesEngine.parseRange(options.pageRange, it).size }
    }

    val saveTo = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        val source = pdf ?: return@rememberLauncherForActivityResult
        scope.launch {
            state = Run.Working(0, selectedCount ?: 0)
            runCatching {
                PdfToImagesEngine.render(
                    context,
                    source,
                    tree,
                    pdfName?.substringBeforeLast('.')?.take(40) ?: "page",
                    options,
                ) { done, total -> state = Run.Working(done, total) }
            }.onSuccess { state = Run.Done(it) }
                .onFailure { state = Run.Failed(it.message ?: "Failed") }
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
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (pdf == null) 148.dp else 92.dp)
                .border(1.dp, if (pdf == null) c.accentMuted else c.border, RoundedCornerShape(16.dp))
                .background(c.surface, RoundedCornerShape(16.dp))
                .clickable { pick.launch(arrayOf("application/pdf")) },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    pdfName ?: "Tap to choose a PDF",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    when {
                        openError != null -> "Could not open"
                        pages != null -> "$pages page${if (pages == 1) "" else "s"}"
                        else -> "One PDF at a time"
                    },
                    color = if (openError != null) c.alert else c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        openError?.let { message ->
            DbCard {
                Text("This PDF cannot be rendered", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(
                    message,
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        DbCard {
            Label("Resolution")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PdfToImagesEngine.Dpi.entries.forEach { d ->
                    Chip(d.label, options.dpi == d) { options = options.copy(dpi = d) }
                }
            }
            Text(
                "300 dpi is print quality. 600 dpi on a large page produces very big files.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )

            Label("Format")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImageEngine.OutFormat.entries.forEach { f ->
                    Chip(f.label, options.format == f) { options = options.copy(format = f) }
                }
            }

            if (options.format.lossy) {
                Label("Quality — ${options.quality}")
                Slider(
                    value = options.quality.toFloat(),
                    onValueChange = { options = options.copy(quality = it.roundToInt()) },
                    valueRange = 40f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = c.accent,
                        activeTrackColor = c.accent,
                        inactiveTrackColor = c.border,
                    ),
                )
            }

            Label("Pages")
            OutlinedTextField(
                value = options.pageRange,
                onValueChange = { options = options.copy(pageRange = it) },
                singleLine = true,
                placeholder = { Text("All pages — or 1-5, 8, 11-13", color = c.textTertiary) },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = c.accent,
                    unfocusedBorderColor = c.border,
                    focusedContainerColor = c.surfaceAlt,
                    unfocusedContainerColor = c.surfaceAlt,
                    focusedTextColor = c.textPrimary,
                    unfocusedTextColor = c.textPrimary,
                    cursorColor = c.accent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (selectedCount != null) {
                Text(
                    "$selectedCount page${if (selectedCount == 1) "" else "s"} will be exported",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        val working = state is Run.Working
        Button(
            onClick = { saveTo.launch(null) },
            enabled = pdf != null && openError == null && !working,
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
            Text(if (working) "Rendering…" else "Choose a folder and export", fontWeight = FontWeight.SemiBold)
        }

        when (val s = state) {
            is Run.Working -> {
                ThinProgress(if (s.total == 0) 0f else s.done.toFloat() / s.total)
                Text(
                    "Page ${s.done + 1} of ${s.total}",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            is Run.Done -> DbCard {
                Text("Exported", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${s.report.pagesWritten} of ${s.report.totalPages} pages · ${formatBytes(s.report.bytes)}",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    s.report.names.take(3).joinToString() +
                        if (s.report.names.size > 3) " and ${s.report.names.size - 3} more" else "",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            is Run.Failed -> DbCard {
                Text("Export failed", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(s.message, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }

            Run.Idle -> Unit
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        color = db.textSecondary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
    )
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = db
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        shape = RoundedCornerShape(10.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = c.surfaceAlt,
            labelColor = c.textSecondary,
            selectedContainerColor = c.accent,
            selectedLabelColor = c.onAccent,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = c.border,
            selectedBorderColor = c.accent,
        ),
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
