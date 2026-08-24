package com.draftbench.tools.background

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.tools.image.ImageFilters
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Feature 29 — Background Removal, the classical way.
 *
 * Colour-range keying seeded from the image's corners. Honest about its range: a
 * product shot on white is a one-slider job, a person in a cluttered room is not
 * something this can do. The spec's GrabCut route needs OpenCV, which is not in
 * this build yet — so rather than pretend, the UI says what it is good at and
 * shows how much it removed before you commit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackgroundRemovalScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<Bitmap?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var removedFraction by remember { mutableFloatStateOf(0f) }

    var tolerance by remember { mutableIntStateOf(48) }
    var feather by remember { mutableIntStateOf(24) }
    var replacement by remember { mutableStateOf<Int?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            saved = null
        }
    }

    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        working = withContext(Dispatchers.Default) {
            runCatching { ImageEngine.decode(context, uri, 720) }.getOrNull()
        }
    }

    // Debounced so dragging the tolerance slider does not re-key on every frame.
    LaunchedEffect(working, tolerance, feather, replacement) {
        val base = working ?: return@LaunchedEffect
        busy = true
        delay(200)
        val result = withContext(Dispatchers.Default) {
            ImageFilters.removeBackground(base, tolerance, feather, replacement, null)
        }
        preview = result.bitmap.asImageBitmap()
        removedFraction = result.removedFraction
        busy = false
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    val full = ImageEngine.decode(context, uri, null)
                    val keyed = ImageFilters.removeBackground(full, tolerance, feather, replacement, null)
                    val outcome = context.contentResolver.openOutputStream(target)?.use { out ->
                        // PNG always: JPEG has no alpha, so a cut-out saved as JPEG
                        // comes back with a black background.
                        ImageEngine.encode(
                            keyed.bitmap,
                            ImageEngine.Encoding(format = ImageEngine.OutFormat.PNG),
                            out,
                        )
                    } ?: error("Could not write the file")
                    full.recycle()
                    keyed.bitmap.recycle()
                    outcome
                }
            }.onSuccess { saved = "Saved ${it.width} × ${it.height} PNG" }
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
                    "Works best on a plain or studio background",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        preview?.let { bmp ->
            DbCard {
                // A checkerboard would be nicer, but a flat mid-tone is enough to
                // show where the transparency is against both light and dark subjects.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(bmp.width.toFloat() / bmp.height)
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.surfaceAlt),
                ) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Cut-out preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Text(
                    when {
                        busy -> "Working…"
                        removedFraction < 0.02f ->
                            "Almost nothing was removed — raise the tolerance."
                        removedFraction > 0.92f ->
                            "Nearly the whole image was removed — lower the tolerance."
                        else -> "${(removedFraction * 100).roundToInt()}% of the image removed"
                    },
                    color = when {
                        busy -> c.textTertiary
                        removedFraction < 0.02f || removedFraction > 0.92f -> c.alert
                        else -> c.textSecondary
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        DbCard {
            Label("Tolerance — $tolerance")
            Slider(
                value = tolerance.toFloat(),
                onValueChange = { tolerance = it.roundToInt() },
                valueRange = 5f..200f,
                colors = sliderColors(),
            )
            Text(
                "How far a colour can be from the background and still count as background.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )

            Label("Edge softness — $feather")
            Slider(
                value = feather.toFloat(),
                onValueChange = { feather = it.roundToInt() },
                valueRange = 0f..80f,
                colors = sliderColors(),
            )
            Text(
                "Fades the boundary so the cut-out does not look stencilled.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )

            Label("Replace with")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Transparent", replacement == null) { replacement = null }
                listOf(
                    "White" to 0xFFFFFFFF.toInt(),
                    "Black" to 0xFF000000.toInt(),
                    "Grey" to 0xFFECEFF3.toInt(),
                    "Blue" to 0xFF5B8DEF.toInt(),
                ).forEach { (name, colour) ->
                    Chip(name, replacement == colour) { replacement = colour }
                }
            }
        }

        Button(
            onClick = {
                val base = sourceName?.substringBeforeLast('.') ?: "cutout"
                save.launch("$base-cutout.png")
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
            Text("Save as PNG", fontWeight = FontWeight.SemiBold)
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
