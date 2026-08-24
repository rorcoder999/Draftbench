package com.draftbench.tools.rename

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Run {
    data object Idle : Run
    data class Working(val done: Int, val total: Int) : Run
    data class Done(val renamed: Int, val failed: List<String>) : Run
    data class Failed(val message: String) : Run
}

/** Feature 40 — Batch Rename. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchRenameScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var folder by remember { mutableStateOf<Uri?>(null) }
    var folderName by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<RenameEngine.Entry>>(emptyList()) }
    var options by remember { mutableStateOf(RenameEngine.Options()) }
    var state by remember { mutableStateOf<Run>(Run.Idle) }

    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        folder = tree
        state = Run.Idle
        val dir = DocumentFile.fromTreeUri(context, tree)
        folderName = dir?.name
        entries = dir?.listFiles()
            ?.filter { it.isFile }
            ?.map { RenameEngine.Entry(it.name ?: "unnamed", it.lastModified(), it.length()) }
            .orEmpty()
    }

    val planned = remember(entries, options) {
        RenameEngine.resolveCollisions(
            RenameEngine.plan(entries, folderName ?: "folder", options),
        )
    }
    val changing = planned.count { !it.unchanged }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (folder == null) 148.dp else 88.dp)
                .border(1.dp, if (folder == null) c.accentMuted else c.border, RoundedCornerShape(16.dp))
                .background(c.surface, RoundedCornerShape(16.dp))
                .clickable { pickFolder.launch(null) },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    folderName ?: "Tap to choose a folder",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (folder == null) {
                        "Every file directly inside it can be renamed"
                    } else {
                        "${entries.size} file${if (entries.size == 1) "" else "s"}"
                    },
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        DbCard {
            Text("Pattern", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(
                value = options.pattern,
                onValueChange = { options = options.copy(pattern = it) },
                singleLine = true,
                placeholder = { Text("{name}", color = c.textTertiary) },
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                RenameEngine.TOKENS.forEach { (token, _) ->
                    Text(
                        token,
                        color = c.accent,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .background(c.surfaceAlt, RoundedCornerShape(6.dp))
                            .clickable { options = options.copy(pattern = options.pattern + token) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Text(
                RenameEngine.TOKENS.joinToString("  ·  ") { "${it.first} ${it.second}" },
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )

            Text(
                "Find and replace",
                color = c.textSecondary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 14.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                OutlinedTextField(
                    value = options.findRegex,
                    onValueChange = { options = options.copy(findRegex = it) },
                    singleLine = true,
                    placeholder = { Text("regex", color = c.textTertiary) },
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.padding(4.dp))
                OutlinedTextField(
                    value = options.replaceWith,
                    onValueChange = { options = options.copy(replaceWith = it) },
                    singleLine = true,
                    placeholder = { Text("with", color = c.textTertiary) },
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f),
                )
            }
            if (options.findRegex.isNotBlank() &&
                runCatching { Regex(options.findRegex) }.isFailure
            ) {
                Text(
                    "That is not a valid regular expression, so it is being ignored.",
                    color = c.alert,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            Toggle("Natural order (file2 before file10)", options.naturalSort) {
                options = options.copy(naturalSort = it)
            }
            Toggle("Lowercase everything", options.lowercase) {
                options = options.copy(lowercase = it)
            }
        }

        if (planned.isNotEmpty()) {
            DbCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Preview", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "$changing of ${planned.size} will change",
                        color = if (changing > 0) c.accentLight else c.textTertiary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                planned.take(12).forEach { p ->
                    Column(Modifier.padding(top = 8.dp)) {
                        Text(
                            p.from,
                            color = c.textTertiary,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "→ ${p.to}",
                            color = if (p.unchanged) c.textTertiary else c.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (planned.size > 12) {
                    Text(
                        "and ${planned.size - 12} more",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    "Renaming cannot be undone by running this again — check the preview.",
                    color = c.alert,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }

        val working = state is Run.Working
        Button(
            onClick = {
                val tree = folder ?: return@Button
                scope.launch {
                    state = Run.Working(0, changing)
                    runCatching {
                        withContext(Dispatchers.Default) {
                            val dir = DocumentFile.fromTreeUri(context, tree)
                                ?: error("That folder is not writable")
                            val byName = dir.listFiles().filter { it.isFile }.associateBy { it.name }
                            val failed = mutableListOf<String>()
                            var done = 0
                            planned.filter { !it.unchanged }.forEach { p ->
                                val file = byName[p.from]
                                val ok = file != null && runCatching { file.renameTo(p.to) }.getOrDefault(false)
                                if (!ok) failed += p.from
                                done++
                                state = Run.Working(done, changing)
                            }
                            (changing - failed.size) to failed
                        }
                    }.onSuccess { (renamed, failed) ->
                        state = Run.Done(renamed, failed)
                        val dir = DocumentFile.fromTreeUri(context, tree)
                        folderName = dir?.name
                        entries = dir?.listFiles()
                            ?.filter { it.isFile }
                            ?.map { RenameEngine.Entry(it.name ?: "unnamed", it.lastModified(), it.length()) }
                            .orEmpty()
                    }.onFailure { state = Run.Failed(it.message ?: "Failed") }
                }
            },
            enabled = folder != null && changing > 0 && !working,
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
                if (working) "Renaming…" else "Rename $changing file${if (changing == 1) "" else "s"}",
                fontWeight = FontWeight.SemiBold,
            )
        }

        when (val s = state) {
            is Run.Working -> ThinProgress(if (s.total == 0) 0f else s.done.toFloat() / s.total)

            is Run.Done -> DbCard {
                Text("Renamed", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${s.renamed} file${if (s.renamed == 1) "" else "s"}",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (s.failed.isNotEmpty()) {
                    Text(
                        "Could not rename ${s.failed.size}: ${s.failed.take(5).joinToString()}. " +
                            "Some providers refuse renames on files they did not create.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            is Run.Failed -> DbCard {
                Text("Rename failed", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(s.message, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }

            Run.Idle -> Unit
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = db.accent,
    unfocusedBorderColor = db.border,
    focusedContainerColor = db.surfaceAlt,
    unfocusedContainerColor = db.surfaceAlt,
    focusedTextColor = db.textPrimary,
    unfocusedTextColor = db.textPrimary,
    cursorColor = db.accent,
)

@Composable
private fun Toggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = db
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = c.textPrimary, style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccent,
                checkedTrackColor = c.accent,
                uncheckedThumbColor = c.textTertiary,
                uncheckedTrackColor = c.surfaceAlt,
                uncheckedBorderColor = c.border,
            ),
        )
    }
}
