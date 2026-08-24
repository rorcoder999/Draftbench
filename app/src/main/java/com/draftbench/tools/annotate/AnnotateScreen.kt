package com.draftbench.tools.annotate

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.tools.pdf.PdfChip
import com.draftbench.tools.pdf.PdfDropzone
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Mode(val label: String) { DRAW("Draw"), HIDE("Hide") }

/**
 * Marks and regions are stored normalised, so they scale to the full image.
 *
 * Named Mark, not Stroke: Compose's drawscope.Stroke is imported here for the
 * draw style, and an explicit import outranks a declaration in the same package.
 */
private data class Mark(val points: List<Offset>, val color: Int, val width: Float)
private data class Region(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Feature 31 — Annotate & Draw.
 *
 * Freehand marking plus a redaction tool. "Hide" pixelates rather than drawing a
 * black box, and it does it by destroying the pixels in the exported file — a
 * black rectangle painted over a PDF or image is famously recoverable, and a
 * privacy feature that only looks like one is worse than none.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnnotateScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }

    var mode by remember { mutableStateOf(Mode.DRAW) }
    var strokes by remember { mutableStateOf<List<Mark>>(emptyList()) }
    var regions by remember { mutableStateOf<List<Region>>(emptyList()) }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    var penColor by remember { mutableStateOf(0xFFE53935.toInt()) }
    var penWidth by remember { mutableFloatStateOf(5f) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            strokes = emptyList()
            regions = emptyList()
            result = null
        }
    }

    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        preview = withContext(Dispatchers.Default) {
            runCatching { ImageEngine.decode(context, uri, 1100).asImageBitmap() }.getOrNull()
        }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/jpeg"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.Default) {
                    val full = ImageEngine.decode(context, uri, null)
                    val annotated = render(full, strokes, regions)
                    val outcome = context.contentResolver.openOutputStream(target)?.use { out ->
                        ImageEngine.encode(
                            annotated,
                            ImageEngine.Encoding(format = ImageEngine.OutFormat.JPEG, quality = 93),
                            out,
                        )
                    } ?: error("Could not write the file")
                    full.recycle()
                    annotated.recycle()
                    outcome
                }
            }.onSuccess {
                Journal.record(context, "annotate-image", "annotated.jpg", it.bytes)
                result = "Saved"
            }.onFailure { result = "Failed: ${it.message}" }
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
        PdfDropzone(
            name = sourceName,
            subtitle = "Draw on an image, or hide part of it",
            onPick = { pick.launch(arrayOf("image/*")) },
        )

        preview?.let { image ->
            DbCard {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(image.width.toFloat() / image.height)
                        .clip(RoundedCornerShape(10.dp)),
                ) {
                    Image(
                        bitmap = image,
                        contentDescription = "Annotation canvas",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(mode) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        if (mode == Mode.DRAW) {
                                            current = listOf(
                                                Offset(offset.x / size.width, offset.y / size.height),
                                            )
                                        } else {
                                            dragStart = Offset(offset.x / size.width, offset.y / size.height)
                                            dragEnd = dragStart
                                        }
                                    },
                                    onDragEnd = {
                                        if (mode == Mode.DRAW) {
                                            if (current.size > 1) {
                                                strokes = strokes + Mark(current, penColor, penWidth)
                                            }
                                            current = emptyList()
                                        } else {
                                            val a = dragStart
                                            val b = dragEnd
                                            // Enough to reject a stray tap, but not
                                            // so much that redacting one line of
                                            // text on a tall page is thrown away
                                            // without saying anything: 1% of the
                                            // height of a 3000 px scan is 30 px,
                                            // which is about one line.
                                            if (a != null && b != null &&
                                                abs(a.x - b.x) > 0.004f && abs(a.y - b.y) > 0.004f
                                            ) {
                                                regions = regions + Region(
                                                    minOf(a.x, b.x), minOf(a.y, b.y),
                                                    maxOf(a.x, b.x), maxOf(a.y, b.y),
                                                )
                                            }
                                            dragStart = null
                                            dragEnd = null
                                        }
                                    },
                                    onDragCancel = {
                                        current = emptyList()
                                        dragStart = null
                                        dragEnd = null
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val point = Offset(
                                            change.position.x / size.width,
                                            change.position.y / size.height,
                                        )
                                        if (mode == Mode.DRAW) current = current + point
                                        else dragEnd = point
                                    },
                                )
                            },
                    ) {
                        regions.forEach { region ->
                            drawRect(
                                color = Color(0xFF10131A),
                                topLeft = Offset(region.left * size.width, region.top * size.height),
                                size = Size(
                                    (region.right - region.left) * size.width,
                                    (region.bottom - region.top) * size.height,
                                ),
                            )
                        }
                        val a = dragStart
                        val b = dragEnd
                        if (a != null && b != null) {
                            drawRect(
                                color = Color(0x9910131A),
                                topLeft = Offset(minOf(a.x, b.x) * size.width, minOf(a.y, b.y) * size.height),
                                size = Size(
                                    abs(b.x - a.x) * size.width,
                                    abs(b.y - a.y) * size.height,
                                ),
                            )
                        }

                        fun drawStroke(points: List<Offset>, color: Int, width: Float) {
                            if (points.size < 2) return
                            val path = Path().apply {
                                moveTo(points.first().x * size.width, points.first().y * size.height)
                                for (i in 1 until points.size) {
                                    val previous = points[i - 1]
                                    val point = points[i]
                                    quadraticBezierTo(
                                        previous.x * size.width,
                                        previous.y * size.height,
                                        (previous.x + point.x) / 2f * size.width,
                                        (previous.y + point.y) / 2f * size.height,
                                    )
                                }
                            }
                            drawPath(
                                path,
                                Color(color),
                                style = Stroke(
                                    width = width * size.width / 400f,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }
                        strokes.forEach { drawStroke(it.points, it.color, it.width) }
                        drawStroke(current, penColor, penWidth)
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "${strokes.size} marks · ${regions.size} hidden areas",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            "Undo",
                            color = c.accent,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clickable {
                                if (mode == Mode.DRAW) strokes = strokes.dropLast(1)
                                else regions = regions.dropLast(1)
                            },
                        )
                        Text(
                            "Clear",
                            color = c.alert,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clickable {
                                strokes = emptyList()
                                regions = emptyList()
                            },
                        )
                    }
                }
            }

            DbCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Mode.entries.forEach { option ->
                        PdfChip(option.label, mode == option) { mode = option }
                    }
                }

                if (mode == Mode.DRAW) {
                    Text(
                        "Colour",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "Red" to 0xFFE53935.toInt(),
                            "Yellow" to 0xFFFDD835.toInt(),
                            "Green" to 0xFF43A047.toInt(),
                            "Blue" to 0xFF1E88E5.toInt(),
                            "Black" to 0xFF10131A.toInt(),
                            "White" to 0xFFFFFFFF.toInt(),
                        ).forEach { (name, value) ->
                            PdfChip(name, penColor == value) { penColor = value }
                        }
                    }
                    Text(
                        "Pen width — ${penWidth.roundToInt()}",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                    Slider(
                        value = penWidth,
                        onValueChange = { penWidth = it },
                        valueRange = 2f..24f,
                        colors = SliderDefaults.colors(
                            thumbColor = c.accent,
                            activeTrackColor = c.accent,
                            inactiveTrackColor = c.border,
                        ),
                    )
                } else {
                    Text(
                        "Drag a box over anything that should not be readable. The pixels " +
                            "underneath are destroyed in the saved file, not covered — a black " +
                            "rectangle drawn on top can be lifted straight off again.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }

            Button(
                onClick = {
                    save.launch("${sourceName?.substringBeforeLast('.') ?: "image"}-annotated.jpg")
                },
                enabled = !busy && (strokes.isNotEmpty() || regions.isNotEmpty()),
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
                Text(if (busy) "Saving…" else "Save", fontWeight = FontWeight.SemiBold)
            }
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

/** Applies the marks at full resolution. Redactions go first so nothing is drawn under them. */
private fun render(source: Bitmap, strokes: List<Mark>, regions: List<Region>): Bitmap {
    val out = source.copy(Bitmap.Config.ARGB_8888, true) ?: source
    val canvas = AndroidCanvas(out)

    regions.forEach { region ->
        val rect = Rect(
            (region.left * out.width).toInt().coerceIn(0, out.width - 1),
            (region.top * out.height).toInt().coerceIn(0, out.height - 1),
            (region.right * out.width).toInt().coerceIn(1, out.width),
            (region.bottom * out.height).toInt().coerceIn(1, out.height),
        )
        if (rect.width() < 2 || rect.height() < 2) return@forEach

        // Downscale the region to a handful of blocks and stretch it back. The
        // detail is gone from the pixel data, not merely covered over.
        val slice = Bitmap.createBitmap(out, rect.left, rect.top, rect.width(), rect.height())
        val blocks = (rect.width() / 14).coerceIn(1, 24)
        val tiny = Bitmap.createScaledBitmap(
            slice,
            blocks,
            (blocks * rect.height() / rect.width().coerceAtLeast(1)).coerceAtLeast(1),
            true,
        )
        canvas.drawBitmap(tiny, null, rect, AndroidPaint())
        slice.recycle()
        tiny.recycle()
    }

    strokes.forEach { stroke ->
        if (stroke.points.size < 2) return@forEach
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = stroke.color
            style = AndroidPaint.Style.STROKE
            strokeWidth = stroke.width * out.width / 400f
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
        }
        val path = AndroidPath()
        val first = stroke.points.first()
        path.moveTo(first.x * out.width, first.y * out.height)
        for (i in 1 until stroke.points.size) {
            val previous = stroke.points[i - 1]
            val point = stroke.points[i]
            path.quadTo(
                previous.x * out.width,
                previous.y * out.height,
                (previous.x + point.x) / 2f * out.width,
                (previous.y + point.y) / 2f * out.height,
            )
        }
        canvas.drawPath(path, paint)
    }
    return out
}
