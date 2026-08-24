package com.draftbench.tools.pdf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.draftbench.ui.theme.db

/** Shared pieces for the Category B screens, so four tools look like one app. */

@Composable
fun PdfDropzone(
    name: String?,
    subtitle: String,
    onPick: () -> Unit,
) {
    val c = db
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (name == null) 148.dp else 88.dp)
            .border(1.dp, if (name == null) c.accentMuted else c.border, RoundedCornerShape(16.dp))
            .background(c.surface, RoundedCornerShape(16.dp))
            .clickable { onPick() },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                name ?: "Tap to choose a PDF",
                color = c.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Text(
                subtitle,
                color = c.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
fun PdfLabel(text: String) {
    Text(
        text,
        color = db.textSecondary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
    )
}

@Composable
fun PdfField(
    value: String,
    hint: String,
    isPassword: Boolean = false,
    onChange: (String) -> Unit,
) {
    val c = db
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(hint, color = c.textTertiary) },
        visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.accent,
            unfocusedBorderColor = c.border,
            focusedContainerColor = c.surfaceAlt,
            unfocusedContainerColor = c.surfaceAlt,
            focusedTextColor = c.textPrimary,
            unfocusedTextColor = c.textPrimary,
            cursorColor = c.accent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    )
}

@Composable
fun PdfToggle(title: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    val c = db
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.padding(end = 12.dp)) {
            Text(title, color = c.textPrimary, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) {
                Text(detail, color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
            }
        }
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

@Composable
fun PdfChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = db
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        shape = RoundedCornerShape(10.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = c.surfaceAlt,
            labelColor = c.textSecondary,
            selectedContainerColor = c.accent,
            selectedLabelColor = c.onAccent,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = c.border,
            selectedBorderColor = c.accent,
        ),
        modifier = Modifier.padding(bottom = 4.dp),
    )
}
