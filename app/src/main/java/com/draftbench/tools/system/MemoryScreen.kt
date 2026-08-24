package com.draftbench.tools.system

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Feature 51 — Memory.
 *
 * Reports what this process is actually using against what Android will let it
 * have, which is the number that decides whether a large batch survives. Device
 * RAM is almost irrelevant by comparison: a phone with 12 GB may still cap one
 * app's heap at 256 MB.
 */
@Composable
fun MemoryScreen() {
    val c = db
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf(read(context)) }

    LaunchedEffect(tick) {
        // Refresh while the screen is open; useful when watching a batch run.
        while (true) {
            stats = read(context)
            delay(1500)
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
        DbCard {
            Text(
                "${stats.usedMb} MB",
                color = c.textPrimary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                "in use of ${stats.limitMb} MB this app is allowed",
                color = c.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )

            val fraction = (stats.usedMb.toFloat() / stats.limitMb.coerceAtLeast(1)).coerceIn(0f, 1f)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(c.border)
                    .padding(top = 0.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            when {
                                fraction > 0.85f -> c.alert
                                fraction > 0.6f -> c.accentLight
                                else -> c.success
                            },
                        ),
                )
            }
            Text(
                "${(fraction * 100).roundToInt()}% of the heap limit",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        DbCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Device memory", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${stats.deviceTotalMb} MB total",
                    color = c.textPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Free right now", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
                Text(
                    "${stats.deviceAvailableMb} MB",
                    color = if (stats.lowMemory) c.alert else c.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (stats.lowMemory) {
                Text(
                    "The system is short on memory. Large batches may be interrupted.",
                    color = c.alert,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        DbCard {
            Text("Why the app limit matters more", color = c.textSecondary, fontWeight = FontWeight.Medium)
            Text(
                "Android caps how much heap one app may use, regardless of how much the " +
                    "phone has. Draftbench works around it by decoding images only as large " +
                    "as the output needs and streaming documents rather than loading them " +
                    "whole — which is why a 500-page PDF opens on a 2 GB phone.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                "Suggest a cleanup",
                color = c.accent,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .clickable {
                        // A hint, not a command: the runtime decides when to collect.
                        System.gc()
                        tick++
                    },
            )
        }
    }
}

private data class Stats(
    val usedMb: Int,
    val limitMb: Int,
    val deviceTotalMb: Int,
    val deviceAvailableMb: Int,
    val lowMemory: Boolean,
)

private fun read(context: Context): Stats {
    val runtime = Runtime.getRuntime()
    val used = (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576
    val limit = runtime.maxMemory() / 1_048_576

    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val info = ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }

    return Stats(
        usedMb = used.toInt(),
        limitMb = limit.toInt().coerceAtLeast(1),
        deviceTotalMb = (info.totalMem / 1_048_576).toInt(),
        deviceAvailableMb = (info.availMem / 1_048_576).toInt(),
        lowMemory = info.lowMemory,
    )
}
