package com.draftbench.tools.texttopdf

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.documentfile.provider.DocumentFile
import com.draftbench.data.Journal
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private sealed interface Run {
    data object Idle : Run
    data class Working(val progress: Float) : Run
    data class Done(val uri: Uri, val result: TextToPdfEngine.Result) : Run
    data class BatchDone(val converted: Int, val failed: List<String>, val pages: Int) : Run
    data class Failed(val message: String) : Run
}

enum class DocMode(
    val mimes: Array<String>,
    val prompt: String,
    val hint: String,
    val allowPaste: Boolean,
) {
    TEXT(
        arrayOf("text/*", "text/markdown", "text/html", "application/rtf", "application/xhtml+xml"),
        "Tap to choose a document",
        "TXT, Markdown, HTML, RTF",
        allowPaste = true,
    ),
    WORD(
        arrayOf(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.oasis.opendocument.text",
            "application/msword",
            "application/rtf",
        ),
        "Tap to choose a Word document",
        "DOCX, DOCM, ODT, RTF — converted entirely on this device",
        allowPaste = false,
    ),
    SHEET(
        arrayOf(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "text/csv",
            "text/comma-separated-values",
            "text/tab-separated-values",
        ),
        "Tap to choose a spreadsheet",
        "XLSX, XLSM, CSV, TSV",
        allowPaste = false,
    ),
    SLIDES(
        arrayOf(
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.ms-powerpoint",
        ),
        "Tap to choose a presentation",
        "PPTX — one page per slide, as readable text",
        allowPaste = false,
    ),
    EMAIL(
        arrayOf("message/rfc822", "text/plain", "application/octet-stream"),
        "Tap to choose an email",
        "EML — headers, body and attachment names",
        allowPaste = false,
    ),
}

