package com.draftbench.tools.imagestopdf

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private sealed interface RunState {
    data object Idle : RunState
    data class Running(val done: Int, val total: Int) : RunState
    data class Done(val uri: Uri, val result: ImagesToPdfEngine.Result) : RunState
    data class Failed(val message: String) : RunState
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImagesToPdfScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var images by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var options by remember { mutableStateOf(ImagesToPdfEngine.Options()) }
    var state by remember { mutableStateOf<RunState>(RunState.Idle) }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            images = images + uris
            state = RunState.Idle
        }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        scope.launch {
            state = RunState.Running(0, images.size)
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    ImagesToPdfEngine.convert(context, images, options, out) { done, total ->
                        state = RunState.Running(done, total)
                    }
                } ?: error("Could not open the destination file")
            }.onSuccess { result ->
                state = RunState.Done(target, result)
            }.onFailure { e ->
                state = RunState.Failed(e.message ?: e::class.simpleName ?: "Conversion failed")
            }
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
        // ---- Dropzone -------------------------------------------------------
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
                    if (images.isEmpty()) "Tap to choose images" else "Add more images",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (images.isEmpty()) "JPG, PNG, WebP, HEIC — they stay on this device"
                    else "${images.size} selected",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (images.isNotEmpty()) {
            PageOrderEditor(
                images = images,
                onReorder = { images = it; state = RunState.Idle },
                onClear = { images = emptyList(); state = RunState.Idle },
            )
        }

        // ---- Options --------------------------------------------------------
        DbCard {
            OptionLabel("Page size")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImagesToPdfEngine.PageSize.entries.forEach { size ->
                    Chip(size.label, options.pageSize == size) { options = options.copy(pageSize = size) }
                }
            }

            OptionLabel("Orientation")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImagesToPdfEngine.Orientation.entries.forEach { o ->
                    Chip(o.label, options.orientation == o) { options = options.copy(orientation = o) }
                }
            }

            OptionLabel("Quality")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImagesToPdfEngine.Quality.entries.forEach { q ->
                    Chip("${q.label} · ${q.dpi} dpi", options.quality == q) { options = options.copy(quality = q) }
                }
            }

            OptionLabel("Fit")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImagesToPdfEngine.Fit.entries.forEach { f ->
                    Chip(f.label, options.fit == f) { options = options.copy(fit = f) }
                }
            }

            OptionLabel("Margin — ${options.marginPt.roundToInt()} pt")
            Slider(
                value = options.marginPt,
                onValueChange = { options = options.copy(marginPt = it) },
                valueRange = 0f..72f,
                steps = 11,
                colors = SliderDefaults.colors(
                    thumbColor = c.accent,
                    activeTrackColor = c.accent,
                    inactiveTrackColor = c.border,
                ),
            )
        }

        // ---- Run ------------------------------------------------------------
        val running = state is RunState.Running
        Button(
            onClick = {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                save.launch("draftbench-$stamp.pdf")
            },
            enabled = images.isNotEmpty() && !running,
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
            Text(if (running) "Working…" else "Create PDF", fontWeight = FontWeight.SemiBold)
        }

        when (val s = state) {
            is RunState.Running -> {
                ThinProgress(if (s.total == 0) 0f else s.done.toFloat() / s.total)
                Text(
                    "Page ${s.done + 1} of ${s.total}",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            is RunState.Done -> DbCard {
                Text("PDF created", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${s.result.pages} page${if (s.result.pages == 1) "" else "s"} · ${formatBytes(s.result.bytes)}",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (s.result.skipped.isNotEmpty()) {
                    Text(
                        "Skipped ${s.result.skipped.size} unreadable file(s): ${s.result.skipped.joinToString()}",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Row(
                    Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                    ) {
                        Text("Share", color = c.accent)
                    }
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
                    ) {
                        Text("Open", color = c.textSecondary)
                    }
                }
            }

            is RunState.Failed -> DbCard {
                Text("Could not create the PDF", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(s.message, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }

            RunState.Idle -> Unit
        }
    }
}

@Composable
private fun OptionLabel(text: String) {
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
