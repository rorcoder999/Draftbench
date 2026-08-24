package com.draftbench.tools.workflow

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Handoff
import com.draftbench.tools.pdf.PdfChip
import com.draftbench.tools.ToolRegistry
import com.draftbench.tools.ToolStatus
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db

/**
 * Feature 46 — Tool Chaining.
 *
 * Picks a file once and sends it straight into another tool, rather than making
 * you find it again in a file picker. Chains are built a step at a time on
 * purpose: a saved macro that runs unattended is the kind of thing that quietly
 * ruins a folder of originals.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChainScreen(onOpenTool: (String) -> Unit) {
    val c = db
    val context = LocalContext.current
    var pending by remember { mutableStateOf(Handoff.peek()) }

    // Tools that accept a handed-over file, keyed by what they can open. Listing a
    // tool that cannot read the waiting file would send people to a dead end, so
    // the list follows the payload rather than being fixed.
    val imageReceivers = listOf(
        "resize", "rotate", "crop", "adjust", "scan-mode", "convert",
        "compress-image", "enlarge", "denoise", "lut", "remove-bg", "curves",
        "images-to-pdf", "collage", "icon-gen", "palette", "annotate-image",
        "perspective",
    )
    val pdfReceivers = listOf(
        "compress-pdf", "organize", "watermark", "sign", "pdf-forms",
        "pdf-metadata", "pdf-encrypt", "pdf-search", "pdf-to-word", "pdf-to-images",
        "merge",
    )

    val receivers = remember(pending?.mime) {
        val ids = when {
            pending == null -> emptyList()
            pending!!.mime.startsWith("image") -> imageReceivers
            else -> pdfReceivers
        }
        ids.mapNotNull { ToolRegistry.byId(it) }.filter { it.status == ToolStatus.READY }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val payload = pending
        if (payload == null) {
            DbCard {
                Text("Nothing waiting", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                Text(
                    "Finish a job in a PDF tool and its result waits here automatically. " +
                        "Open the next tool and it offers the file at the top of the screen, " +
                        "so you never go back through the file picker.\n\n" +
                        "The slot holds one file and is cleared when you use it. It is not " +
                        "saved: the hand-over is a live permission on a file you picked, and " +
                        "that permission dies with the app, so a remembered one would fail " +
                        "silently later.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            DbCard {
                Text("How chaining works here", color = c.textSecondary, fontWeight = FontWeight.Medium)
                Text(
                    "One step at a time, with you approving each one. There are no saved " +
                        "macros that run over a folder unattended — that is how people lose " +
                        "originals. Every step still writes a new file and leaves the input " +
                        "alone.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        } else {
            DbCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Waiting to be sent", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Discard",
                        color = c.alert,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable {
                            Handoff.clear()
                            pending = null
                        },
                    )
                }
                Text(
                    payload.name,
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    "from ${ToolRegistry.byId(payload.fromTool)?.title ?: payload.fromTool}",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            DbCard {
                Text("Send to", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    receivers.forEach { tool ->
                        PdfChip(tool.title, false) { onOpenTool(tool.id) }
                    }
                }
            }
        }
    }
}
