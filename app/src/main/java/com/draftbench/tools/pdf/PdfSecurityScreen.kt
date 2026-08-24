package com.draftbench.tools.pdf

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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

/** Feature 19 — PDF Encryption & Protection. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfSecurityScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<PdfToolkit.Info?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }

    var currentPassword by remember { mutableStateOf("") }
    var userPassword by remember { mutableStateOf("") }
    var ownerPassword by remember { mutableStateOf("") }
    var permissions by remember { mutableStateOf(PdfToolkit.Permissions()) }
    var keyLength by remember { mutableIntStateOf(256) }
    var removing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            info = null
            result = null
        }
    }

    LaunchedEffect(source, currentPassword) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfToolkit.read(context, uri, currentPassword.ifBlank { null }) }
            .onSuccess {
                info = it
                openError = null
                removing = it.encrypted
            }
            .onFailure { openError = it.message; info = null }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    if (removing) {
                        PdfToolkit.removePassword(context, uri, currentPassword, out)
                    } else {
                        PdfToolkit.encrypt(
                            context, uri, currentPassword.ifBlank { null },
                            userPassword, ownerPassword, permissions, keyLength, out,
                        )
                    }
                } ?: error("Could not write the file")
            }.onSuccess {
                result = if (removing) "Password removed" else "Encrypted with AES-$keyLength"
                Journal.recordSaved(context, "pdf-encrypt", target)
                Handoff.offer(
                    target,
                    ImageBatch.displayName(context, target) ?: "document.pdf",
                    "pdf-encrypt",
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
            subtitle = when {
                info?.encrypted == true -> "Already password-protected"
                info != null -> "${info!!.pages} pages · not protected"
                else -> "Add or remove a password"
            },
            onPick = { pick.launch(arrayOf("application/pdf")) },
        )

        if (openError != null || info?.encrypted == true) {
            DbCard {
                Text(
                    if (openError != null) "This PDF needs its password" else "Current password",
                    color = if (openError != null) c.alert else c.textSecondary,
                    fontWeight = FontWeight.SemiBold,
                )
                PdfField(currentPassword, "Password", isPassword = true) { currentPassword = it }
                Text(
                    "Draftbench cannot open a PDF without its password, and does not try to " +
                        "guess one. That is deliberate.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        info?.let {
            DbCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfChip("Add protection", !removing) { removing = false }
                    PdfChip("Remove password", removing) { removing = true }
                }

                if (!removing) {
                    PdfLabel("Password to open")
                    PdfField(userPassword, "Leave blank to allow opening", isPassword = true) {
                        userPassword = it
                    }
                    PdfLabel("Owner password")
                    PdfField(ownerPassword, "Controls the permissions below", isPassword = true) {
                        ownerPassword = it
                    }
                    Text(
                        "Anyone with the owner password can change these restrictions. " +
                            "If you leave it blank the open password is used, which means " +
                            "the restrictions are advisory only.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )

                    PdfLabel("Allow")
                    PdfToggle("Printing", permissions.allowPrint) {
                        permissions = permissions.copy(allowPrint = it)
                    }
                    PdfToggle("Copying text", permissions.allowCopy) {
                        permissions = permissions.copy(allowCopy = it)
                    }
                    PdfToggle("Editing content", permissions.allowModify) {
                        permissions = permissions.copy(allowModify = it)
                    }
                    PdfToggle("Annotating and filling forms", permissions.allowAnnotate) {
                        permissions = permissions.copy(allowAnnotate = it)
                    }
                    Text(
                        "Extraction for screen readers stays permitted whatever you choose — " +
                            "locking out assistive technology is not a security measure.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )

                    PdfLabel("Encryption strength")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(128, 256).forEach { bits ->
                            PdfChip("AES-$bits", keyLength == bits) { keyLength = bits }
                        }
                    }
                    if (keyLength == 128) {
                        Text(
                            "128-bit is for readers too old to handle AES-256. Prefer 256.",
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                } else {
                    Text(
                        "Saves an unprotected copy. The original file is left as it is.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            val ready = if (removing) currentPassword.isNotBlank() else
                userPassword.isNotBlank() || ownerPassword.isNotBlank()

            Button(
                onClick = {
                    val base = sourceName?.substringBeforeLast('.') ?: "document"
                    save.launch(if (removing) "$base-open.pdf" else "$base-protected.pdf")
                },
                enabled = ready,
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
                Text(
                    if (removing) "Remove password and save" else "Encrypt and save",
                    fontWeight = FontWeight.SemiBold,
                )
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
