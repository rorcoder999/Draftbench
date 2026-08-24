package com.draftbench.tools.image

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.draftbench.data.Journal
import com.draftbench.tools.pdf.PdfChip
import com.draftbench.tools.pdf.PdfField
import com.draftbench.tools.pdf.PdfToggle
import com.draftbench.tools.rename.RenameEngine
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/**
 * Feature 32 — Batch Image Operations.
 *
 * Several transformations applied in one pass, with renaming, over any number of
 * files. The other image tools each do one thing well; this exists for the case
 * where running them one after another would mean decoding and re-encoding the
 * same photographs four times over.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchOpsScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var images by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var transform by remember { mutableStateOf(ImageEngine.Transform()) }
    var encoding by remember { mutableStateOf(ImageEngine.Encoding()) }
    var pattern by remember { mutableStateOf("{name}") }
    var useResize by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var report by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            images = images + uris
            report = null
        }
    }

    val run = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        scope.launch {
            progress = 0 to images.size
            runCatching {
                withContext(Dispatchers.Default) {
                    val folder = DocumentFile.fromTreeUri(context, tree)
                        ?: error("That folder is not writable")

                    val effective = transform.copy(
                        resizeMode = if (useResize) transform.resizeMode else null,
                    )
                    var written = 0
                    var failed = 0
                    var bytes = 0L

                    images.forEachIndexed { index, uri ->
                        coroutineContext.ensureActive()
                        progress = index to images.size

                        val original = ImageBatch.displayName(context, uri) ?: "image"
                        val base = original.substringBeforeLast('.', original)
                        val name = RenameEngine.plan(
                            listOf(RenameEngine.Entry(original, 0L, 0L)),
                            "batch",
                            RenameEngine.Options(pattern = pattern, startAt = index + 1),
                        ).firstOrNull()?.to?.substringBeforeLast('.', base) ?: base

                        runCatching {
                            val target = folder.createFile(
                                encoding.format.mime,
                                "$name.${encoding.format.ext}",
                            ) ?: error("Could not create $name")

                            val decoded = ImageEngine.decode(context, uri, null)
                            val processed = ImageEngine.transform(context, uri, decoded, effective)
                            val outcome = context.contentResolver.openOutputStream(target.uri)
                                ?.use { out -> ImageEngine.encode(processed, encoding, out) }
                                ?: error("Could not write $name")
                            if (!processed.isRecycled) processed.recycle()
                            outcome.bytes
                        }.onSuccess { written++; bytes += it }
                            .onFailure { failed++ }
                    }
                    progress = images.size to images.size
                    Journal.record(context, "batch-image", "$written images", bytes)
                    Triple(written, failed, bytes)
                }
            }.onSuccess { (written, failed, bytes) ->
                report = "Processed $written of ${images.size}" +
                    (if (failed > 0) ", $failed failed" else "") +
                    " · ${formatBytes(bytes)} written"
            }.onFailure { report = "Failed: ${it.message}" }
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
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (images.isEmpty()) 148.dp else 84.dp)
                .border(1.dp, if (images.isEmpty()) c.accentMuted else c.border, RoundedCornerShape(16.dp))
                .background(c.surface, RoundedCornerShape(16.dp))
                .clickable { pick.launch(arrayOf("image/*")) },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (images.isEmpty()) "Tap to choose images" else "${images.size} images",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "Every step below runs in one pass over each file",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        DbCard {
            PdfToggle("Resize", useResize, "Cap the longest edge") { useResize = it }
            if (useResize) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(800, 1280, 1920, 2560).forEach { px ->
                        PdfChip("$px px", transform.longestEdge == px) {
                            transform = transform.copy(
                                resizeMode = ImageEngine.ResizeMode.LONGEST_EDGE,
                                longestEdge = px,
                            )
                        }
                    }
                }
            }

            Label("Rotate")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 90, 180, 270).forEach { deg ->
                    PdfChip("$deg°", transform.rotationDegrees == deg) {
                        transform = transform.copy(rotationDegrees = deg)
                    }
                }
            }

            Label("Look")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImageFilters.Lut.entries.forEach { lut ->
                    PdfChip(lut.label, transform.lut == lut) { transform = transform.copy(lut = lut) }
                }
            }

            Label("Clean up")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImageEngine.ScanStyle.entries.forEach { style ->
                    PdfChip(style.label, transform.scan.style == style) {
                        transform = transform.copy(scan = transform.scan.copy(style = style))
                    }
                }
            }

            Label("Brightness — ${transform.adjustments.brightness.roundToInt()}")
            Slider(
                value = transform.adjustments.brightness,
                onValueChange = {
                    transform = transform.copy(adjustments = transform.adjustments.copy(brightness = it))
                },
                valueRange = -100f..100f,
                colors = sliderColors(),
            )
            Label("Contrast — ${transform.adjustments.contrast.roundToInt()}")
            Slider(
                value = transform.adjustments.contrast,
                onValueChange = {
                    transform = transform.copy(adjustments = transform.adjustments.copy(contrast = it))
                },
                valueRange = -100f..100f,
                colors = sliderColors(),
            )
        }

        DbCard {
            Label("Output format")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImageEngine.OutFormat.entries.forEach { format ->
                    PdfChip(format.label, encoding.format == format) {
                        encoding = encoding.copy(format = format)
                    }
                }
            }
            if (encoding.format.lossy) {
                Label("Quality — ${encoding.quality}")
                Slider(
                    value = encoding.quality.toFloat(),
                    onValueChange = { encoding = encoding.copy(quality = it.roundToInt()) },
                    valueRange = 30f..100f,
                    colors = sliderColors(),
                )
            }

            Label("Rename pattern")
            PdfField(pattern, "{name}") { pattern = it }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                listOf("{name}", "{n}", "{nn}", "{date}").forEach { token ->
                    Text(
                        token,
                        color = c.accent,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .background(c.surfaceAlt, RoundedCornerShape(6.dp))
                            .clickable { pattern += token }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        Button(
            onClick = { run.launch(null) },
            enabled = images.isNotEmpty() && progress == null,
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
                if (progress != null) "Processing…" else "Choose a folder and run",
                fontWeight = FontWeight.SemiBold,
            )
        }

        progress?.let { (done, total) ->
            ThinProgress(if (total == 0) 0f else done.toFloat() / total)
            Text("$done of $total", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }

        report?.let {
            DbCard {
                Text(
                    it,
                    color = if (it.startsWith("Failed")) c.alert else c.success,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Originals are untouched — every result is a new file in the folder you chose.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = db.accent,
    activeTrackColor = db.accent,
    inactiveTrackColor = db.border,
)

@Composable
private fun Label(text: String) {
    Text(
        text,
        color = db.textSecondary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
    )
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
