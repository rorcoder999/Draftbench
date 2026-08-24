package com.draftbench.tools.collage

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.image.ImageEngine
import com.draftbench.tools.imagestopdf.PageOrderEditor
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private sealed interface Run {
    data object Idle : Run
    data class Working(val done: Int, val total: Int) : Run
    data class Done(val result: CollageEngine.Result) : Run
    data class Failed(val message: String) : Run
}

/** Feature 42 — Collage & Grid. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollageScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var images by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var options by remember { mutableStateOf(CollageEngine.Options()) }
    var state by remember { mutableStateOf<Run>(Run.Idle) }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            images = images + uris
            state = Run.Idle
        }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(options.format.mime),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        scope.launch {
            state = Run.Working(0, minOf(images.size, options.layout.capacity))
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    CollageEngine.build(context, images, options, out) { done, total ->
                        state = Run.Working(done, total)
                    }
                } ?: error("Could not open the destination file")
            }.onSuccess { state = Run.Done(it) }
                .onFailure { state = Run.Failed(it.message ?: "Failed") }
        }
    }

    val capacity = options.layout.capacity
    val canvas = remember(options) { CollageEngine.canvasSize(options) }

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
                    if (images.isEmpty()) "Tap to choose images" else "Add more images",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (images.isEmpty()) "They fill the grid in the order shown"
                    else "${images.size} chosen · this layout holds $capacity",
                    color = if (images.size > capacity) c.alert else c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (images.size > capacity) {
            DbCard {
                Text(
                    "${images.size - capacity} image${if (images.size - capacity == 1) "" else "s"} " +
                        "will not fit",
                    color = c.alert,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "A ${options.layout.label} grid holds $capacity. Pick a bigger layout or remove some — " +
                        "the extras are ignored, not squeezed in.",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (images.isNotEmpty()) {
            // Same editor as Images → PDF: order decides which cell each one lands in.
            PageOrderEditor(
                images = images,
                onReorder = { images = it; state = Run.Idle },
                onClear = { images = emptyList(); state = Run.Idle },
            )
        }

        DbCard {
            Label("Layout")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CollageEngine.Layout.entries.forEach { l ->
                    Chip("${l.label} · ${l.capacity}", options.layout == l) {
                        options = options.copy(layout = l)
                    }
                }
            }

            Label("Long edge — ${options.longEdgePx} px")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1080, 1600, 2048, 3000).forEach { px ->
                    Chip("$px", options.longEdgePx == px) { options = options.copy(longEdgePx = px) }
                }
            }
            Text(
                "Output ${canvas.first} × ${canvas.second}",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )

            Label("Spacing — ${options.spacingPx} px")
            Slider(
                value = options.spacingPx.toFloat(),
                onValueChange = { options = options.copy(spacingPx = it.roundToInt()) },
                valueRange = 0f..80f,
                colors = sliderColors(),
            )

            Label("Outer margin — ${options.outerPaddingPx} px")
            Slider(
                value = options.outerPaddingPx.toFloat(),
                onValueChange = { options = options.copy(outerPaddingPx = it.roundToInt()) },
                valueRange = 0f..120f,
                colors = sliderColors(),
            )

            Label("Corner rounding — ${options.cornerRadiusPx} px")
            Slider(
                value = options.cornerRadiusPx.toFloat(),
                onValueChange = { options = options.copy(cornerRadiusPx = it.roundToInt()) },
                valueRange = 0f..64f,
                colors = sliderColors(),
            )

            Label("Background")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "White" to 0xFFFFFFFF.toInt(),
                    "Black" to 0xFF000000.toInt(),
                    "Paper" to 0xFFECEFF3.toInt(),
                    "Navy" to 0xFF0F1520.toInt(),
                ).forEach { (name, colour) ->
                    Chip(name, options.background == colour) { options = options.copy(background = colour) }
                }
            }

            Label("Format")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImageEngine.OutFormat.entries.forEach { f ->
                    Chip(f.label, options.format == f) { options = options.copy(format = f) }
                }
            }
        }

        val working = state is Run.Working
        Button(
            onClick = { save.launch("collage-${System.currentTimeMillis() / 1000}.${options.format.ext}") },
            enabled = images.isNotEmpty() && !working,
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
            Text(if (working) "Composing…" else "Create collage", fontWeight = FontWeight.SemiBold)
        }

        when (val s = state) {
            is Run.Working -> ThinProgress(if (s.total == 0) 0f else s.done.toFloat() / s.total)

            is Run.Done -> DbCard {
                Text("Collage created", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${s.result.width} × ${s.result.height} · ${s.result.used} images · " +
                        if (s.result.bytes >= 1_048_576) "%.1f MB".format(s.result.bytes / 1_048_576.0)
                        else "%.0f KB".format(s.result.bytes / 1024.0),
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            is Run.Failed -> DbCard {
                Text("Could not create the collage", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(s.message, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }

            Run.Idle -> Unit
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
