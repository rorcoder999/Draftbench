package com.draftbench.tools.vault

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Vault
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.pdf.PdfField
import com.draftbench.tools.pdf.PdfLabel
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Feature 47 — Encrypted Local Vault. */
@Composable
fun VaultScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var session by remember { mutableStateOf<Vault.Session?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var acknowledged by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf<List<Vault.Item>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<Vault.Item?>(null) }

    val vaultExists = remember(session, message) { Vault.exists(context) }

    fun refresh() {
        items = Vault.list(context)
    }

    val addFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val active = session ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            var added = 0
            uris.forEach { uri ->
                runCatching {
                    Vault.add(
                        context,
                        active,
                        uri,
                        ImageBatch.displayName(context, uri) ?: "file",
                        context.contentResolver.getType(uri) ?: "application/octet-stream",
                    )
                }.onSuccess { added++ }
            }
            refresh()
            message = "Added $added file${if (added == 1) "" else "s"}"
            busy = false
        }
    }

    val exportFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { target ->
        val active = session
        val item = pendingExport
        if (target == null || active == null || item == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    Vault.extract(context, active, item, out)
                } ?: error("Could not write the file")
            }.onSuccess { message = "Exported ${item.name}" }
                .onFailure { message = "Export failed: ${it.message}" }
            pendingExport = null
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
        if (session == null) {
            DbCard {
                Text(
                    if (vaultExists) "Unlock the vault" else "Set up the vault",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    if (vaultExists) {
                        "Files here are encrypted with AES-256-GCM. They are invisible to " +
                            "other apps and to the gallery."
                    } else {
                        "A private, encrypted area on this device. Nothing is uploaded — " +
                            "there is nowhere to upload to."
                    },
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )

                PdfLabel("Passphrase")
                PdfField(passphrase, "At least eight characters", isPassword = true) { passphrase = it }

                if (!vaultExists) {
                    PdfLabel("Confirm passphrase")
                    PdfField(confirm, "Type it again", isPassword = true) { confirm = it }

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp)
                            .clickable { acknowledged = !acknowledged },
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            if (acknowledged) "☑" else "☐",
                            color = if (acknowledged) c.accent else c.textTertiary,
                            modifier = Modifier.padding(end = 10.dp),
                        )
                        Text(
                            "I understand that if I forget this passphrase, these files are " +
                                "gone for good. There is no reset, no recovery code, and no " +
                                "way for anyone — including Draftbench — to get them back.",
                            color = c.alert,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            runCatching {
                                if (vaultExists) {
                                    Vault.unlock(context, passphrase)
                                } else {
                                    Vault.create(context, passphrase)
                                }
                            }.onSuccess {
                                session = it
                                passphrase = ""
                                confirm = ""
                                refresh()
                                message = null
                            }.onFailure { message = it.message }
                            busy = false
                        }
                    },
                    enabled = !busy && passphrase.isNotBlank() &&
                        (vaultExists || (passphrase == confirm && acknowledged && passphrase.length >= 8)),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.accent,
                        contentColor = c.onAccent,
                        disabledContainerColor = c.surfaceAlt,
                        disabledContentColor = c.textTertiary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(top = 0.dp),
                ) {
                    Text(
                        when {
                            busy -> "Working…"
                            vaultExists -> "Unlock"
                            else -> "Create vault"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (!vaultExists && passphrase.isNotEmpty() && passphrase.length < 8) {
                    Text(
                        "Too short — eight characters minimum.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (!vaultExists && confirm.isNotEmpty() && confirm != passphrase) {
                    Text(
                        "The two passphrases do not match.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            DbCard {
                Text("How it works", color = c.textSecondary, fontWeight = FontWeight.Medium)
                Text(
                    "Your passphrase is stretched into a key with PBKDF2 (210,000 rounds) and " +
                        "each file is encrypted with AES-256-GCM under its own random nonce. " +
                        "GCM authenticates as well as encrypts, so a tampered file refuses to " +
                        "open rather than decrypting into rubbish. The key exists only in " +
                        "memory while the vault is unlocked.",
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
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Unlocked", color = c.success, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${items.size} file${if (items.size == 1) "" else "s"} · " +
                                formatBytes(Vault.totalBytes(context)),
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        "Lock",
                        color = c.accent,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable {
                            session = null
                            items = emptyList()
                            message = null
                        },
                    )
                }
            }

            Button(
                onClick = { addFile.launch(arrayOf("*/*")) },
                enabled = !busy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.accent,
                    contentColor = c.onAccent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text(if (busy) "Encrypting…" else "Add files", fontWeight = FontWeight.SemiBold)
            }

            if (items.isEmpty()) {
                DbCard {
                    Text("Empty", color = c.textSecondary, fontWeight = FontWeight.Medium)
                    Text(
                        "Files you add are encrypted immediately. The originals are left " +
                            "where they are — delete them yourself if you want only the " +
                            "encrypted copy to exist.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            items.forEach { item ->
                DbCard {
                    Text(
                        item.name,
                        color = c.textPrimary,
                        fontWeight = FontWeight.Medium,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "${formatBytes(item.originalBytes)} · added ${
                            SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
                                .format(Date(item.addedAt))
                        }",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Row(
                        Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                pendingExport = item
                                exportFile.launch(item.name)
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Export", color = c.accent)
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    Vault.remove(context, item)
                                    refresh()
                                    message = "Removed ${item.name}"
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Delete", color = c.alert)
                        }
                    }
                }
            }
        }

        message?.let {
            DbCard {
                Text(
                    it,
                    color = if (it.contains("failed", true) || it.contains("not", true)) c.alert else c.success,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
