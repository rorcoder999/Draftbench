package com.draftbench.tools.perspective

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.tools.pdf.PdfDropzone
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Feature 33 — Perspective & Straightening. */
@Composable
fun PerspectiveScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var working by remember { mutableStateOf<Bitmap?>(null) }
    var quad by remember { mutableStateOf(PerspectiveEngine.Quad.FULL) }
    var straighten by remember { mutableFloatStateOf(0f) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            quad = PerspectiveEngine.Quad.FULL
            straighten = 0f
            result = null
        }
    }

    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        withContext(Dispatchers.Default) {
            val bitmap = runCatching { ImageEngine.decode(context, uri, 1100) }.getOrNull()
            if (bitmap != null) {
                working = bitmap
                preview = bitmap.asImageBitmap()
            }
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
                    val straightened = PerspectiveEngine.straighten(full, straighten)
                    val corrected = PerspectiveEngine.correct(straightened, quad)
                    val outcome = context.contentResolver.openOutputStream(target)?.use { out ->
                        ImageEngine.encode(
                            corrected,
                            ImageEngine.Encoding(format = ImageEngine.OutFormat.JPEG, quality = 93),
                            out,
                        )
                    } ?: error("Could not write the file")
                    if (straightened != full) straightened.recycle()
                    full.recycle()
                    corrected.recycle()
                    outcome
                }
            }.onSuccess {
                Journal.record(context, "perspective", "corrected.jpg", it.bytes)
                result = "Saved ${it.width} × ${it.height}"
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
            subtitle = "Fix a photo taken at an angle",
            onPick = { pick.launch(arrayOf("image/*")) },
        )

        preview?.let { image ->
            DbCard {
                CornerEditor(image = image, quad = quad, onQuadChange = { quad = it })
                Text(
                    "Drag the corners onto the shape that should be a rectangle — a sign, a " +
                        "whiteboard, the face of a building.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
                OutlinedButton(
                    onClick = {
                        val bitmap = working ?: return@OutlinedButton
                        quad = PerspectiveEngine.detect(bitmap) ?: PerspectiveEngine.Quad.INSET
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text("Try auto-detect", color = c.accent)
                }
            }

            DbCard {
                Text(
                    "Straighten — ${"%.1f".format(straighten)}°",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(
                    value = straighten,
                    onValueChange = { straighten = it },
                    valueRange = -15f..15f,
                    colors = SliderDefaults.colors(
                        thumbColor = c.accent,
                        activeTrackColor = c.accent,
                        inactiveTrackColor = c.border,
                    ),
                )
                Text(
                    "Rotation is applied before the corner correction, so use it for a tilted " +
                        "horizon and the corners for the perspective itself.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (straighten != 0f) {
                    Text(
                        "Reset",
                        color = c.accent,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clickable { straighten = 0f },
                    )
                }
            }

            Button(
                onClick = {
                    save.launch("${sourceName?.substringBeforeLast('.') ?: "image"}-corrected.jpg")
                },
                enabled = !busy,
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
                Text(if (busy) "Working…" else "Correct and save", fontWeight = FontWeight.SemiBold)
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

        DbCard {
            Text("Lens distortion is not corrected", color = c.textSecondary, fontWeight = FontWeight.Medium)
            Text(
                "This straightens perspective — converging lines — but not barrel or " +
                    "pincushion curvature from a wide lens. Those need the lens profile, " +
                    "which is not something Draftbench carries.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
