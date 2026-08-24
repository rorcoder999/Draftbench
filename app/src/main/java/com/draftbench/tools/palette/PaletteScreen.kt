package com.draftbench.tools.palette

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Feature 27 — Colour Picker & Palette. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaletteScreen() {
    val c = db
    val context = LocalContext.current

    var image by remember { mutableStateOf<Uri?>(null) }
    var imageName by remember { mutableStateOf<String?>(null) }
    var count by remember { mutableIntStateOf(8) }
    var swatches by remember { mutableStateOf<List<PaletteEngine.Swatch>>(emptyList()) }
    var selected by remember { mutableStateOf<PaletteEngine.Swatch?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            image = uri
            imageName = ImageBatch.displayName(context, uri)
            selected = null
        }
    }

    LaunchedEffect(image, count) {
        val uri = image ?: return@LaunchedEffect
        busy = true
        error = null
        val result = runCatching {
            withContext(Dispatchers.Default) {
                // 220 px is plenty: dominant colour is a property of the whole
                // frame, and clustering full resolution would cost seconds.
                val bitmap = ImageEngine.decode(context, uri, 220)
                val out = PaletteEngine.extract(bitmap, count)
                if (!bitmap.isRecycled) bitmap.recycle()
                out
            }
        }
        result.onSuccess { swatches = it; selected = it.firstOrNull() }
            .onFailure { error = it.message ?: "Could not read that image"; swatches = emptyList() }
        busy = false
    }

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
                .height(if (image == null) 148.dp else 84.dp)
                .border(1.dp, if (image == null) c.accentMuted else c.border, RoundedCornerShape(16.dp))
                .background(c.surface, RoundedCornerShape(16.dp))
                .clickable { pick.launch(arrayOf("image/*")) },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    imageName ?: "Tap to choose an image",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (busy) "Reading colours…" else "Dominant colours, harmonies and contrast",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        error?.let {
            DbCard {
                Text("Could not read that image", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (swatches.isNotEmpty()) {
            DbCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Swatches", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Copy all",
                        color = c.accent,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable {
                            copy(context, PaletteEngine.asCss(swatches), "Draftbench palette")
                        },
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    listOf(4, 6, 8, 12).forEach { n ->
                        FilterChip(
                            selected = count == n,
                            onClick = { count = n },
                            label = { Text("$n", style = MaterialTheme.typography.labelMedium) },
                            shape = RoundedCornerShape(10.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = c.surfaceAlt,
                                labelColor = c.textSecondary,
                                selectedContainerColor = c.accent,
                                selectedLabelColor = c.onAccent,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = count == n,
                                borderColor = c.border,
                                selectedBorderColor = c.accent,
                            ),
                        )
                    }
                }

                // Proportional bar: width tracks how much of the image each
                // colour actually occupies, which is the useful part.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp)),
                ) {
                    swatches.forEach { s ->
                        Box(
                            Modifier
                                .weight(s.share.coerceAtLeast(0.02f))
                                .height(44.dp)
                                .background(Color(s.color))
                                .clickable { selected = s },
                        )
                    }
                }

                swatches.forEach { s ->
                    SwatchRow(s, s == selected) {
                        selected = s
                        copy(context, s.hex, "Copied ${s.hex}")
                    }
                }
            }

            selected?.let { s ->
                DbCard {
                    Text(
                        "${s.hex} · ${PaletteEngine.hueName(s.color)}",
                        color = c.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        s.rgb,
                        color = c.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )

                    Text(
                        "Contrast",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    ContrastRow("White text", s.contrastAgainst(android.graphics.Color.WHITE))
                    ContrastRow("Black text", s.contrastAgainst(android.graphics.Color.BLACK))

                    Text(
                        "Harmonies",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
                    )
                    PaletteEngine.harmonies(s.color).forEach { h ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                h.name,
                                color = c.textTertiary,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.width(140.dp),
                            )
                            h.colors.forEach { col ->
                                Box(
                                    Modifier
                                        .padding(end = 6.dp)
                                        .size(26.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(col))
                                        .clickable {
                                            copy(
                                                context,
                                                String.format("#%06X", col and 0xFFFFFF),
                                                "Copied",
                                            )
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwatchRow(s: PaletteEngine.Swatch, isSelected: Boolean, onClick: () -> Unit) {
    val c = db
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (isSelected) c.surfaceAlt else Color.Transparent)
            .clickable { onClick() }
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(s.color))
                .border(1.dp, c.border, RoundedCornerShape(8.dp)),
        )
        Column(Modifier.padding(start = 10.dp)) {
            Text(
                s.hex,
                color = c.textPrimary,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "${(s.share * 100).roundToInt()}% of the image · tap to copy",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ContrastRow(label: String, ratio: Double) {
    val c = db
    val rounded = (ratio * 10).roundToInt() / 10.0
    val verdict = when {
        ratio >= 7.0 -> "AAA"
        ratio >= 4.5 -> "AA"
        ratio >= 3.0 -> "AA large text only"
        else -> "fails"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
        Text(
            "$rounded:1 · $verdict",
            color = if (ratio >= 4.5) c.success else if (ratio >= 3.0) c.textSecondary else c.alert,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun copy(context: Context, text: String, @Suppress("UNUSED_PARAMETER") toast: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("Draftbench", text))
}
