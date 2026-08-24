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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Handoff
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageBatch
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.HandoffOffer
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// Feature 12 — Compress PDF
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfCompressScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var sourceBytes by remember { mutableStateOf(0L) }
    var info by remember { mutableStateOf<PdfToolkit.Info?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    var options by remember { mutableStateOf(PdfCompress.Options()) }
    var estimate by remember { mutableStateOf<PdfCompress.Estimate?>(null) }
    var estimating by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var result by remember { mutableStateOf<PdfCompress.Result?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            sourceBytes = ImageBatch.sizeOf(context, uri)
            result = null
            failure = null
        }
    }

    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfToolkit.read(context, uri) }
            .onSuccess { info = it; openError = null }
            .onFailure { openError = it.message; info = null }
    }

    LaunchedEffect(source, options) {
        val uri = source ?: return@LaunchedEffect
        estimating = true
        delay(250)
        estimate = runCatching { PdfCompress.estimate(context, uri, options, sourceBytes) }.getOrNull()
        estimating = false
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            progress = 0 to (info?.pages ?: 1)
            failure = null
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    PdfCompress.compress(context, uri, null, options, out, sourceBytes) { done, total ->
                        progress = done to total
                    }
                } ?: error("Could not write the file")
            }.onSuccess {
                result = it
                Journal.recordSaved(context, "compress-pdf", target, info?.pages ?: 0)
                Handoff.offer(
                    target,
                    ImageBatch.displayName(context, target) ?: "document.pdf",
                    "compress-pdf",
                    Handoff.MIME_PDF,
                )
            }.onFailure { failure = it.message }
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
        HandoffOffer(
            accepts = "application/pdf",
            onAccept = { handedUri, handedName ->
                source = handedUri
                sourceName = handedName
            },
        )
        PdfDropzone(
            name = sourceName,
            subtitle = info?.let { "${it.pages} pages · ${formatBytes(sourceBytes)}" }
                ?: "Make a PDF smaller",
            onPick = { pick.launch(arrayOf("application/pdf")) },
        )

        openError?.let {
            DbCard {
                Text("Could not open", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (info != null) {
            DbCard {
                PdfLabel("Method")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfCompress.Mode.entries.forEach { mode ->
                        PdfChip(mode.label, options.mode == mode) { options = options.copy(mode = mode) }
                    }
                }

                if (options.mode == PdfCompress.Mode.LOSSLESS) {
                    Text(
                        "Rewrites the file and drops metadata and unused objects. Text stays " +
                            "text. Savings are usually small — often under 10% — but nothing " +
                            "is degraded.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                } else {
                    PdfLabel("Resolution")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfCompress.Dpi.entries.forEach { dpi ->
                            PdfChip(dpi.label, options.dpi == dpi) { options = options.copy(dpi = dpi) }
                        }
                    }
                    Text(
                        options.dpi.note,
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )

                    PdfLabel("JPEG quality — ${options.quality}")
                    Slider(
                        value = options.quality.toFloat(),
                        onValueChange = { options = options.copy(quality = it.roundToInt()) },
                        valueRange = 30f..95f,
                        colors = SliderDefaults.colors(
                            thumbColor = c.accent,
                            activeTrackColor = c.accent,
                            inactiveTrackColor = c.border,
                        ),
                    )

                    PdfToggle("Convert to greyscale", options.grayscale, "Smaller again, if colour does not matter") {
                        options = options.copy(grayscale = it)
                    }

                    Text(
                        "Rasterising turns every page into a picture. The file gets much " +
                            "smaller, and the text stops being text — it cannot be selected, " +
                            "searched or copied afterwards.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }

            DbCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Estimated size", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                    Text(
                        when {
                            estimating && estimate == null -> "measuring…"
                            estimate == null -> "—"
                            else -> "≈ ${formatBytes(estimate!!.bytes)}"
                        },
                        color = if (estimate == null) c.textTertiary else c.accentLight,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                estimate?.ratio?.let { ratio ->
                    Text(
                        "from ${formatBytes(sourceBytes)} · " +
                            if (ratio < 1f) "${((1 - ratio) * 100).roundToInt()}% smaller"
                            else "${((ratio - 1) * 100).roundToInt()}% larger",
                        color = if (ratio < 1f) c.textTertiary else c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    "Measured by rendering one page and scaling up, so it is a guide, not a " +
                        "promise — pages vary.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Button(
                onClick = {
                    save.launch("${sourceName?.substringBeforeLast('.') ?: "document"}-small.pdf")
                },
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
                Text(if (progress != null) "Compressing…" else "Compress and save", fontWeight = FontWeight.SemiBold)
            }
        }

        progress?.let { (done, total) ->
            ThinProgress(if (total == 0) 0f else done.toFloat() / total)
            Text("Page $done of $total", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }

        result?.let { r ->
            DbCard {
                Text("Compressed", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${formatBytes(r.sourceBytes)} → ${formatBytes(r.bytes)}" +
                        if (r.sourceBytes > 0) {
                            " · ${((1 - r.bytes.toFloat() / r.sourceBytes) * 100).roundToInt()}% smaller"
                        } else "",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (r.rasterised) {
                    Text(
                        "The text in this copy is now part of the images and can no longer be " +
                            "selected or searched. Keep the original if you need it.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (r.bytes > r.sourceBytes) {
                    Text(
                        "This came out larger than the original — the source was already well " +
                            "compressed. Use the original.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }

        failure?.let {
            DbCard {
                Text("Compression failed", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Feature 10 — PDF → Word
// ---------------------------------------------------------------------------

@Composable
fun PdfToWordScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<PdfToolkit.Info?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    var options by remember { mutableStateOf(PdfToWord.Options()) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<PdfToWord.Result?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            result = null
            failure = null
        }
    }

    LaunchedEffect(source, password) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfToolkit.read(context, uri, password.ifBlank { null }) }
            .onSuccess { info = it; openError = null }
            .onFailure { openError = it.message; info = null }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        ),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            failure = null
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    PdfToWord.convert(
                        context, uri, password.ifBlank { null }, options,
                        sourceName?.substringBeforeLast('.'), out,
                    )
                } ?: error("Could not write the file")
            }.onSuccess {
                result = it
                Journal.recordSaved(context, "pdf-to-word", target, info?.pages ?: 0)
            }.onFailure { failure = it.message }
            busy = false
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
        HandoffOffer(
            accepts = "application/pdf",
            onAccept = { handedUri, handedName ->
                source = handedUri
                sourceName = handedName
            },
        )
        PdfDropzone(
            name = sourceName,
            subtitle = info?.let { "${it.pages} pages" } ?: "Rebuild an editable Word document",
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
                PdfToggle(
                    "Detect headings",
                    options.detectHeadings,
                    "Lines set noticeably larger than the body become Heading 1–3",
                ) { options = options.copy(detectHeadings = it) }
                PdfToggle(
                    "Rejoin wrapped lines",
                    options.mergeLines,
                    "Turns visual lines back into paragraphs",
                ) { options = options.copy(mergeLines = it) }
                PdfToggle(
                    "Keep page breaks",
                    options.pageBreaks,
                    "Starts each PDF page on a new Word page",
                ) { options = options.copy(pageBreaks = it) }
            }

            DbCard {
                Text(
                    "This is reconstruction, not conversion",
                    color = c.textSecondary,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "A PDF has no paragraphs or headings — only glyphs at coordinates. " +
                        "Draftbench clusters text sizes to guess the structure. Expect to " +
                        "tidy up. Images, tables and columns are not carried over.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Button(
                onClick = { save.launch("${sourceName?.substringBeforeLast('.') ?: "document"}.docx") },
                enabled = !busy,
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
                Text(if (busy) "Converting…" else "Convert to Word", fontWeight = FontWeight.SemiBold)
            }
        }

        result?.let { r ->
            DbCard {
                if (r.isImageOnly) {
                    Text("No text to convert", color = c.alert, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Every page of this PDF is an image. Draftbench has no OCR, so there " +
                            "is nothing it can turn into Word text.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    Text("Converted", color = c.success, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${r.paragraphs} paragraphs · ${r.headings} headings · " +
                            "body text detected at ${r.bodySizePt.roundToInt()} pt",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Confidence", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "${r.confidence}%",
                            color = when {
                                r.confidence >= 85 -> c.success
                                r.confidence >= 60 -> c.textSecondary
                                else -> c.alert
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (r.pagesWithText < r.pages) {
                        Text(
                            "${r.pages - r.pagesWithText} page(s) had no text and are missing " +
                                "from the Word file.",
                            color = c.alert,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }

        failure?.let {
            DbCard {
                Text("Conversion failed", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
