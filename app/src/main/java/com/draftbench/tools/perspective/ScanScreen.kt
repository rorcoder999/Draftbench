package com.draftbench.tools.perspective

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.core.content.FileProvider
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageEngine
import com.draftbench.tools.imagestopdf.ImagesToPdfEngine
import com.draftbench.tools.pdf.PdfChip
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Feature 6 — Scan & Smart Crop. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var working by remember { mutableStateOf<Bitmap?>(null) }
    var quad by remember { mutableStateOf(PerspectiveEngine.Quad.INSET) }
    var detected by remember { mutableStateOf<Boolean?>(null) }
    var enhance by remember { mutableStateOf(ImageEngine.ScanStyle.AUTO_LEVELS) }
    var asPdf by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    val captureTarget = remember { mutableStateOf<Uri?>(null) }

    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) {
            source = captureTarget.value
            result = null
        }
    }

    val requestCamera = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            val uri = newCaptureUri(context)
            captureTarget.value = uri
            takePhoto.launch(uri)
        } else {
            result = "Camera permission is needed to photograph a document"
        }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            result = null
        }
    }

    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        busy = true
        withContext(Dispatchers.Default) {
            val bitmap = runCatching { ImageEngine.decode(context, uri, 1100) }.getOrNull()
            if (bitmap != null) {
                working = bitmap
                preview = bitmap.asImageBitmap()
                val found = PerspectiveEngine.detect(bitmap)
                quad = found ?: PerspectiveEngine.Quad.INSET
                detected = found != null
            }
        }
        busy = false
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(if (asPdf) "application/pdf" else "image/jpeg"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.Default) {
                    val full = ImageEngine.decode(context, uri, null)
                    val flattened = PerspectiveEngine.correct(full, quad)
                    val cleaned = if (enhance == ImageEngine.ScanStyle.NONE) {
                        flattened
                    } else {
                        ImageEngine.applyScan(flattened, ImageEngine.ScanSpec(style = enhance))
                    }

                    val bytes = context.contentResolver.openOutputStream(target)?.use { out ->
                        if (asPdf) {
                            val page = savePageAsPdf(context, cleaned, out)
                            page
                        } else {
                            ImageEngine.encode(
                                cleaned,
                                ImageEngine.Encoding(format = ImageEngine.OutFormat.JPEG, quality = 92),
                                out,
                            ).bytes
                        }
                    } ?: error("Could not write the file")

                    full.recycle()
                    if (cleaned != flattened) flattened.recycle()
                    cleaned.recycle()
                    bytes
                }
            }.onSuccess {
                Journal.record(context, "scan", if (asPdf) "scan.pdf" else "scan.jpg", it, if (asPdf) 1 else 0)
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PdfChip("Take a photo", false) {
                requestCamera.launch(android.Manifest.permission.CAMERA)
            }
            PdfChip("Choose an image", false) { pick.launch(arrayOf("image/*")) }
        }

        preview?.let { image ->
            DbCard {
                CornerEditor(image = image, quad = quad, onQuadChange = { quad = it })
                Text(
                    when (detected) {
                        true -> "Edges detected — drag any corner to correct it"
                        false -> "Could not find the page. Drag the corners onto it."
                        null -> ""
                    },
                    color = if (detected == false) c.alert else c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
                OutlinedButton(
                    onClick = {
                        val bitmap = working ?: return@OutlinedButton
                        val found = PerspectiveEngine.detect(bitmap)
                        quad = found ?: PerspectiveEngine.Quad.INSET
                        detected = found != null
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text("Detect again", color = c.accent)
                }
            }

            DbCard {
                Text("Clean up", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    ImageEngine.ScanStyle.entries.forEach { style ->
                        PdfChip(style.label, enhance == style) { enhance = style }
                    }
                }

                Text("Save as", color = c.textSecondary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 14.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfChip("PDF", asPdf) { asPdf = true }
                    PdfChip("JPEG", !asPdf) { asPdf = false }
                }
            }

            Button(
                onClick = { save.launch(if (asPdf) "scan.pdf" else "scan.jpg") },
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
                Text(if (busy) "Working…" else "Flatten and save", fontWeight = FontWeight.SemiBold)
            }
        }

        if (preview == null) {
            DbCard {
                Text("Photograph a document", color = c.textSecondary, fontWeight = FontWeight.Medium)
                Text(
                    "Lay it on a surface that contrasts with the paper and get the whole page " +
                        "in frame. Draftbench finds the edges, flattens the perspective and " +
                        "cleans the result up. There is no live camera overlay — the detection " +
                        "runs on the photo you take, where you can correct it.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        result?.let {
            DbCard {
                Text(
                    it,
                    color = if (it.startsWith("Failed") || it.contains("permission")) c.alert else c.success,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** Camera capture needs a content URI the camera app may write to. */
private fun newCaptureUri(context: Context): Uri {
    val dir = File(context.cacheDir, "captures").apply { mkdirs() }
    val file = File(dir, "scan-${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

private suspend fun savePageAsPdf(
    context: Context,
    bitmap: Bitmap,
    out: java.io.OutputStream,
): Long {
    val temp = File(context.cacheDir, "scan-page-${System.currentTimeMillis()}.jpg")
    temp.outputStream().use { stream ->
        ImageEngine.encode(
            bitmap,
            ImageEngine.Encoding(format = ImageEngine.OutFormat.JPEG, quality = 90),
            stream,
        )
    }
    return try {
        val result = ImagesToPdfEngine.convert(
            context,
            listOf(Uri.fromFile(temp)),
            ImagesToPdfEngine.Options(
                pageSize = ImagesToPdfEngine.PageSize.A4,
                quality = ImagesToPdfEngine.Quality.HIGH,
                marginPt = 0f,
            ),
            out,
        )
        result.bytes
    } finally {
        temp.delete()
    }
}
