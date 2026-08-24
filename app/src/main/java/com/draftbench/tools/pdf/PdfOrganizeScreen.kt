package com.draftbench.tools.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Handoff
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageBatch
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.HandoffOffer
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PageState(val sourceIndex: Int, val rotation: Int = 0, val selected: Boolean = true)

/** Feature 9 — Organize Pages: reorder, rotate, delete, extract. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfOrganizeScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<PdfToolkit.Info?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pages by remember { mutableStateOf<List<PageState>>(emptyList()) }
    var thumbs by remember { mutableStateOf<Map<Int, ImageBitmap>>(emptyMap()) }
    var extracting by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            pages = emptyList()
            thumbs = emptyMap()
            result = null
        }
    }

    LaunchedEffect(source, password) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfToolkit.read(context, uri, password.ifBlank { null }) }
            .onSuccess {
                info = it
                error = null
                pages = (0 until it.pages).map { index -> PageState(index) }
            }
            .onFailure { error = it.message; info = null }
    }

    // Thumbnails come from the platform renderer, which refuses encrypted files.
    // Losing them is not fatal — the list still works with page numbers.
    LaunchedEffect(info) {
        val uri = source ?: return@LaunchedEffect
        val count = info?.pages ?: return@LaunchedEffect
        if (info?.encrypted == true) return@LaunchedEffect
        thumbs = withContext(Dispatchers.IO) {
            runCatching { renderThumbnails(context, uri, count) }.getOrDefault(emptyMap())
        }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        val uri = source
        if (target == null || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    if (extracting) {
                        PdfToolkit.extract(
                            context, uri, password.ifBlank { null },
                            pages.filter { it.selected }.map { it.sourceIndex }, out,
                        )
                    } else {
                        PdfToolkit.reorganize(
                            context, uri, password.ifBlank { null },
                            pages.filter { it.selected }
                                .map { PdfToolkit.PageRef(it.sourceIndex, it.rotation) },
                            out,
                        )
                    }
                } ?: error("Could not write the file")
            }.onSuccess {
                result = "Saved $it pages"
                Journal.recordSaved(context, "organize", target, it)
                Handoff.offer(
                    target,
                    ImageBatch.displayName(context, target) ?: "document.pdf",
                    "organize",
                    Handoff.MIME_PDF,
                )
            }.onFailure { result = "Failed: ${it.message}" }
        }
    }

    val kept = pages.count { it.selected }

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
            subtitle = info?.let { "${it.pages} pages · keeping $kept" }
                ?: "Reorder, rotate, delete or extract pages",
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

        if (pages.isNotEmpty()) {
            DbCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickAction("Reverse") { pages = pages.reversed() }
                    QuickAction("Select all") { pages = pages.map { it.copy(selected = true) } }
                    QuickAction("Odd only") {
                        pages = pages.map { it.copy(selected = it.sourceIndex % 2 == 0) }
                    }
                    QuickAction("Even only") {
                        pages = pages.map { it.copy(selected = it.sourceIndex % 2 == 1) }
                    }
                    QuickAction("Rotate all") {
                        pages = pages.map { it.copy(rotation = (it.rotation + 90) % 360) }
                    }
                }

                pages.forEachIndexed { index, page ->
                    PageRow(
                        position = index + 1,
                        page = page,
                        thumbnail = thumbs[page.sourceIndex],
                        canMoveUp = index > 0,
                        canMoveDown = index < pages.size - 1,
                        onUp = {
                            pages = pages.toMutableList().apply { add(index - 1, removeAt(index)) }
                        },
                        onDown = {
                            pages = pages.toMutableList().apply { add(index + 1, removeAt(index)) }
                        },
                        onRotate = {
                            pages = pages.toMutableList().also {
                                it[index] = page.copy(rotation = (page.rotation + 90) % 360)
                            }
                        },
                        onToggle = {
                            pages = pages.toMutableList().also {
                                it[index] = page.copy(selected = !page.selected)
                            }
                        },
                    )
                }
            }
        }

        if (pages.isNotEmpty()) {
            Button(
                onClick = {
                    extracting = false
                    save.launch("${sourceName?.substringBeforeLast('.') ?: "document"}-organized.pdf")
                },
                enabled = kept > 0,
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
                Text("Save $kept pages", fontWeight = FontWeight.SemiBold)
            }

            OutlinedButton(
                onClick = {
                    extracting = true
                    save.launch("${sourceName?.substringBeforeLast('.') ?: "document"}-extract.pdf")
                },
                enabled = kept > 0,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Extract the kept pages to a new file", color = c.accent)
            }
            Text(
                "Extract copies the selected pages out without their rotation changes. " +
                    "Save applies everything, including rotation.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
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

@Composable
private fun PageRow(
    position: Int,
    page: PageState,
    thumbnail: ImageBitmap?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRotate: () -> Unit,
    onToggle: () -> Unit,
) {
    val c = db
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 38.dp, height = 50.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(c.surfaceAlt)
                .border(1.dp, c.border, RoundedCornerShape(6.dp))
                .clickable { onToggle() },
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .rotate(page.rotation.toFloat()),
                )
            } else {
                Text(
                    "${page.sourceIndex + 1}",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (!page.selected) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(c.background.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", color = c.alert, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
        ) {
            Text(
                if (page.selected) "Position $position" else "Removed",
                color = if (page.selected) c.textPrimary else c.textTertiary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                "Source page ${page.sourceIndex + 1}" +
                    if (page.rotation != 0) " · rotated ${page.rotation}°" else "",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        SmallButton("⟳", "Rotate page ${page.sourceIndex + 1}", true, onRotate)
        SmallButton("▲", "Move page ${page.sourceIndex + 1} up", canMoveUp, onUp)
        SmallButton("▼", "Move page ${page.sourceIndex + 1} down", canMoveDown, onDown)
    }
}

@Composable
private fun SmallButton(glyph: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = db
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) c.surfaceAlt else c.background)
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph,
            color = if (enabled) c.accent else c.textTertiary,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun QuickAction(label: String, onClick: () -> Unit) {
    val c = db
    Text(
        label,
        color = c.accent,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(c.surfaceAlt)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** Small previews via the platform renderer; capped so a 500-page file stays usable. */
private fun renderThumbnails(
    context: android.content.Context,
    uri: Uri,
    count: Int,
): Map<Int, ImageBitmap> {
    val limit = minOf(count, 120)
    val out = mutableMapOf<Int, ImageBitmap>()
    val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return out
    descriptor.use { fd ->
        PdfRenderer(fd).use { renderer ->
            for (index in 0 until limit) {
                val page = renderer.openPage(index)
                val width = 76
                val height = (width * page.height.toFloat() / page.width).toInt().coerceAtLeast(24)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                out[index] = bitmap.asImageBitmap()
            }
        }
    }
    return out
}
