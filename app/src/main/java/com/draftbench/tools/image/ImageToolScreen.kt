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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class ImageToolMode(val title: String, val suffix: String, val journalId: String) {
    RESIZE("Resize & Scale", "-resized", "resize"),
    ROTATE("Rotate & Flip", "-rotated", "rotate"),
    CONVERT("Format Conversion", "", "convert"),
    COMPRESS("Compress Image", "-compressed", "compress-image"),
    ADJUST("Brightness & Colour", "-adjusted", "adjust"),
    SCAN("Scan Mode", "-scan", "scan-mode"),
    ENLARGE("Image Enlargement", "-enlarged", "enlarge"),
    DENOISE("Denoise & Restore", "-cleaned", "denoise"),
    GRADE("Colour Grading", "-graded", "lut"),
}

private sealed interface Run {
    data object Idle : Run
    data class Working(val done: Int, val total: Int) : Run
    data class Done(val report: ImageBatch.Report) : Run
    data class Failed(val message: String) : Run
}

/**
 * One screen, four tools (20, 21, 25, 26).
 *
 * They share a pipeline — pick, transform, encode, save — and differ only in
 * which options they expose. Four near-identical screens would be four places to
 * fix the same bug.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageToolScreen(mode: ImageToolMode) {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var images by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var transform by remember { mutableStateOf(defaultTransform(mode)) }
    var encoding by remember { mutableStateOf(defaultEncoding(mode)) }
    var targetMb by remember { mutableStateOf(1.5f) }
    var state by remember { mutableStateOf<Run>(Run.Idle) }

    val firstSize = remember(images) {
        images.firstOrNull()?.let { ImageEngine.probe(context, it) }
    }

    // Live estimate. Debounced, because every slider drag would otherwise kick
    // off a decode-and-encode cycle for each frame of the gesture.
    var estimate by remember { mutableStateOf<SizeEstimator.Estimate?>(null) }
    var estimating by remember { mutableStateOf(false) }
    val estimateKey = listOf(
        images, transform, encoding,
        if (mode == ImageToolMode.COMPRESS) targetMb else 0f,
    )
    LaunchedEffect(estimateKey) {
        if (images.isEmpty()) {
            estimate = null
            return@LaunchedEffect
        }
        estimating = true
        delay(350)
        estimate = runCatching {
            SizeEstimator.estimate(
                context,
                images,
                transform,
                encoding.copy(
                    targetBytes = if (mode == ImageToolMode.COMPRESS) {
                        (targetMb * 1_048_576).toLong()
                    } else {
                        null
                    },
                ),
            )
        }.getOrNull()
        estimating = false
    }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            images = images + uris
            state = Run.Idle
        }
    }

    fun effectiveEncoding() = encoding.copy(
        targetBytes = if (mode == ImageToolMode.COMPRESS) (targetMb * 1_048_576).toLong() else null,
    )

    val saveOne = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(encoding.format.mime),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        scope.launch {
            state = Run.Working(0, 1)
            runCatching {
                ImageBatch.runToFile(
                    context, images.first(), target, transform, effectiveEncoding(), mode.journalId,
                )
            }.onSuccess { state = Run.Done(it) }
                .onFailure { state = Run.Failed(it.message ?: "Failed") }
        }
    }

    val saveMany = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        scope.launch {
            state = Run.Working(0, images.size)
            runCatching {
                ImageBatch.runToFolder(
                    context, images, tree, transform, effectiveEncoding(), mode.suffix, mode.journalId,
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
                    when {
                        images.isEmpty() -> "JPG, PNG, WebP, HEIC — processed on this device"
                        firstSize != null && images.size == 1 ->
                            "1 image · ${firstSize.first} × ${firstSize.second}"
                        else -> "${images.size} images"
                    },
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (images.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    "Clear",
                    color = c.alert,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable { images = emptyList(); state = Run.Idle },
                )
            }
        }

        DbCard {
            when (mode) {
                ImageToolMode.RESIZE -> {
                    Label("How")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImageEngine.ResizeMode.entries.forEach { m ->
                            Chip(m.label, transform.resizeMode == m) {
                                transform = transform.copy(resizeMode = m)
                            }
                        }
                    }
                    when (transform.resizeMode) {
                        ImageEngine.ResizeMode.LONGEST_EDGE -> {
                            Label("Longest edge — ${transform.longestEdge} px")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(400, 800, 1280, 1920, 2560).forEach { px ->
                                    Chip("$px", transform.longestEdge == px) {
                                        transform = transform.copy(longestEdge = px)
                                    }
                                }
                            }
                            Text(
                                "Images already smaller than this are left alone. Enlarging is tool 28.",
                                color = c.textTertiary,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        ImageEngine.ResizeMode.PERCENT -> {
                            Label("Scale — ${transform.percent.roundToInt()}%")
                            Slider(
                                value = transform.percent,
                                onValueChange = { transform = transform.copy(percent = it) },
                                valueRange = 10f..200f,
                                colors = sliderColors(),
                            )
                        }
                        ImageEngine.ResizeMode.EXACT -> {
                            Label("Fit inside — ${transform.exactWidth} × ${transform.exactHeight}")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    1080 to 1080, 1920 to 1080, 1200 to 630, 800 to 800,
                                ).forEach { (w, h) ->
                                    Chip(
                                        "$w×$h",
                                        transform.exactWidth == w && transform.exactHeight == h,
                                    ) { transform = transform.copy(exactWidth = w, exactHeight = h) }
                                }
                            }
                            Toggle("Keep aspect ratio", transform.keepAspect) {
                                transform = transform.copy(keepAspect = it)
                            }
                        }
                        null -> Unit
                    }
                }

                ImageToolMode.ROTATE -> {
                    Label("Rotate")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0, 90, 180, 270).forEach { deg ->
                            Chip("$deg°", transform.rotationDegrees == deg) {
                                transform = transform.copy(rotationDegrees = deg)
                            }
                        }
                    }
                    Label("Flip")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImageEngine.Flip.entries.forEach { f ->
                            Chip(f.label, transform.flip == f) { transform = transform.copy(flip = f) }
                        }
                    }
                    Toggle("Apply EXIF orientation first", transform.applyExif) {
                        transform = transform.copy(applyExif = it)
                    }
                }

                ImageToolMode.CONVERT -> {
                    Text(
                        "Pick an output format below. Metadata is not copied across, " +
                            "so EXIF and GPS tags are dropped by conversion.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                ImageToolMode.ADJUST -> {
                    val a = transform.adjustments
                    AdjustSlider("Brightness", a.brightness) {
                        transform = transform.copy(adjustments = a.copy(brightness = it))
                    }
                    AdjustSlider("Contrast", a.contrast) {
                        transform = transform.copy(adjustments = a.copy(contrast = it))
                    }
                    AdjustSlider("Saturation", a.saturation) {
                        transform = transform.copy(adjustments = a.copy(saturation = it))
                    }
                    AdjustSlider("Warmth", a.warmth) {
                        transform = transform.copy(adjustments = a.copy(warmth = it))
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "−100 saturation is greyscale.",
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Reset",
                            color = c.accent,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clickable {
                                transform = transform.copy(adjustments = ImageEngine.Adjustments())
                            },
                        )
                    }
                }

                ImageToolMode.ENLARGE -> {
                    Label("Enlarge")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImageFilters.Upscale.entries.forEach { u ->
                            Chip(u.label, transform.enlargeFactor == u.factor) {
                                transform = transform.copy(enlargeFactor = u.factor)
                            }
                        }
                    }

                    Label("Sharpening — ${"%.1f".format(transform.sharpenAmount)}")
                    Slider(
                        value = transform.sharpenAmount,
                        onValueChange = { transform = transform.copy(sharpenAmount = it) },
                        valueRange = 0f..1.5f,
                        colors = sliderColors(),
                    )

                    firstSize?.let { (w, h) ->
                        val outW = w * transform.enlargeFactor
                        val outH = h * transform.enlargeFactor
                        Text(
                            "$w × $h → $outW × $outH",
                            color = c.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        if (outW.toLong() * outH > ImageFilters.MAX_WORKING_PIXELS) {
                            Text(
                                "That is beyond the working limit, so the last doubling will be skipped.",
                                color = c.alert,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }

                    Text(
                        "Resamples in 2× steps with sharpening between them. It does not " +
                            "invent detail — a blurred photo comes back larger and crisper at " +
                            "the edges, but still blurred. Nothing here is a model.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                ImageToolMode.DENOISE -> {
                    Label("Method")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImageFilters.DenoiseKind.entries.forEach { kind ->
                            Chip(kind.label, transform.denoise == kind) {
                                transform = transform.copy(denoise = kind)
                            }
                        }
                    }
                    transform.denoise?.let { kind ->
                        Text(
                            kind.detail,
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }

                    if (transform.denoise != ImageFilters.DenoiseKind.MEDIAN) {
                        Label("Strength — ${transform.denoiseStrength}")
                        Slider(
                            value = transform.denoiseStrength.toFloat(),
                            onValueChange = {
                                transform = transform.copy(denoiseStrength = it.roundToInt())
                            },
                            valueRange = 10f..160f,
                            colors = sliderColors(),
                        )
                    }

                    Text(
                        "Every method trades some fine detail for less noise. Edge-aware keeps " +
                            "the most, median removes speckles best.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                ImageToolMode.GRADE -> {
                    Label("Look")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImageFilters.Lut.entries.forEach { lut ->
                            Chip(lut.label, transform.lut == lut) { transform = transform.copy(lut = lut) }
                        }
                    }
                    if (transform.lut != ImageFilters.Lut.NONE) {
                        Label("Intensity — ${(transform.lutIntensity * 100).roundToInt()}%")
                        Slider(
                            value = transform.lutIntensity,
                            onValueChange = { transform = transform.copy(lutIntensity = it) },
                            valueRange = 0f..1f,
                            colors = sliderColors(),
                        )
                    }
                    Text(
                        "Each look is a colour matrix blended with the original by the slider, " +
                            "so it is a true mix rather than an on/off switch. Importing custom " +
                            ".cube files is not built yet.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                ImageToolMode.SCAN -> {
                    Label("Style")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImageEngine.ScanStyle.entries.forEach { s ->
                            Chip(s.label, transform.scan.style == s) {
                                transform = transform.copy(scan = transform.scan.copy(style = s))
                            }
                        }
                    }
                    when (transform.scan.style) {
                        ImageEngine.ScanStyle.BLACK_AND_WHITE -> {
                            Toggle("Pick the threshold automatically", transform.scan.useOtsu) {
                                transform = transform.copy(scan = transform.scan.copy(useOtsu = it))
                            }
                            if (!transform.scan.useOtsu) {
                                Label("Threshold — ${transform.scan.threshold}")
                                Slider(
                                    value = transform.scan.threshold.toFloat(),
                                    onValueChange = {
                                        transform = transform.copy(
                                            scan = transform.scan.copy(threshold = it.roundToInt()),
                                        )
                                    },
                                    valueRange = 40f..220f,
                                    colors = sliderColors(),
                                )
                            } else {
                                Text(
                                    "Otsu's method picks the cut that best separates ink from paper, " +
                                        "so a grey photocopy does not come out solid black.",
                                    color = c.textTertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                        ImageEngine.ScanStyle.AUTO_LEVELS -> Text(
                            "Stretches the tonal range after clipping the extreme 0.5% at each end, " +
                                "so one blown highlight cannot flatten the page.",
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        else -> Unit
                    }
                    Text(
                        "Black & white makes text crisp and the file small. It also throws away " +
                            "everything in between, so keep the original if the page has photographs.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }

                ImageToolMode.COMPRESS -> {
                    Label("Target size — ${"%.1f".format(targetMb)} MB per image")
                    Slider(
                        value = targetMb,
                        onValueChange = { targetMb = it },
                        valueRange = 0.1f..5f,
                        colors = sliderColors(),
                    )
                    Text(
                        "Quality is searched first and dimensions only shrink if quality " +
                            "bottoms out. The result card reports what was actually used.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            Label("Output format")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImageEngine.OutFormat.entries.forEach { f ->
                    Chip(f.label, encoding.format == f) { encoding = encoding.copy(format = f) }
                }
            }

            if (encoding.format.lossy && mode != ImageToolMode.COMPRESS) {
                Label("Quality — ${encoding.quality}")
                Slider(
                    value = encoding.quality.toFloat(),
                    onValueChange = { encoding = encoding.copy(quality = it.roundToInt()) },
                    valueRange = 30f..100f,
                    colors = sliderColors(),
                )
            }
            if (!encoding.format.lossy && mode == ImageToolMode.COMPRESS) {
                Text(
                    "PNG is lossless, so a target size cannot be met by quality. " +
                        "Choose JPEG or WebP for size targets.",
                    color = c.alert,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        // Spec I.1 / feature 26: show the predicted size before committing to it.
        if (images.isNotEmpty()) {
            DbCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Estimated output", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                    val e = estimate
                    Text(
                        when {
                            estimating && e == null -> "measuring…"
                            e == null -> "—"
                            else -> "≈ ${formatBytes(e.totalBytes)}"
                        },
                        color = if (e == null) c.textTertiary else c.accentLight,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                estimate?.let { e ->
                    val detail = buildString {
                        append("from ${formatBytes(e.sourceBytes)}")
                        e.ratio?.let { r ->
                            if (r < 0.98f) append(" · ${((1 - r) * 100).roundToInt()}% smaller")
                            else if (r > 1.02f) append(" · ${((r - 1) * 100).roundToInt()}% larger")
                        }
                        if (e.confidence.label.isNotEmpty()) append(" · ${e.confidence.label}")
                    }
                    Text(
                        detail,
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        if (e.imageCount == 1) {
                            "Output ${e.targetWidth} × ${e.targetHeight}"
                        } else {
                            "${e.imageCount} images · first one ${e.targetWidth} × ${e.targetHeight}"
                        },
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    e.note?.let {
                        Text(
                            it,
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }

        val working = state is Run.Working
        Button(
            onClick = {
                if (images.size == 1) {
                    val base = ImageBatch.displayName(context, images.first())
                    saveOne.launch(ImageEngine.deriveName(base, mode.suffix, encoding.format.ext, 0))
                } else {
                    saveMany.launch(null)
                }
            },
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
            Text(
                when {
                    working -> "Working…"
                    images.size > 1 -> "Choose a folder and process ${images.size}"
                    else -> "Process and save"
                },
                fontWeight = FontWeight.SemiBold,
            )
        }

        when (val s = state) {
            is Run.Working -> {
                ThinProgress(if (s.total == 0) 0f else s.done.toFloat() / s.total)
                Text(
                    "${s.done} of ${s.total}",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            is Run.Done -> DbCard {
                val r = s.report
                Text("Done", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${r.written.size} file${if (r.written.size == 1) "" else "s"} written",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                r.savedRatio?.let { ratio ->
                    if (ratio > 0.01f) {
                        Text(
                            "${formatBytes(r.totalIn)} → ${formatBytes(r.totalOut)} " +
                                "(${(ratio * 100).roundToInt()}% smaller)",
                            color = c.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                r.written.take(4).forEach { o ->
                    Text(
                        "${o.name} · ${o.width}×${o.height} · ${formatBytes(o.bytes)}" +
                            if (o.downscaledTo != null)
                                " · shrunk to ${(o.downscaledTo * 100).roundToInt()}% to hit the target"
                            else "",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (r.written.size > 4) {
                    Text(
                        "and ${r.written.size - 4} more",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (r.failed.isNotEmpty()) {
                    Text(
                        "Skipped ${r.failed.size}: ${r.failed.joinToString()}",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            is Run.Failed -> DbCard {
                Text("Could not finish", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(s.message, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }

            Run.Idle -> Unit
        }
    }
}

private fun defaultTransform(mode: ImageToolMode) = when (mode) {
    ImageToolMode.RESIZE -> ImageEngine.Transform(resizeMode = ImageEngine.ResizeMode.LONGEST_EDGE)
    ImageToolMode.SCAN -> ImageEngine.Transform(
        scan = ImageEngine.ScanSpec(style = ImageEngine.ScanStyle.AUTO_LEVELS),
    )
    ImageToolMode.ENLARGE -> ImageEngine.Transform(enlargeFactor = 2)
    ImageToolMode.DENOISE -> ImageEngine.Transform(denoise = ImageFilters.DenoiseKind.EDGE_AWARE)
    ImageToolMode.GRADE -> ImageEngine.Transform(lut = ImageFilters.Lut.CINEMATIC)
    else -> ImageEngine.Transform()
}

private fun defaultEncoding(mode: ImageToolMode) = when (mode) {
    ImageToolMode.COMPRESS -> ImageEngine.Encoding(format = ImageEngine.OutFormat.JPEG, quality = 85)
    else -> ImageEngine.Encoding()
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
private fun AdjustSlider(name: String, value: Float, onChange: (Float) -> Unit) {
    Label("$name — ${if (value > 0) "+" else ""}${value.roundToInt()}")
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = -100f..100f,
        colors = sliderColors(),
    )
}

@Composable
private fun Toggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = db
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = c.textPrimary, style = MaterialTheme.typography.bodyMedium)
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
