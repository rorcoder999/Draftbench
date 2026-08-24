package com.draftbench.tools.codes

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.image.ImageEngine
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CodeMode { QR, BARCODE }

/** Features 37 and 38. Same engine, different default format. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CodeScreen(mode: CodeMode) {
    val c = db
    var generating by remember { mutableStateOf(true) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Generate", generating) { generating = true }
            Chip("Read from an image", !generating) { generating = false }
        }
        if (generating) GenerateSection(mode) else ReadSection()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenerateSection(mode: CodeMode) {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var payload by remember { mutableStateOf(CodeEngine.Payload.TEXT) }
    var fields by remember { mutableStateOf(mapOf<String, String>()) }
    var spec by remember {
        mutableStateOf(
            CodeEngine.Spec(kind = if (mode == CodeMode.QR) CodeEngine.Kind.QR else CodeEngine.Kind.CODE_128),
        )
    }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var rendered by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }

    val isQr = spec.kind == CodeEngine.Kind.QR
    val content = remember(payload, fields) { CodeEngine.buildPayload(payload, fields) }

    LaunchedEffect(content, spec) {
        if (content.isBlank()) {
            preview = null
            rendered = null
            error = null
            return@LaunchedEffect
        }
        val result = runCatching {
            withContext(Dispatchers.Default) {
                CodeEngine.encode(content, spec.copy(sizePx = 720))
            }
        }
        result.onSuccess {
            rendered = it
            preview = it.asImageBitmap()
            error = null
        }.onFailure {
            preview = null
            rendered = null
            error = it.message ?: "Could not encode that"
        }
        saved = null
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png"),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    val full = CodeEngine.encode(content, spec)
                    context.contentResolver.openOutputStream(target)?.use { out ->
                        ImageEngine.encode(
                            full,
                            ImageEngine.Encoding(format = ImageEngine.OutFormat.PNG),
                            out,
                        )
                    } ?: error("Could not write the file")
                    full.recycle()
                }
            }.onSuccess { saved = "Saved as PNG" }
                .onFailure { error = it.message }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        preview?.let { bmp ->
            DbCard {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Generated code preview",
                        modifier = Modifier
                            .fillMaxWidth(if (spec.kind.square) 0.7f else 1f)
                            .aspectRatio(if (spec.kind.square) 1f else 2.4f)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                }
            }
        }

        error?.let {
            DbCard {
                Text("Cannot encode this", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }

        DbCard {
            if (isQr || spec.kind == CodeEngine.Kind.DATA_MATRIX || spec.kind == CodeEngine.Kind.AZTEC) {
                Label("Content type")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CodeEngine.Payload.entries.forEach { p ->
                        Chip(p.label, payload == p) { payload = p; fields = emptyMap() }
                    }
                }
            }

            fieldsFor(payload).forEach { (key, hint) ->
                Field(hint, fields[key].orEmpty()) { fields = fields + (key to it) }
            }

            Label("Format")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CodeEngine.Kind.entries
                    .filter { if (mode == CodeMode.QR) it.square else true }
                    .forEach { k -> Chip(k.label, spec.kind == k) { spec = spec.copy(kind = k) } }
            }

            if (isQr) {
                Label("Error correction — recovers ~${spec.ec.recoverable}% of damage")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CodeEngine.Ec.entries.forEach { e ->
                        Chip(e.label, spec.ec == e) { spec = spec.copy(ec = e) }
                    }
                }
                Text(
                    "Higher correction survives a scuffed print or a logo, at the cost of a denser code.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            Label("Colours")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "Classic" to (android.graphics.Color.BLACK to android.graphics.Color.WHITE),
                    "Draftbench" to (0xFF0F1520.toInt() to 0xFFFFFFFF.toInt()),
                    "Blue" to (0xFF3D5FA8.toInt() to 0xFFFFFFFF.toInt()),
                    "Inverted" to (android.graphics.Color.WHITE to android.graphics.Color.BLACK),
                ).forEach { (name, pair) ->
                    Chip(name, spec.foreground == pair.first && spec.background == pair.second) {
                        spec = spec.copy(foreground = pair.first, background = pair.second)
                    }
                }
            }
            Text(
                "Scanners need contrast. A light code on a dark background fails on many readers.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        Button(
            onClick = { save.launch("code-${System.currentTimeMillis() / 1000}.png") },
            enabled = rendered != null,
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
            Text("Save as PNG", fontWeight = FontWeight.SemiBold)
        }

        saved?.let {
            Text(it, color = c.success, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ReadSection() {
    val c = db
    val context = LocalContext.current

    var image by remember { mutableStateOf<Uri?>(null) }
    var results by remember { mutableStateOf<List<CodeEngine.Decoded>>(emptyList()) }
    var scanned by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            image = uri
            scanned = false
        }
    }

    LaunchedEffect(image) {
        val uri = image ?: return@LaunchedEffect
        busy = true
        results = runCatching {
            withContext(Dispatchers.Default) {
                val bitmap = ImageEngine.decode(context, uri, 1600)
                val found = CodeEngine.decodeAll(bitmap)
                bitmap.recycle()
                found
            }
        }.getOrDefault(emptyList())
        scanned = true
        busy = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(140.dp)
                .border(1.dp, if (image == null) c.accentMuted else c.border, RoundedCornerShape(16.dp))
                .background(c.surface, RoundedCornerShape(16.dp))
                .clickable { pick.launch(arrayOf("image/*")) },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (image == null) "Tap to choose a photo or screenshot" else "Choose another image",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (busy) "Scanning…" else "Every code found in the picture is listed",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (scanned && results.isEmpty()) {
            DbCard {
                Text("No codes found", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(
                    "Try a sharper or more square-on photo. Glare and heavy angles defeat the decoder. " +
                        "There is no camera scanning yet — this reads existing images.",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        results.forEachIndexed { index, r ->
            DbCard {
                Text(
                    "${index + 1} · ${r.format}",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    r.text,
                    color = c.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    "Copy",
                    color = c.accent,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .clickable {
                            val clip = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as? android.content.ClipboardManager
                            clip?.setPrimaryClip(
                                android.content.ClipData.newPlainText("Draftbench", r.text),
                            )
                        },
                )
            }
        }
    }
}

private fun fieldsFor(payload: CodeEngine.Payload): List<Pair<String, String>> = when (payload) {
    CodeEngine.Payload.TEXT -> listOf("text" to "Text")
    CodeEngine.Payload.URL -> listOf("url" to "Address")
    CodeEngine.Payload.WIFI -> listOf(
        "ssid" to "Network name",
        "password" to "Password",
        "security" to "Security (WPA, WEP or nopass)",
    )
    CodeEngine.Payload.CONTACT -> listOf(
        "name" to "Full name",
        "org" to "Organisation",
        "phone" to "Phone",
        "email" to "Email",
    )
    CodeEngine.Payload.EMAIL -> listOf("email" to "Address", "subject" to "Subject")
    CodeEngine.Payload.SMS -> listOf("phone" to "Number", "text" to "Message")
    CodeEngine.Payload.PHONE -> listOf("phone" to "Number")
    CodeEngine.Payload.GEO -> listOf("lat" to "Latitude", "lon" to "Longitude")
}

@Composable
private fun Field(hint: String, value: String, onChange: (String) -> Unit) {
    val c = db
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = hint != "Text" && hint != "Message",
        placeholder = { Text(hint, color = c.textTertiary) },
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
            .padding(top = 8.dp),
    )
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        color = db.textSecondary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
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