/**
 * Serves features 2 (Word → PDF), 3 (Excel → PDF), 35 (Text → PDF) and 8 (Paste
 * as PDF). One pipeline, four ways in — four screens would be four places to fix
 * the same bug.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextToPdfScreen(pasteFirst: Boolean = false, mode: DocMode = DocMode.TEXT) {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pasteMode by remember { mutableStateOf(pasteFirst) }
    var pasted by remember { mutableStateOf("") }
    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var options by remember { mutableStateOf(TextToPdfEngine.Options()) }
    var state by remember { mutableStateOf<Run>(Run.Idle) }

    // Batch: several documents in, one PDF each, into a folder you choose.
    var batch by remember { mutableStateOf<List<Uri>>(emptyList()) }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (uris.size == 1) {
            source = uris.first()
            sourceName = queryName(context, uris.first())
            batch = emptyList()
        } else {
            batch = uris
            source = null
            sourceName = null
        }
        state = Run.Idle
    }

    val batchSave = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        scope.launch {
            state = Run.Working(0f)
            runCatching {
                val folder = DocumentFile.fromTreeUri(context, tree)
                    ?: error("That folder is not writable")
                val failures = mutableListOf<String>()
                var converted = 0
                var pages = 0

                batch.forEachIndexed { index, uri ->
                    state = Run.Working(index.toFloat() / batch.size)
                    val name = queryName(context, uri) ?: "document-${index + 1}"
                    val outName = "${name.substringBeforeLast('.').take(48)}.pdf"
                    runCatching {
                        val target = folder.createFile("application/pdf", outName)
                            ?: error("Could not create $outName")
                        context.contentResolver.openOutputStream(target.uri)?.use { out ->
                            TextToPdfEngine.convertUri(context, uri, name, options, out)
                        } ?: error("Could not write $outName")
                    }.onSuccess {
                        converted++
                        pages += it.pages
                    }.onFailure { failures += name }
                }
                Triple(converted, failures.toList(), pages)
            }.onSuccess { (converted, failures, pages) ->
                state = Run.BatchDone(converted, failures, pages)
            }.onFailure { state = Run.Failed(it.message ?: "Batch failed") }
        }
    }

    val hasInput = when {
        pasteMode -> pasted.isNotBlank()
        batch.isNotEmpty() -> true
        else -> source != null
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        scope.launch {
            state = Run.Working(0f)
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    if (pasteMode) {
                        TextToPdfEngine.convertText(pasted, options, out) { state = Run.Working(it) }
                    } else {
                        TextToPdfEngine.convertUri(
                            context, requireNotNull(source), sourceName, options, out,
                        ) { state = Run.Working(it) }
                    }
                } ?: error("Could not open the destination file")
            }.onSuccess {
                Journal.record(
                    context,
                    tool = when (mode) {
                        DocMode.WORD -> "word-to-pdf"
                        DocMode.SHEET -> "sheet-to-pdf"
                        DocMode.SLIDES -> "slides-to-pdf"
                        DocMode.EMAIL -> "email-to-pdf"
                        DocMode.TEXT -> if (pasteMode) "paste-to-pdf" else "text-to-pdf"
                    },
                    name = queryName(context, target) ?: "document.pdf",
                    bytes = it.bytes,
                    pages = it.pages,
                )
                state = Run.Done(target, it)
            }.onFailure { state = Run.Failed(it.message ?: it::class.simpleName ?: "Conversion failed") }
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
        if (mode.allowPaste) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Choose a file", !pasteMode) { pasteMode = false; state = Run.Idle }
                Chip("Paste text", pasteMode) { pasteMode = true; state = Run.Idle }
            }
        }

        if (pasteMode) {
            OutlinedTextField(
                value = pasted,
                onValueChange = { pasted = it; state = Run.Idle },
                placeholder = { Text("Paste or type. Markdown is understood.", color = c.textTertiary) },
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
                    .heightIn(min = 180.dp),
            )
            if (pasted.isNotEmpty()) {
                Text(
                    "${pasted.length} characters",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(if (source == null) 148.dp else 92.dp)
                    .border(1.dp, if (source == null) c.accentMuted else c.border, RoundedCornerShape(16.dp))
                    .background(c.surface, RoundedCornerShape(16.dp))
                    .clickable { pick.launch(mode.mimes) },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when {
                            batch.isNotEmpty() -> "${batch.size} documents"
                            sourceName != null -> sourceName!!
                            else -> mode.prompt
                        },
                        color = c.textPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        when {
                            batch.isNotEmpty() -> "Each becomes its own PDF in a folder you choose"
                            source != null -> "Tap to choose a different file"
                            else -> "${mode.hint} · pick several for batch conversion"
                        },
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        DbCard {
            if (mode == DocMode.TEXT) {
                Label("Format")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Auto-detect", options.formatOverride == null) {
                        options = options.copy(formatOverride = null)
                    }
                    SourceFormat.entries.filter { !it.isPackage }.forEach { f ->
                        Chip(f.label, options.formatOverride == f) {
                            options = options.copy(formatOverride = f)
                        }
                    }
                }
            }

            if (mode == DocMode.WORD || mode == DocMode.SLIDES) {
                ToggleRow(
                    "Match the original document",
                    options.followDocumentLayout,
                    "Uses the file's own page size, margins, font sizes, alignment and " +
                        "spacing. Turn off to impose the settings below instead.",
                ) { options = options.copy(followDocumentLayout = it) }
            }

            if (options.followDocumentLayout && mode == DocMode.WORD) {
                Text(
                    "Page size, margins and typeface below are ignored while this is on.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            Label("Page size")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextToPdfEngine.PageSize.entries.forEach { p ->
                    Chip(p.label, options.pageSize == p) { options = options.copy(pageSize = p) }
                }
            }

            Label("Typeface")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextToPdfEngine.FontFamily.entries.forEach { f ->
                    Chip(f.label, options.font == f) { options = options.copy(font = f) }
                }
            }

            Label("Text size — ${options.bodySizePt.roundToInt()} pt")
            Slider(
                value = options.bodySizePt,
                onValueChange = { options = options.copy(bodySizePt = it) },
                valueRange = 8f..16f,
                steps = 7,
                colors = SliderDefaults.colors(
                    thumbColor = c.accent,
                    activeTrackColor = c.accent,
                    inactiveTrackColor = c.border,
                ),
            )

            Label("Margin — ${options.marginPt.roundToInt()} pt")
            Slider(
                value = options.marginPt,
                onValueChange = { options = options.copy(marginPt = it) },
                valueRange = 24f..96f,
                steps = 11,
                colors = SliderDefaults.colors(
                    thumbColor = c.accent,
                    activeTrackColor = c.accent,
                    inactiveTrackColor = c.border,
                ),
            )

            if (mode == DocMode.SLIDES) {
                ToggleRow(
                    "Include speaker notes",
                    options.includeSpeakerNotes,
                    "Appended after each slide's content, in quote styling.",
                ) { options = options.copy(includeSpeakerNotes = it) }
            }

            if (mode == DocMode.EMAIL) {
                Text(
                    "Remote images are never loaded — there is no network to load them from. " +
                        "That also means the tracking pixels in most marketing email stay unfired.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }

            ToggleRow("Page numbers", options.pageNumbers) { options = options.copy(pageNumbers = it) }
            ToggleRow(
                "Keep every line break",
                options.preserveLineBreaks,
                "Plain text only. Off means blank lines separate paragraphs.",
            ) { options = options.copy(preserveLineBreaks = it) }
        }

        val working = state is Run.Working
        Button(
            onClick = {
                if (batch.isNotEmpty()) {
                    batchSave.launch(null)
                } else {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                    val base = sourceName?.substringBeforeLast('.')?.take(40) ?: "draftbench-text-$stamp"
                    save.launch("$base.pdf")
                }
            },
            enabled = hasInput && !working,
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
                when {
                    working -> "Working…"
                    batch.isNotEmpty() -> "Choose a folder and convert ${batch.size}"
                    else -> "Create PDF"
                },
                fontWeight = FontWeight.SemiBold,
            )
        }

        when (val s = state) {
            is Run.Working -> ThinProgress(s.progress)

            is Run.Done -> DbCard {
                Text("PDF created", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${s.result.pages} page${if (s.result.pages == 1) "" else "s"} · " +
                        "${formatBytes(s.result.bytes)} · ${s.result.format.label}",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    "Text is selectable and searchable. Encoding read as ${s.result.charset}" +
                        if (s.result.charsetConfident) "." else " (best guess — check for odd characters).",
                    color = if (s.result.charsetConfident) c.textTertiary else c.alert,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
                FidelityReport(s.result)
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_STREAM, s.uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Share PDF"))
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, c.accent),
                    ) { Text("Share", color = c.accent) }

                    OutlinedButton(
                        onClick = {
                            val view = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(s.uri, "application/pdf")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(view) }
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, c.border),
                    ) { Text("Open", color = c.textSecondary) }
                }
            }

            is Run.BatchDone -> DbCard {
                Text("Converted", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${s.converted} document${if (s.converted == 1) "" else "s"} · ${s.pages} pages",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (s.failed.isNotEmpty()) {
                    Text(
                        "Could not convert ${s.failed.size}: ${s.failed.take(5).joinToString()}",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            is Run.Failed -> DbCard {
                Text("Could not create the PDF", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(s.message, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }

            Run.Idle -> Unit
        }
    }
}

private fun queryName(context: android.content.Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull() ?: uri.lastPathSegment

/**
 * Spec V.3 — the fidelity report.
 *
 * The score is computed from what the parser could and could not represent, not
 * decorated after the fact. Showing "92%" and then listing the reasons is the
 * difference between a converter you can trust and one you have to check.
 */
