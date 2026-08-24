package com.draftbench.tools.sign

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import com.draftbench.ui.theme.db

/**
 * Ink width on the pad. Public because [strokesToBitmap] has to scale the same
 * value, and a signature whose stamp is a different weight from the preview looks
 * like a different signature.
 */
val SignatureInkWidth = 2.dp

/**
 * A place to sign with a fingertip or stylus.
 *
 * Strokes are kept as point lists rather than as a bitmap so the mark can be
 * rasterised at whatever size the page needs — a signature captured on a 300 px
 * pad and stamped onto a 600 dpi page would otherwise look like a smudge.
 */
@Composable
fun SignaturePad(
    onChanged: (List<List<Offset>>) -> Unit,
    modifier: Modifier = Modifier,
    onPadSizeChanged: (Float, Float) -> Unit = { _, _ -> },
) {
    val c = db
    var strokes by remember { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }

    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(180.dp)
                .background(Color.White, RoundedCornerShape(12.dp))
                .border(1.dp, c.border, RoundedCornerShape(12.dp))
                // Strokes are captured in pad pixels, so whoever rasterises them
                // needs the pad's real size. Without this the caller is left
                // guessing, and a guess that is too small silently crops the
                // signature to its top-left corner.
                .onSizeChanged { onPadSizeChanged(it.width.toFloat(), it.height.toFloat()) }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset -> current = listOf(offset) },
                        onDragEnd = {
                            if (current.size > 1) {
                                strokes = strokes + listOf(current)
                                onChanged(strokes)
                            }
                            current = emptyList()
                        },
                        onDragCancel = { current = emptyList() },
                        onDrag = { change, _ ->
                            change.consume()
                            current = current + change.position
                        },
                    )
                },
        ) {
            ComposeCanvas(Modifier.fillMaxWidth().height(180.dp)) {
                fun draw(points: List<Offset>) {
                    if (points.size < 2) return
                    val path = Path().apply {
                        moveTo(points.first().x, points.first().y)
                        // Midpoint smoothing: joining raw touch samples with straight
                        // lines makes handwriting look like a seismograph.
                        for (i in 1 until points.size) {
                            val previous = points[i - 1]
                            val point = points[i]
                            quadraticBezierTo(
                                previous.x,
                                previous.y,
                                (previous.x + point.x) / 2f,
                                (previous.y + point.y) / 2f,
                            )
                        }
                    }
                    drawPath(
                        path = path,
                        color = Color(0xFF10131A),
                        style = Stroke(
                            width = SignatureInkWidth.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
                strokes.forEach { draw(it) }
                draw(current)
            }

            if (strokes.isEmpty() && current.isEmpty()) {
                Text(
                    "Sign here",
                    color = Color(0xFF9AA7BD),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Draw with a finger or stylus",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Clear",
                color = c.alert,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable {
                    strokes = emptyList()
                    current = emptyList()
                    onChanged(emptyList())
                },
            )
        }
    }
}

/**
 * Renders captured strokes to a transparent bitmap at stamp resolution, cropped
 * to the ink so the signature is not surrounded by empty space on the page.
 */
fun strokesToBitmap(
    strokes: List<List<Offset>>,
    sourceWidth: Float,
    sourceHeight: Float,
    targetWidth: Int = 900,
    inkWidthPx: Float = 6f,
): Bitmap? {
    if (strokes.isEmpty() || sourceWidth <= 0f || sourceHeight <= 0f) return null

    val points = strokes.flatten()
    if (points.size < 2) return null

    val padding = 12f
    val minX = (points.minOf { it.x } - padding).coerceAtLeast(0f)
    val maxX = (points.maxOf { it.x } + padding).coerceAtMost(sourceWidth)
    val minY = (points.minOf { it.y } - padding).coerceAtLeast(0f)
    val maxY = (points.maxOf { it.y } + padding).coerceAtMost(sourceHeight)

    val inkWidth = (maxX - minX).coerceAtLeast(1f)
    val inkHeight = (maxY - minY).coerceAtLeast(1f)
    val scale = targetWidth / inkWidth
    val height = (inkHeight * scale).toInt().coerceIn(1, 4000)

    val bitmap = Bitmap.createBitmap(targetWidth, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF10131A.toInt()
        style = Paint.Style.STROKE
        // Scaled by the same factor as the points, so the stamp is the same weight
        // relative to the signature as it looked on the pad.
        strokeWidth = (inkWidthPx * scale).coerceAtLeast(1f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    strokes.forEach { stroke ->
        if (stroke.size < 2) return@forEach
        val path = AndroidPath()
        val first = stroke.first()
        path.moveTo((first.x - minX) * scale, (first.y - minY) * scale)
        for (i in 1 until stroke.size) {
            val previous = stroke[i - 1]
            val point = stroke[i]
            path.quadTo(
                (previous.x - minX) * scale,
                (previous.y - minY) * scale,
                ((previous.x + point.x) / 2f - minX) * scale,
                ((previous.y + point.y) / 2f - minY) * scale,
            )
        }
        canvas.drawPath(path, paint)
    }
    return bitmap
}
