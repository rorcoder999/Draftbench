package com.draftbench.tools.pdf

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Handoff
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageBatch
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.HandoffOffer
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Feature 18 — PDF Info & Metadata Editor. */
@Composable
fun PdfMetadataScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<PdfToolkit.Info?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf(PdfToolkit.MetadataEdit()) }
    var sanitizing by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            info = null
            saved = null
        }
    }

    LaunchedEffect(source, password) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfToolkit.read(context, uri, password.ifBlank { null }) }
            .onSuccess {
                info = it
                error = null
                edit = PdfToolkit.MetadataEdit(
                    title = it.title.orEmpty(),
                    author = it.author.orEmpty(),
                    subject = it.subject.orEmpty(),
                    keywords = it.keywords.orEmpty(),
                )
            }
            .onFailure { error = it.message; info = null }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    if (sanitizing) {
                        PdfToolkit.sanitize(context, uri, password.ifBlank { null }, out)
                    } else {
                        PdfToolkit.writeMetadata(context, uri, password.ifBlank { null }, edit, out)
                    }
                } ?: error("Could not write the file")
            }.onSuccess {
                saved = if (sanitizing) "Metadata removed" else "Metadata saved"
                Journal.recordSaved(context, "pdf-metadata", target, info?.pages ?: 0)
                Handoff.offer(
                    target,
                    ImageBatch.displayName(context, target) ?: "document.pdf",
                    "pdf-metadata",
                    Handoff.MIME_PDF,
                )
            }.onFailure { saved = "Failed: ${it.message}" }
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
            accepts = "application/pdf",
            onAccept = { handedUri, handedName ->
                source = handedUri
                sourceName = handedName
            },
        )
        PdfDropzone(
            name = sourceName,
            subtitle = info?.let { "${it.pages} pages" } ?: "View and edit document properties",
            onPick = { pick.launch(arrayOf("application/pdf")) },
        )

        error?.let {
            DbCard {
                Text("Could not open", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                if (it.contains("password", true)) {
                    PdfLabel("Password")
                    PdfField(password, "Document password", isPassword = true) { password = it }
                }
            }
        }

        info?.let { i ->
            DbCard {
                Text("Document", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                InfoRow("Pages", i.pages.toString())
                InfoRow(
                    "Page size",
                    "${(i.pageWidthPt / 72f * 25.4f).roundToInt()} × " +
                        "${(i.pageHeightPt / 72f * 25.4f).roundToInt()} mm",
                )
                InfoRow("Encrypted", if (i.encrypted) "Yes" else "No")
                i.created?.let { InfoRow("Created", it) }
                i.modified?.let { InfoRow("Modified", it) }
                i.creator?.let { InfoRow("Created with", it) }
                i.producer?.let { InfoRow("Produced by", it) }
                if (i.encrypted) {
                    InfoRow(
                        "Permissions",
                        listOfNotNull(
                            if (i.canPrint) "print" else null,
                            if (i.canExtract) "copy" else null,
                            if (i.canModify) "edit" else null,
                        ).joinToString().ifEmpty { "view only" },
                    )
                }
            }

            DbCard {
                Text("Edit", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                PdfLabel("Title")
                PdfField(edit.title, "Untitled") { edit = edit.copy(title = it) }
                PdfLabel("Author")
                PdfField(edit.author, "Nobody") { edit = edit.copy(author = it) }
                PdfLabel("Subject")
                PdfField(edit.subject, "What it is about") { edit = edit.copy(subject = it) }
                PdfLabel("Keywords")
                PdfField(edit.keywords, "comma, separated") { edit = edit.copy(keywords = it) }
            }

            DbCard {
                Text("Remove everything", color = c.textPrimary, fontWeight = FontWeight.SemiBold)
                Text(
                    "Strips the title, author, dates, producer and the XMP packet. " +
                        "Viewers read XMP in preference to the older fields, so removing " +
                        "one without the other would leave your name in the file.",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                OutlinedButton(
                    onClick = {
                        sanitizing = true
                        save.launch("${sourceName?.substringBeforeLast('.') ?: "document"}-clean.pdf")
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    Text("Sanitize and save", color = c.alert)
                }
            }

            Button(
                onClick = {
                    sanitizing = false
                    save.launch("${sourceName?.substringBeforeLast('.') ?: "document"}-edited.pdf")
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.accent,
                    contentColor = c.onAccent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text("Save metadata", fontWeight = FontWeight.SemiBold)
            }
        }

        saved?.let {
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

@Composable
private fun InfoRow(label: String, value: String) {
    val c = db
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
        Text(value, color = c.textPrimary, style = MaterialTheme.typography.bodySmall)
    }
}
