package com.draftbench.tools.perspective

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/**
 * The four-corner editor shared by Scan and Perspective.
 *
 * Handles are dragged directly, because placing a corner on a photograph is a
 * spatial job that sliders make far harder than it needs to be — the opposite of
 * the crop tool, where an exact ratio matters more than the gesture.
 */
@Composable
fun CornerEditor(
    image: ImageBitmap,
    quad: PerspectiveEngine.Quad,
    onQuadChange: (PerspectiveEngine.Quad) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableIntStateOf(-1) }

    // pointerInput restarts whenever its key changes, which cancels any gesture in
    // flight. Keying it on `quad` meant the first movement of a drag updated the
    // quad, which tore down the detector that was reporting that very drag. The key
    // is Unit; the current values are read through these instead.
    val currentQuad by rememberUpdatedState(quad)
    val emitQuad by rememberUpdatedState(onQuadChange)

    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(image.width.toFloat() / image.height)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0A0F19)),
    ) {
        Image(
            bitmap = image,
            contentDescription = "Document preview",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    // A fingertip is about 9 mm across whatever the preview measures,
                    // so the grab radius is physical. The previous 22% of the preview
                    // width was around 240 px on this phone, which meant every touch
                    // anywhere in the frame seized the nearest corner and nothing
                    // could be pressed without moving something.
                    val grabRadius = 30.dp.toPx()

                    detectDragGestures(
                        onDragStart = { position ->
                            // Grab whichever corner is nearest, within reach of a
                            // fingertip — otherwise a near-miss does nothing and
                            // feels broken.
                            val points = currentQuad.asList()
                            var best = -1
                            var bestDistance = Float.MAX_VALUE
                            points.forEachIndexed { index, (x, y) ->
                                val distance = hypot(
                                    x * size.width - position.x,
                                    y * size.height - position.y,
                                )
                                if (distance < bestDistance) {
                                    bestDistance = distance
                                    best = index
                                }
                            }
                            dragging = if (bestDistance <= grabRadius) best else -1
                        },
                        onDragEnd = { dragging = -1 },
                        onDragCancel = { dragging = -1 },
                        onDrag = { change, _ ->
                            change.consume()
                            val index = dragging
                            if (index >= 0) {
                                emitQuad(
                                    currentQuad.replacing(
                                        index,
                                        change.position.x / size.width,
                                        change.position.y / size.height,
                                    ),
                                )
                            }
                        },
                    )
                },
        ) {
            val points = quad.asList().map { (x, y) -> Offset(x * size.width, y * size.height) }

            // Dim what will be cut away rather than outlining what is kept.
            val outside = Path().apply {
                addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
                moveTo(points[0].x, points[0].y)
                lineTo(points[1].x, points[1].y)
                lineTo(points[2].x, points[2].y)
                lineTo(points[3].x, points[3].y)
                close()
            }
            drawPath(outside, Color(0f, 0f, 0f, 0.55f))

            val edge = Path().apply {
                moveTo(points[0].x, points[0].y)
                lineTo(points[1].x, points[1].y)
                lineTo(points[2].x, points[2].y)
                lineTo(points[3].x, points[3].y)
                close()
            }
            drawPath(edge, Color(0xFF7CA5F6), style = Stroke(width = 1.5.dp.toPx()))

            // In dp, not raw pixels: at this phone's density a 20 px handle is under
            // 8 dp across, small enough to be hard to see and harder to aim at.
            points.forEachIndexed { index, point ->
                val active = index == dragging
                val radius = if (active) 13.dp.toPx() else 10.dp.toPx()
                drawCircle(
                    color = Color(0xFF0F1520),
                    radius = radius,
                    center = point,
                )
                drawCircle(
                    color = if (active) Color(0xFFE8EEF8) else Color(0xFF7CA5F6),
                    radius = radius,
                    center = point,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }
    }
}
