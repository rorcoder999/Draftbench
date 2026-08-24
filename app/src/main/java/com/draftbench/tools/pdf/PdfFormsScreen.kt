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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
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

/** Feature 16 — PDF Form Filling. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfFormsScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var form by remember { mutableStateOf<PdfForms.FormInfo?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    var values by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var flatten by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            values = emptyMap()
            result = null
        }
    }

    LaunchedEffect(source, password) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfForms.read(context, uri, password.ifBlank { null }) }
            .onSuccess {
                form = it
                openError = null
                values = it.fields.associate { field -> field.name to field.value }
            }
            .onFailure { openError = it.message; form = null }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    PdfForms.fill(context, uri, password.ifBlank { null }, values, flatten, out)
                } ?: error("Could not write the file")
            }.onSuccess {
                result = "Filled $it field${if (it == 1) "" else "s"}" +
                    if (flatten) " and flattened" else ""
                Journal.recordSaved(context, "pdf-forms", target)
                Handoff.offer(
                    target,
                    ImageBatch.displayName(context, target) ?: "document.pdf",
                    "pdf-forms",
                    Handoff.MIME_PDF,
                )
            }.onFailure { result = "Failed: ${it.message}" }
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
            subtitle = form?.let { "${it.fields.size} fields" } ?: "Fill in an interactive PDF form",
            onPick = { pick.launch(arrayOf("application/pdf")) },
        )

        openError?.let {
            DbCard {
                Text("Could not open", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                if (it.contains("password", true)) {
                    PdfLabel("Password")
                    PdfField(password, "Document password", isPassword = true) { password = it }
                }
            }
        }

        form?.let { f ->
            when {
                f.isXfa -> DbCard {
                    Text("This is an XFA form", color = c.alert, fontWeight = FontWeight.SemiBold)
                    Text(
                        "XFA forms keep their real content in an XML stream that the visible " +
                            "fields only shadow. Filling the shadow produces a file that looks " +
                            "right in some readers and blank in others, so Draftbench declines " +
                            "rather than giving you something that might silently fail.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                !f.hasForm -> DbCard {
                    Text("No form fields", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                    Text(
                        "This PDF has no interactive fields. If it is a form on paper, it is " +
                            "just a picture of one — use Watermark to stamp text onto it instead.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                else -> {
                    f.fields.forEach { field ->
                        DbCard {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    field.label,
                                    color = c.textPrimary,
                                    fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (field.required) {
                                    Text(
                                        "required",
                                        color = c.alert,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }

                            if (field.readOnly) {
                                Text(
                                    field.value.ifBlank { "—" },
                                    color = c.textTertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                                Text(
                                    "Read-only in this form",
                                    color = c.textTertiary,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            } else {
                                when (field.kind) {
                                    PdfForms.Kind.CHECKBOX -> {
                                        val on = values[field.name].isTruthy()
                                        PdfToggle("Ticked", on) { checked ->
                                            values = values + (field.name to if (checked) {
                                                field.options.firstOrNull() ?: "Yes"
                                            } else {
                                                "Off"
                                            })
                                        }
                                    }

                                    PdfForms.Kind.RADIO, PdfForms.Kind.CHOICE -> {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(top = 8.dp),
                                        ) {
                                            field.options.forEach { option ->
                                                PdfChip(option, values[field.name] == option) {
                                                    values = values + (field.name to option)
                                                }
                                            }
                                        }
                                        if (field.options.isEmpty()) {
                                            PdfField(values[field.name].orEmpty(), "Value") {
                                                values = values + (field.name to it)
                                            }
                                        }
                                    }

                                    else -> PdfField(values[field.name].orEmpty(), "Type here") {
                                        values = values + (field.name to it)
                                    }
                                }
                            }
                        }
                    }

                    DbCard {
                        PdfToggle(
                            "Flatten when saving",
                            flatten,
                            "Turns the filled values into ordinary page content. " +
                                "Nobody can change them afterwards, and nobody needs a form-capable reader.",
                        ) { flatten = it }
                    }

                    Button(
                        onClick = {
                            save.launch("${sourceName?.substringBeforeLast('.') ?: "form"}-filled.pdf")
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
                        Text("Save filled form", fontWeight = FontWeight.SemiBold)
                    }
                }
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

private fun String?.isTruthy(): Boolean =
    this != null && (equals("true", true) || equals("yes", true) || equals("on", true) || this == "1")
