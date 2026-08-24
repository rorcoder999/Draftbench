package com.draftbench.tools.icons

import android.graphics.Bitmap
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.documentfile.provider.DocumentFile
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.image.ImageEngine
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.ThinProgress
import com.draftbench.ui.theme.db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Feature 39 — Icon & Asset Generator.
 *
 * One square source in, a full set of correctly named PNGs out. Every size is a
 * plain resample of the original rather than a resample of a resample, so the
 * small sizes stay as sharp as the source allows.
 */
private enum class IconSet(val label: String, val detail: String) {
    FAVICON("Web / favicon", "16 – 512 px"),
    ANDROID("Android", "mdpi – xxxhdpi + 512 store"),
    IOS("iOS", "20 – 1024 pt @1x–3x"),
}

private val FAVICON_SIZES = listOf(16, 32, 48, 64, 96, 128, 180, 192, 256, 512)

private val ANDROID_SIZES = listOf(
    "mipmap-mdpi" to 48,
    "mipmap-hdpi" to 72,
    "mipmap-xhdpi" to 96,
    "mipmap-xxhdpi" to 144,
    "mipmap-xxxhdpi" to 192,
    "play-store" to 512,
)

private val IOS_SIZES = listOf(20, 29, 40, 58, 60, 76, 80, 87, 120, 152, 167, 180, 1024)

private sealed interface Run {
    data object Idle : Run
    data class Working(val done: Int, val total: Int) : Run
    data class Done(val count: Int, val bytes: Long) : Run
    data class Failed(val message: String) : Run
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IconGeneratorScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var dimensions by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var sets by remember { mutableStateOf(setOf(IconSet.FAVICON)) }
    var state by remember { mutableStateOf<Run>(Run.Idle) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            dimensions = ImageEngine.probe(context, uri)
            state = Run.Idle
        }
    }

    val plan = remember(sets) {
        buildList {
            if (IconSet.FAVICON in sets) FAVICON_SIZES.forEach { add("favicon-${it}x$it.png" to it) }
            if (IconSet.ANDROID in sets) ANDROID_SIZES.forEach { (dir, px) ->
                add("android-$dir-ic_launcher.png" to px)
            }
            if (IconSet.IOS in sets) IOS_SIZES.forEach { add("ios-icon-${it}x$it.png" to it) }
        }
    }

    val saveTo = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { tree ->
        val src = source
        if (tree == null || src == null) return@rememberLauncherForActivityResult
        scope.launch {
            state = Run.Working(0, plan.size)
            runCatching {
                withContext(Dispatchers.Default) {
                    val folder = DocumentFile.fromTreeUri(context, tree)
                        ?: error("That folder is not writable")
                    val master = ImageEngine.decode(context, src, null)
                    val square = cropToSquare(master)
                    var bytes = 0L

                    plan.forEachIndexed { index, (name, px) ->
                        state = Run.Working(index, plan.size)
                        val scaled = Bitmap.createScaledBitmap(square, px, px, true)
                        val target = folder.createFile("image/png", name)
                            ?: error("Could not create $name")
                        val outcome = context.contentResolver.openOutputStream(target.uri)?.use { out ->
                            ImageEngine.encode(
                                scaled,
                                ImageEngine.Encoding(format = ImageEngine.OutFormat.PNG),
                                out,
                            )
                        } ?: error("Could not write $name")
                        bytes += outcome.bytes
                        if (scaled != square) scaled.recycle()
                    }
                    if (square != master) square.recycle()
                    master.recycle()
                    plan.size to bytes
                }
            }.onSuccess { state = Run.Done(it.first, it.second) }
                .onFailure { state = Run.Failed(it.message ?: "Failed") }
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
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (source == null) 148.dp else 92.dp)
                .border(1.dp, if (source == null) c.accentMuted else c.border, RoundedCornerShape(16.dp))
                .background(c.surface, RoundedCornerShape(16.dp))
                .clickable { pick.launch(arrayOf("image/*")) },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    sourceName ?: "Tap to choose a source image",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    dimensions?.let { "${it.first} × ${it.second}" }
                        ?: "Square, at least 512 px, ideally 1024",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        dimensions?.let { (w, h) ->
            val smallest = minOf(w, h)
            val largest = plan.maxOfOrNull { it.second } ?: 0
            if (smallest < largest) {
                DbCard {
                    Text("Source is smaller than the largest icon", color = c.alert, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Your image is ${smallest} px on its short side but the set needs $largest px. " +
                            "The big sizes will be upscaled and will look soft. Draftbench resamples; " +
                            "it does not invent detail.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            if (w != h) {
                DbCard {
                    Text("Not square", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Icons are square, so the centre ${smallest} × ${smallest} will be used.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        DbCard {
            Text("Sets", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                IconSet.entries.forEach { s ->
                    val on = s in sets
                    FilterChip(
                        selected = on,
                        onClick = { sets = if (on) sets - s else sets + s },
                        label = { Text(s.label, style = MaterialTheme.typography.labelMedium) },
                        shape = RoundedCornerShape(10.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = c.surfaceAlt,
                            labelColor = c.textSecondary,
                            selectedContainerColor = c.accent,
                            selectedLabelColor = c.onAccent,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = on,
                            borderColor = c.border,
                            selectedBorderColor = c.accent,
                        ),
                    )
                }
            }
            IconSet.entries.filter { it in sets }.forEach { s ->
                Text(
                    "${s.label} · ${s.detail}",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Text(
                "${plan.size} PNG files will be written",
                color = c.accentLight,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        val working = state is Run.Working
        Button(
            onClick = { saveTo.launch(null) },
            enabled = source != null && plan.isNotEmpty() && !working,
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
            Text(if (working) "Generating…" else "Choose a folder and generate", fontWeight = FontWeight.SemiBold)
        }

        when (val s = state) {
            is Run.Working -> {
                ThinProgress(if (s.total == 0) 0f else s.done.toFloat() / s.total)
                Text(
                    "${s.done} of ${s.total}",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            is Run.Done -> DbCard {
                Text("Icons generated", color = c.success, fontWeight = FontWeight.SemiBold)
                Text(
                    "${s.count} files · ${
                        if (s.bytes >= 1_048_576) "%.1f MB".format(s.bytes / 1_048_576.0)
                        else "%.0f KB".format(s.bytes / 1024.0)
                    }",
                    color = c.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            is Run.Failed -> DbCard {
                Text("Could not generate", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(s.message, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }

            Run.Idle -> Unit
        }
    }
}

/** Centre crop, because an icon slot is square and letterboxing looks broken. */
private fun cropToSquare(source: Bitmap): Bitmap {
    if (source.width == source.height) return source
    val edge = minOf(source.width, source.height)
    val x = (source.width - edge) / 2
    val y = (source.height - edge) / 2
    return Bitmap.createBitmap(source, x, y, edge, edge)
}
