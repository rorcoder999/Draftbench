package com.draftbench.tools.imagestopdf

import android.net.Uri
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Page ordering for feature 1.
 *
 * Reordering uses explicit up/down controls rather than drag-and-drop. Dragging
 * inside an already-scrolling column is fiddly on a phone, and it is invisible to
 * TalkBack; buttons work for everyone and announce what they do (spec, tool 57).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageOrderEditor(
    images: List<Uri>,
    onReorder: (List<Uri>) -> Unit,
    onClear: () -> Unit,
) {
    val c = db
    val context = LocalContext.current

    var thumbnails by remember { mutableStateOf<Map<Uri, ImageBitmap>>(emptyMap()) }
    var names by remember { mutableStateOf<Map<Uri, String>>(emptyMap()) }

    LaunchedEffect(images) {
        val missing = images.filter { it !in thumbnails }
        if (missing.isEmpty()) return@LaunchedEffect
        val decoded = withContext(Dispatchers.Default) {
            missing.associateWith { uri ->
                runCatching {
                    // 128 px is enough to recognise a page at this size, and keeps
                    // a 200-image selection inside a few megabytes of heap.
                    ImageEngine.decode(context, uri, 128).asImageBitmap()
                }.getOrNull()
            }
        }
        thumbnails = thumbnails + decoded.filterValues { it != null }.mapValues { it.value!! }
        names = names + missing.associateWith { ImageBatch.displayName(context, it) ?: "image" }
    }

    DbCard {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${images.size} page${if (images.size == 1) "" else "s"}",
                color = c.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Text(
                "Clear",
                color = c.alert,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { onClear() },
            )
        }

        if (images.size > 1) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                QuickAction("Reverse") { onReorder(images.reversed()) }
                QuickAction("Sort A–Z") {
                    onReorder(images.sortedBy { names[it]?.lowercase() ?: it.toString() })
                }
                QuickAction("Sort by number") {
                    // "page2" before "page10" — plain alphabetical gets this wrong,
                    // and scanned pages are almost always numbered.
                    onReorder(images.sortedWith(naturalOrder(names)))
                }
            }
        }

        images.forEachIndexed { index, uri ->
            PageRow(
                index = index,
                total = images.size,
                name = names[uri] ?: "image",
                thumbnail = thumbnails[uri],
                onUp = {
                    if (index > 0) {
                        onReorder(images.toMutableList().apply { add(index - 1, removeAt(index)) })
                    }
                },
                onDown = {
                    if (index < images.size - 1) {
                        onReorder(images.toMutableList().apply { add(index + 1, removeAt(index)) })
                    }
                },
                onRemove = { onReorder(images.filterIndexed { i, _ -> i != index }) },
            )
        }

        Text(
            "Pages are created in this order.",
            color = c.textTertiary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun PageRow(
    index: Int,
    total: Int,
    name: String,
    thumbnail: ImageBitmap?,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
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
                .size(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(c.surfaceAlt)
                .border(1.dp, c.border, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
            } else {
                Text("${index + 1}", color = c.textTertiary, style = MaterialTheme.typography.labelSmall)
            }
        }

        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
        ) {
            Text(
                "Page ${index + 1}",
                color = c.textPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                name,
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
            )
        }

        ArrowButton("▲", enabled = index > 0, description = "Move page ${index + 1} up", onClick = onUp)
        ArrowButton(
            "▼",
            enabled = index < total - 1,
            description = "Move page ${index + 1} down",
            onClick = onDown,
        )
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable { onRemove() }
                .semantics { contentDescription = "Remove page ${index + 1}" },
            contentAlignment = Alignment.Center,
        ) {
            Text("✕", color = c.alert, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ArrowButton(glyph: String, enabled: Boolean, description: String, onClick: () -> Unit) {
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
            .clip(RoundedCornerShape(8.dp))
            .background(c.surfaceAlt)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** Compares digit runs numerically so page2 sorts before page10. */
private fun naturalOrder(names: Map<Uri, String>): Comparator<Uri> = Comparator { a, b ->
    val left = names[a] ?: a.toString()
    val right = names[b] ?: b.toString()
    var i = 0
    var j = 0
    while (i < left.length && j < right.length) {
        val lc = left[i]
        val rc = right[j]
        if (lc.isDigit() && rc.isDigit()) {
            var li = i
            var rj = j
            while (li < left.length && left[li].isDigit()) li++
            while (rj < right.length && right[rj].isDigit()) rj++
            val ln = left.substring(i, li).trimStart('0').ifEmpty { "0" }
            val rn = right.substring(j, rj).trimStart('0').ifEmpty { "0" }
            if (ln.length != rn.length) return@Comparator ln.length - rn.length
            val cmp = ln.compareTo(rn)
            if (cmp != 0) return@Comparator cmp
            i = li
            j = rj
        } else {
            val cmp = lc.lowercaseChar().compareTo(rc.lowercaseChar())
            if (cmp != 0) return@Comparator cmp
            i++
            j++
        }
    }
    (left.length - i) - (right.length - j)
}