@Composable
private fun FidelityReport(result: TextToPdfEngine.Result) {
    val c = db
    val good = result.fidelity >= 90
    val fair = result.fidelity in 80..89

    Column(Modifier.padding(top = 12.dp)) {
        result.pageSetup?.let { setup ->
            fun mm(points: Float) = (points / 72f * 25.4f).roundToInt()
            Text(
                "Page ${mm(setup.widthPt)} × ${mm(setup.heightPt)} mm · margins " +
                    "${mm(setup.marginLeftPt)}/${mm(setup.marginRightPt)}/" +
                    "${mm(setup.marginTopPt)}/${mm(setup.marginBottomPt)} mm — from the document",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(result.engine, color = c.textTertiary, style = MaterialTheme.typography.labelMedium)
            Text(
                "Fidelity ${result.fidelity}%",
                color = when {
                    good -> c.success
                    fair -> c.textSecondary
                    else -> c.alert
                },
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge,
            )
        }

        // Ten blocks, filled proportionally — readable at a glance without a chart.
        val filled = (result.fidelity / 10).coerceIn(0, 10)
        Text(
            "▓".repeat(filled) + "░".repeat(10 - filled),
            color = if (good) c.success else if (fair) c.textSecondary else c.alert,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 2.dp),
        )

        if (result.preserved.isNotEmpty()) {
            Text(
                "Preserved: ${result.preserved.joinToString(" · ")}",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (result.approximated.isNotEmpty()) {
            Text(
                "Approximated: ${result.approximated.joinToString(" · ")}",
                color = c.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (result.dropped.isNotEmpty()) {
            Text(
                "Not carried over: ${result.dropped.joinToString(" · ")}",
                color = c.alert,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (result.fidelity < 80) {
            Text(
                "A lot of this document could not be represented. The text is all here, " +
                    "but check it against the original before sending it anywhere.",
                color = c.alert,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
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
private fun ToggleRow(title: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    val c = db
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.padding(end = 12.dp)) {
            Text(title, color = c.textPrimary, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) {
                Text(detail, color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccent,
                checkedTrackColor = c.accent,
                uncheckedThumbColor = c.textTertiary,
                uncheckedTrackColor = c.surfaceAlt,
                uncheckedBorderColor = c.border,
            ),
        )
    }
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
