package com.draftbench.tools.text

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.texttopdf.TextSource
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Feature 36 — Text Correction & Writing Checks. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextCheckScreen() {
    val c = db
    val context = LocalContext.current

    var text by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<TextCheckEngine.Report?>(null) }
    var filter by remember { mutableStateOf<TextCheckEngine.Severity?>(null) }
    var loadedName by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            text = bytes?.let { TextSource.decode(it).text }.orEmpty()
            loadedName = uri.lastPathSegment
        }
    }

    LaunchedEffect(text) {
        if (text.isBlank()) {
            report = null
            return@LaunchedEffect
        }
        delay(300)
        report = withContext(Dispatchers.Default) { TextCheckEngine.check(text) }
    }

    val visible = remember(report, filter) {
        report?.findings?.filter { filter == null || it.severity == filter }.orEmpty()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text("Paste or type text to check", color = c.textTertiary) },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = c.accent,
                unfocusedBorderColor = c.border,
                focusedContainerColor = c.surface,
                unfocusedContainerColor = c.surface,
                focusedTextColor = c.textPrimary,
                unfocusedTextColor = c.textPrimary,
                cursorColor = c.accent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp),
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Load a text file",
                color = c.accent,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { pick.launch(arrayOf("text/*")) },
            )
            if (text.isNotEmpty()) {
                Text(
                    "Clear",
                    color = c.alert,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable { text = ""; loadedName = null },
                )
            }
        }

        report?.let { r ->
            DbCard {
                Text(
                    "${r.words} words · ${r.sentences} sentences",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Average ${r.averageSentenceWords} words a sentence · about " +
                        "${r.readingMinutes} minute${if (r.readingMinutes == 1) "" else "s"} to read",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (r.averageSentenceWords > 25) {
                    Text(
                        "Sentences are long on average. Anything past about 25 words starts " +
                            "costing the reader effort.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            val problems = r.findings.count { it.severity == TextCheckEngine.Severity.PROBLEM }
            val style = r.findings.count { it.severity == TextCheckEngine.Severity.STYLE }
            val typography = r.findings.count { it.severity == TextCheckEngine.Severity.TYPOGRAPHY }

            DbCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("All ${r.findings.size}", filter == null) { filter = null }
                    Chip("Problems $problems", filter == TextCheckEngine.Severity.PROBLEM) {
                        filter = TextCheckEngine.Severity.PROBLEM
                    }
                    Chip("Style $style", filter == TextCheckEngine.Severity.STYLE) {
                        filter = TextCheckEngine.Severity.STYLE
                    }
                    Chip("Typography $typography", filter == TextCheckEngine.Severity.TYPOGRAPHY) {
                        filter = TextCheckEngine.Severity.TYPOGRAPHY
                    }
                }
            }

            if (r.findings.isEmpty()) {
                DbCard {
                    Text("Nothing found", color = c.success, fontWeight = FontWeight.SemiBold)
                    Text(
                        "No repeated words, punctuation slips or known misspellings. " +
                            "That is not the same as no mistakes — see below.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            visible.take(80).forEach { finding ->
                DbCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            finding.rule,
                            color = when (finding.severity) {
                                TextCheckEngine.Severity.PROBLEM -> c.alert
                                TextCheckEngine.Severity.STYLE -> c.textSecondary
                                TextCheckEngine.Severity.TYPOGRAPHY -> c.textTertiary
                            },
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        finding.suggestion?.takeIf { it.isNotBlank() }?.let {
                            Text("→ $it", color = c.accentLight, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Text(
                        finding.message,
                        color = c.textPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (finding.excerpt.isNotBlank()) {
                        Text(
                            finding.excerpt,
                            color = c.textTertiary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }

        DbCard {
            Text(
                "This is not a spell-checker",
                color = c.textSecondary,
                fontWeight = FontWeight.Medium,
            )
            Text(
                "It finds repeated words, punctuation and spacing slips, unbalanced brackets, " +
                    "over-long sentences and about 150 common misspellings. It does not have a " +
                    "dictionary, so an unusual typo will pass unnoticed, and it only knows " +
                    "English. A real offline checker needs roughly 14 MB of rule data, which " +
                    "is not in this build.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = db
    androidx.compose.material3.FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        shape = RoundedCornerShape(10.dp),
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            containerColor = c.surfaceAlt,
            labelColor = c.textSecondary,
            selectedContainerColor = c.accent,
            selectedLabelColor = c.onAccent,
        ),
        border = androidx.compose.material3.FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = c.border,
            selectedBorderColor = c.accent,
        ),
        modifier = Modifier.padding(bottom = 4.dp),
    )
}
