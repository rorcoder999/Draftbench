package com.draftbench.tools.pdf

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Feature 13 — Watermark, stamps and page numbers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfWatermarkScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<PdfToolkit.Info?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var spec by remember { mutableStateOf(PdfToolkit.WatermarkSpec()) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var result by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            result = null
        }
    }

    LaunchedEffect(source, password) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfToolkit.read(context, uri, password.ifBlank { null }) }
            .onSuccess { info = it; error = null }
            .onFailure { error = it.message; info = null }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            progress = 0 to (info?.pages ?: 1)
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    PdfToolkit.watermark(context, uri, password.ifBlank { null }, spec, out) { done, total ->
                        progress = done to total
                    }
                } ?: error("Could not write the file")
            }.onSuccess {
                result = "Stamped $it pages"
                Journal.recordSaved(context, "watermark", target, it)
                Handoff.offer(
                    target,
                    ImageBatch.displayName(context, target) ?: "document.pdf",
                    "watermark",
                    Handoff.MIME_PDF,
                )
            }.onFailure { result = "Failed: ${it.message}" }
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
            subtitle = info?.let { "${it.pages} pages" } ?: "Stamp text and page numbers",
            onPick = { pick.launch(arrayOf("application/pdf")) },
        )

        error?.let {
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
                PdfLabel("Watermark text")
                PdfField(spec.text, "DRAFT — leave blank for page numbers only") {
                    spec = spec.copy(text = it)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    listOf("DRAFT", "CONFIDENTIAL", "COPY", "SAMPLE", "DO NOT COPY").forEach { preset ->
                        PdfChip(preset, spec.text == preset) { spec = spec.copy(text = preset) }
                    }
                }

                PdfLabel("Placement")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfToolkit.Placement.entries.forEach { placement ->
                        PdfChip(placement.label, spec.placement == placement) {
                            spec = spec.copy(placement = placement)
                        }
                    }
                }

                PdfLabel("Opacity — ${(spec.opacity * 100).roundToInt()}%")
                Slider(
                    value = spec.opacity,
                    onValueChange = { spec = spec.copy(opacity = it) },
                    valueRange = 0.03f..1f,
                    colors = sliderColors(),
                )

                PdfLabel("Size — ${spec.sizePt.roundToInt()} pt")
                Slider(
                    value = spec.sizePt,
                    onValueChange = { spec = spec.copy(sizePt = it) },
                    valueRange = 12f..160f,
                    colors = sliderColors(),
                )

                PdfLabel("Colour")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Black" to 0xFF000000.toInt(),
                        "Grey" to 0xFF808080.toInt(),
                        "Red" to 0xFFD32F2F.toInt(),
                        "Blue" to 0xFF3D5FA8.toInt(),
                    ).forEach { (name, colour) ->
                        PdfChip(name, spec.colorRgb == colour) { spec = spec.copy(colorRgb = colour) }
                    }
                }

                PdfToggle("Skip the first page", spec.skipFirstPage) {
                    spec = spec.copy(skipFirstPage = it)
                }
            }

            DbCard {
                PdfToggle("Add page numbers", spec.pageNumbers) { spec = spec.copy(pageNumbers = it) }
                if (spec.pageNumbers) {
                    PdfLabel("Format")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfToolkit.NumberFormat.entries.forEach { format ->
                            PdfChip(format.label, spec.numberFormat == format) {
                                spec = spec.copy(numberFormat = format)
                            }
                        }
                    }
                    Text(
                        "Numbers are drawn at full opacity at the foot of the page — they are " +
                            "content, not decoration.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            DbCard {
                Text(
                    "A watermark is a visual mark, not protection",
                    color = c.textSecondary,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "It is drawn in a layer above the page, so anything that understands PDF " +
                        "can remove it. Use PDF Encryption if you need to restrict what people " +
                        "can do with the file.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Button(
                onClick = {
                    save.launch("${sourceName?.substringBeforeLast('.') ?: "document"}-stamped.pdf")
                },
                enabled = (spec.text.isNotBlank() || spec.pageNumbers) && progress == null,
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
                Text(if (progress != null) "Stamping…" else "Apply and save", fontWeight = FontWeight.SemiBold)
            }
        }

        progress?.let { (done, total) ->
            ThinProgress(if (total == 0) 0f else done.toFloat() / total)
        }

        result?.let {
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

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = db.accent,
    activeTrackColor = db.accent,
    inactiveTrackColor = db.border,
)
