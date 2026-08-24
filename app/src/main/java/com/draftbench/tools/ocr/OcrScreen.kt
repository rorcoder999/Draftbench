package com.draftbench.tools.ocr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Handoff
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.tools.pdf.PdfChip
import com.draftbench.tools.pdf.PdfDropzone
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.HandoffOffer
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Feature 58 — Extract Text (OCR).
 *
 * The only screen in the app backed by a model rather than an algorithm, so it
 * says so up front and keeps saying it next to the result. The rest of Draftbench
 * can promise byte-identical output; this cannot, and pretending otherwise would
 * teach people to trust it more than it deserves.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OcrScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<OcrEngine.Result?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var asParagraphs by remember { mutableStateOf(true) }

    fun run(uri: Uri) {
        scope.launch {
            busy = true
            failure = null
            result = null
            runCatching {
                withContext(Dispatchers.IO) {
                    // Decoded through the shared budget so a 108 MP photo does not
                    // try to become a 434 MB bitmap before the model ever sees it.
                    val bitmap: Bitmap = ImageEngine.decode(context, uri, targetLongEdge = 2400)
                    val read = OcrEngine.read(bitmap)
                    bitmap.recycle()
                    read
                }
            }.onSuccess { result = it }
                .onFailure { failure = it.message ?: "Could not read that image" }
            busy = false
        }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            run(uri)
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
        HandoffOffer(
            accepts = Handoff.MIME_IMAGE,
            onAccept = { handedUri, handedName ->
                source = handedUri
                sourceName = handedName
                run(handedUri)
            },
        )

        PdfDropzone(
            name = sourceName,
            subtitle = "Read printed text out of a photo or scan",
            onPick = { pick.launch(arrayOf("image/*")) },
        )

        // Stated before the result, not after it. Someone who reads only the top of
        // the screen should still know what kind of output this is.
        DbCard {
            Text("What this is", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
            Text(
                "This is the one tool here that uses a machine-learning model. The " +
                    "model ships inside the app and runs on your device — the app has " +
                    "no internet permission, so nothing is uploaded.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                "It reads printed Latin script. Handwriting is not supported and will " +
                    "come back as confident nonsense rather than an error. Chinese, " +
                    "Japanese, Korean and Indic scripts need models that are not " +
                    "included, so they come back empty or wrong. Unlike everything else " +
                    "in this app, the output is a guess — check it before you rely on it.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (busy) {
            DbCard {
                // No progress bar: the recognizer reports nothing until it is done,
                // and a bar that is really a spinner pretending to know how far
                // along it is would be a small lie.
                Text("Reading…", color = c.textSecondary, fontWeight = FontWeight.Medium)
                Text(
                    "A large photo takes a few seconds.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        failure?.let {
            DbCard {
                Text("Could not read that", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }

        result?.let { read ->
            if (read.isEmpty) {
                DbCard {
                    Text("No text found", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                    Text(
                        "The model found nothing it could read. That usually means the " +
                            "image is blurred, the text is handwritten, or it is in a " +
                            "script this model does not cover. It does not mean the image " +
                            "is empty.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            } else {
                val body = if (asParagraphs) OcrEngine.asParagraphs(read) else read.text
                val unsure = read.lowConfidence()

                DbCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "${read.lines.size} lines · ${read.blocks} blocks",
                            color = c.textTertiary,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            "Copy",
                            color = c.accent,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { copyToClipboard(context, body) },
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 10.dp),
                    ) {
                        PdfChip("Paragraphs", asParagraphs) { asParagraphs = true }
                        PdfChip("Line by line", !asParagraphs) { asParagraphs = false }
                    }

                    Text(
                        body,
                        color = c.textPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }

                if (unsure.isNotEmpty()) {
                    DbCard {
                        Text(
                            "${unsure.size} line${if (unsure.size == 1) "" else "s"} the model was unsure about",
                            color = c.alert,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Worth checking these first. A high score elsewhere is still not " +
                                "a promise that the characters are right.",
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        unsure.take(8).forEach { line ->
                            Text(
                                line.text,
                                color = c.textSecondary,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }

                DbCard {
                    Text(
                        "This does not make a scanned PDF searchable",
                        color = c.textSecondary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "The text above is extracted for you to copy. Writing it back " +
                            "into a PDF as an invisible searchable layer is a separate " +
                            "job that is not built yet, so a scan you convert here is " +
                            "still an image inside the PDF.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("Recognised text", text))
}
