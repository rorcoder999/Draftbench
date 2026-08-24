package com.draftbench.tools.crop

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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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

/**
 * Feature 22 — Crop & Aspect.
 *
 * Positioning is by slider rather than by dragging handles. Sliders are precise,
 * work with a screen reader, and cannot be lost under a fingertip — and unlike a
 * drag they report their exact value, which matters for ID photos.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CropScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var dimensions by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }

    var ratio by remember { mutableStateOf(CropEngine.Ratio.FREE) }
    var idPreset by remember { mutableStateOf(CropEngine.IdPreset.NONE) }
    var window by remember { mutableStateOf(CropEngine.Window()) }
    var dpi by remember { mutableStateOf(300) }
    var saved by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            dimensions = ImageEngine.probe(context, uri)
            window = CropEngine.Window()
            saved = null
            error = null
        }
    }

    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        preview = runCatching {
            withContext(Dispatchers.Default) { ImageEngine.decode(context, uri, 900).asImageBitmap() }
        }.getOrNull()
    }

    val effectiveAspect = when {
        idPreset != CropEngine.IdPreset.NONE -> idPreset.aspect
        else -> ratio.value
    }

    val cropRect = remember(dimensions, window, effectiveAspect) {
        dimensions?.let { (w, h) -> CropEngine.resolve(w, h, window, effectiveAspect) }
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
                    val rect = CropEngine.resolve(full.width, full.height, window, effectiveAspect)
                    val exact = if (idPreset != CropEngine.IdPreset.NONE) idPreset.pixels(dpi) else null
                    val cropped = CropEngine.crop(full, rect, exact)
                    val outcome = context.contentResolver.openOutputStream(target)?.use { out ->
                        ImageEngine.encode(
                            cropped,
                            ImageEngine.Encoding(format = ImageEngine.OutFormat.JPEG, quality = 95),
                            out,
                        )
                    } ?: error("Could not write the file")
                    full.recycle()
                    cropped.recycle()
                    outcome
                }
            }.onSuccess { saved = "Saved ${it.width} × ${it.height}" }
                .onFailure { error = it.message ?: "Crop failed" }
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
                    dimensions?.let { "${it.first} × ${it.second}" } ?: "One image at a time",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        // Live preview with the crop rectangle drawn over it.
        preview?.let { bmp ->
            val imageAspect = bmp.width.toFloat() / bmp.height
            DbCard {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(imageAspect)
                        .clip(RoundedCornerShape(10.dp)),
                ) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Crop preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        val dims = dimensions ?: return@Canvas
                        val rect = CropEngine.resolve(dims.first, dims.second, window, effectiveAspect)
                        val sx = size.width / dims.first
                        val sy = size.height / dims.second
                        val left = rect.left * sx
                        val top = rect.top * sy
                        val w = rect.width() * sx
                        val h = rect.height() * sy

                        // Dim what is being discarded rather than outlining what is kept:
                        // it reads faster, especially on a small preview.
                        val shade = Color(0f, 0f, 0f, 0.55f)
                        drawRect(shade, Offset(0f, 0f), Size(size.width, top))
                        drawRect(shade, Offset(0f, top + h), Size(size.width, size.height - top - h))
                        drawRect(shade, Offset(0f, top), Size(left, h))
                        drawRect(shade, Offset(left + w, top), Size(size.width - left - w, h))

                        drawRect(
                            color = Color(0xFF7CA5F6),
                            topLeft = Offset(left, top),
                            size = Size(w, h),
                            style = Stroke(width = 2f),
                        )
                        // Thirds guides inside the keep area.
                        val third = Color(1f, 1f, 1f, 0.28f)
                        for (i in 1..2) {
                            drawLine(
                                third,
                                Offset(left + w * i / 3f, top),
                                Offset(left + w * i / 3f, top + h),
                                strokeWidth = 1f,
                            )
                            drawLine(
                                third,
                                Offset(left, top + h * i / 3f),
                                Offset(left + w, top + h * i / 3f),
                                strokeWidth = 1f,
                            )
                        }
                    }
                }
                cropRect?.let { r ->
                    Text(
                        "Crop ${r.width()} × ${r.height()} px" +
                            if (idPreset != CropEngine.IdPreset.NONE) {
                                " → output ${idPreset.pixels(dpi).first} × ${idPreset.pixels(dpi).second}"
                            } else "",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }

        DbCard {
            Label("Aspect")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CropEngine.Ratio.entries.forEach { r ->
                    Chip(r.label, ratio == r && idPreset == CropEngine.IdPreset.NONE) {
                        ratio = r
                        idPreset = CropEngine.IdPreset.NONE
                    }
                }
            }

            Label("ID photo")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CropEngine.IdPreset.entries.forEach { p ->
                    Chip(p.label, idPreset == p) { idPreset = p }
                }
            }
            if (idPreset != CropEngine.IdPreset.NONE) {
                Label("Print resolution — $dpi dpi")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(300, 600).forEach { d -> Chip("$d dpi", dpi == d) { dpi = d } }
                }
                Text(
                    "Output is fixed to the exact pixel count for that size, which is what " +
                        "photo counters and passport uploads check first.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            Label("Size — ${(window.scale * 100).roundToInt()}%")
            Slider(
                value = window.scale,
                onValueChange = { window = window.copy(scale = it) },
                valueRange = 0.05f..1f,
                colors = sliderColors(),
            )

            Label("Horizontal position")
            Slider(
                value = window.centerX,
                onValueChange = { window = window.copy(centerX = it) },
                valueRange = 0f..1f,
                colors = sliderColors(),
            )

            Label("Vertical position")
            Slider(
                value = window.centerY,
                onValueChange = { window = window.copy(centerY = it) },
                valueRange = 0f..1f,
                colors = sliderColors(),
            )

            Text(
                "Centre",
                color = c.accent,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .clickable { window = window.copy(centerX = 0.5f, centerY = 0.5f) },
            )
        }

        Button(
            onClick = {
                val base = sourceName?.substringBeforeLast('.') ?: "crop"
                save.launch("$base-cropped.jpg")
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
            Text("Crop and save", fontWeight = FontWeight.SemiBold)
        }

        saved?.let {
            DbCard {
                Text("Cropped", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        error?.let {
            DbCard {
                Text("Crop failed", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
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
