package com.draftbench.tools.pdf

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.image.ImageBatch
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Feature 17 — PDF Comparison. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfDiffScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var left by remember { mutableStateOf<Uri?>(null) }
    var right by remember { mutableStateOf<Uri?>(null) }
    var leftName by remember { mutableStateOf<String?>(null) }
    var rightName by remember { mutableStateOf<String?>(null) }
    var ignoreWhitespace by remember { mutableStateOf(true) }
    var ignoreCase by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<PdfDiff.Report?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }

    val pickLeft = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            left = uri
            leftName = ImageBatch.displayName(context, uri)
            report = null
        }
    }
    val pickRight = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            right = uri
            rightName = ImageBatch.displayName(context, uri)
            report = null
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
            name = leftName?.let { "Original · $it" },
            subtitle = "The version you are comparing against",
            onPick = { pickLeft.launch(arrayOf("application/pdf")) },
        )
        PdfDropzone(
            name = rightName?.let { "Changed · $it" },
            subtitle = "The version you want to check",
            onPick = { pickRight.launch(arrayOf("application/pdf")) },
        )

        DbCard {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PdfChip("Ignore spacing", ignoreWhitespace) { ignoreWhitespace = !ignoreWhitespace }
                PdfChip("Ignore case", ignoreCase) { ignoreCase = !ignoreCase }
            }
            Text(
                "Compares the words, not the pixels. Two PDFs printed from the same source " +
                    "by different tools differ in almost every byte while saying the same thing.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Button(
            onClick = {
                val a = left ?: return@Button
                val b = right ?: return@Button
                scope.launch {
                    busy = true
                    failure = null
                    runCatching { PdfDiff.compare(context, a, b, ignoreWhitespace, ignoreCase) }
                        .onSuccess { report = it }
                        .onFailure { failure = it.message; report = null }
                    busy = false
                }
            },
            enabled = left != null && right != null && !busy,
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
            Text(if (busy) "Comparing…" else "Compare", fontWeight = FontWeight.SemiBold)
        }

        failure?.let {
            DbCard {
                Text("Comparison failed", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }

        report?.let { r ->
            DbCard {
                if (!r.leftHasText || !r.rightHasText) {
                    Text("One of these has no text", color = c.alert, fontWeight = FontWeight.SemiBold)
                    Text(
                        "A scanned PDF holds pictures of words, not words. Without OCR there " +
                            "is nothing to compare.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else if (r.identical) {
                    Text("The text is identical", color = c.success, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${r.unchanged} lines matched. Formatting, fonts and images were not " +
                            "compared — only the words.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    Text(
                        "${(r.changeRatio * 100).roundToInt()}% of lines differ",
                        color = c.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Legend(c.success, "${r.added} added")
                        Legend(c.alert, "${r.removed} removed")
                        Legend(c.textTertiary, "${r.unchanged} unchanged")
                    }
                    if (r.leftPages != r.rightPages) {
                        Text(
                            "Page count changed: ${r.leftPages} → ${r.rightPages}",
                            color = c.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }

            r.changes.take(120).forEach { line ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        if (line.kind == PdfDiff.Kind.ADDED) "+" else "−",
                        color = if (line.kind == PdfDiff.Kind.ADDED) c.success else c.alert,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            line.text,
                            color = c.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "page ${line.page}",
                            color = c.textTertiary,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            if (r.changes.size > 120) {
                Text(
                    "and ${r.changes.size - 120} more differences",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun Legend(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(
            Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(50))
                .background(color),
        )
        Text(
            label,
            color = db.textSecondary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}
