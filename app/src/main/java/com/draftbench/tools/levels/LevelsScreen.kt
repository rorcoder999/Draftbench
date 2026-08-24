package com.draftbench.tools.levels

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Feature 34 — Histogram & Levels. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LevelsScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<Bitmap?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var histogram by remember { mutableStateOf<LevelsEngine.Histogram?>(null) }
    var samples by remember { mutableStateOf(0) }
    var levels by remember { mutableStateOf(LevelsEngine.Levels()) }
    var channel by remember { mutableStateOf("Luma") }
    var saved by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            levels = LevelsEngine.Levels()
            saved = null
        }
    }

    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        withContext(Dispatchers.Default) {
            val bmp = runCatching { ImageEngine.decode(context, uri, 720) }.getOrNull()
            if (bmp != null) {
                working = bmp
                histogram = LevelsEngine.analyse(bmp)
                samples = bmp.width * bmp.height
            }
        }
    }

    // Re-render the proxy whenever the sliders move, so what you see is the
    // actual arithmetic rather than an approximation of it.
    LaunchedEffect(working, levels) {
        val base = working ?: return@LaunchedEffect
        preview = withContext(Dispatchers.Default) {
            val adjusted = LevelsEngine.apply(base, levels)
            val bitmap = adjusted.asImageBitmap()
            bitmap
        }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/jpeg"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    val full = ImageEngine.decode(context, uri, null)
                    val adjusted = LevelsEngine.apply(full, levels)
                    val outcome = context.contentResolver.openOutputStream(target)?.use { out ->
                        ImageEngine.encode(
                            adjusted,
                            ImageEngine.Encoding(format = ImageEngine.OutFormat.JPEG, quality = 94),
                            out,
                        )
                    } ?: error("Could not write the file")
                    if (adjusted != full) adjusted.recycle()
                    full.recycle()
                    outcome
                }
            }.onSuccess { saved = "Saved ${it.width} × ${it.height}" }
                .onFailure { saved = "Failed: ${it.message}" }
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
                .height(if (source == null) 148.dp else 84.dp)
                .border(1.dp, if (source == null) c.accentMuted else c.border, RoundedCornerShape(16.dp))
                .background(c.surface, RoundedCornerShape(16.dp))
                .clickable { pick.launch(arrayOf("image/*")) },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    sourceName ?: "Tap to choose an image",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "Histogram, black and white points, gamma",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        preview?.let { bmp ->
            DbCard {
                Image(
                    bitmap = bmp,
                    contentDescription = "Adjusted preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(bmp.width.toFloat() / bmp.height)
                        .clip(RoundedCornerShape(10.dp)),
                )
            }
        }

        histogram?.let { h ->
            DbCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Histogram", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Auto",
                        color = c.accent,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable {
                            levels = LevelsEngine.suggest(h, samples)
                        },
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    listOf("Luma", "Red", "Green", "Blue").forEach { ch ->
                        Chip(ch, channel == ch) { channel = ch }
                    }
                }

                val data = when (channel) {
                    "Red" -> h.red
                    "Green" -> h.green
                    "Blue" -> h.blue
                    else -> h.luma
                }
                val tint = when (channel) {
                    "Red" -> Color(0xFFE0705A)
                    "Green" -> Color(0xFF4CC38A)
                    "Blue" -> Color(0xFF5B8DEF)
                    else -> Color(0xFF8B9AB5)
                }

                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .padding(top = 10.dp),
                ) {
                    val barWidth = size.width / 256f
                    for (v in 0..255) {
                        val magnitude = (data[v].toFloat() / h.peak).coerceIn(0f, 1f)
                        val barHeight = magnitude * size.height
                        drawRect(
                            color = tint.copy(alpha = 0.85f),
                            topLeft = Offset(v * barWidth, size.height - barHeight),
                            size = androidx.compose.ui.geometry.Size(barWidth + 0.6f, barHeight),
                        )
                    }
                    // Where the black and white points currently sit.
                    val bp = levels.blackPoint / 255f * size.width
                    val wp = levels.whitePoint / 255f * size.width
                    drawLine(Color(0xFFE8EEF8), Offset(bp, 0f), Offset(bp, size.height), strokeWidth = 2f)
                    drawLine(Color(0xFFE8EEF8), Offset(wp, 0f), Offset(wp, size.height), strokeWidth = 2f)
                }

                Label("Black point — ${levels.blackPoint}")
                Slider(
                    value = levels.blackPoint.toFloat(),
                    onValueChange = {
                        levels = levels.copy(blackPoint = it.roundToInt().coerceAtMost(levels.whitePoint - 1))
                    },
                    valueRange = 0f..254f,
                    colors = sliderColors(),
                )

                Label("White point — ${levels.whitePoint}")
                Slider(
                    value = levels.whitePoint.toFloat(),
                    onValueChange = {
                        levels = levels.copy(whitePoint = it.roundToInt().coerceAtLeast(levels.blackPoint + 1))
                    },
                    valueRange = 1f..255f,
                    colors = sliderColors(),
                )

                Label("Gamma — ${"%.2f".format(levels.gamma)}")
                Slider(
                    value = levels.gamma,
                    onValueChange = { levels = levels.copy(gamma = it) },
                    valueRange = 0.2f..3f,
                    colors = sliderColors(),
                )

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Gamma below 1 lifts the shadows without blowing the highlights.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Reset",
                        color = c.accent,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable { levels = LevelsEngine.Levels() },
                    )
                }
            }
        }

        Button(
            onClick = {
                val base = sourceName?.substringBeforeLast('.') ?: "levels"
                save.launch("$base-levels.jpg")
            },
            enabled = source != null,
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
            Text("Apply and save", fontWeight = FontWeight.SemiBold)
        }

        saved?.let {
            DbCard { Text(it, color = c.success, style = MaterialTheme.typography.bodyMedium) }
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
