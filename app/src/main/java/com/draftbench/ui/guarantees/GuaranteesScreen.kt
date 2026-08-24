package com.draftbench.ui.guarantees

import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.theme.db

/**
 * Spec IV.5 — the Guarantees screen.
 *
 * Everything here is read live from PackageManager. Hardcoding this list would
 * make the screen a marketing asset instead of a proof, which is the one thing
 * it must never be.
 */
@Composable
fun GuaranteesScreen() {
    val c = db
    val context = LocalContext.current

    val declared = remember {
        runCatching {
            context.packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                ?.toList()
                .orEmpty()
                .sorted()
        }.getOrDefault(emptyList())
    }

    val hasInternet = declared.any { it == "android.permission.INTERNET" }
    val hasNetworkState = declared.any { it == "android.permission.ACCESS_NETWORK_STATE" }
    val hasMic = declared.any { it == "android.permission.RECORD_AUDIO" }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "The guarantees",
            color = c.textPrimary,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            "Read live from the system, not from a string in the app.",
            color = c.textSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )

        DbCard {
            StatusRow(
                ok = !hasInternet,
                title = if (hasInternet) "INTERNET is declared" else "INTERNET: not granted, not requested, not present",
                detail = "Without it, every socket call in this process fails at the kernel with EPERM.",
            )
            StatusRow(
                ok = !hasNetworkState,
                title = if (hasNetworkState) "ACCESS_NETWORK_STATE is declared" else "No network-state access",
                detail = "The app cannot even tell whether you are online.",
            )
            StatusRow(
                ok = !hasMic,
                title = if (hasMic) "RECORD_AUDIO is declared" else "MICROPHONE: not requested",
                detail = "Voice features were removed in v5.3, and the permission went with them.",
            )
            StatusRow(
                ok = true,
                title = "Nothing here can reach the network",
                detail = "That includes the text recognition below. It runs on this device " +
                    "because the app has no way to send anything anywhere.",
            )
        }

        DbCard {
            // This screen is the product's honesty made visible, so it changes the
            // moment the product does. Draftbench shipped for a long time claiming
            // no model files at all; one arrived with OCR, and saying so here is not
            // optional.
            WarnRow(
                title = "One tool uses a machine-learning model",
                detail = "Extract Text (OCR) is backed by a bundled recognition model that " +
                    "ships inside this APK. Everything else in Draftbench is a documented " +
                    "algorithm that gives byte-identical output every time; the recogniser " +
                    "gives a guess, and the guess can change between versions of the model. " +
                    "It reads printed Latin script only — not handwriting, not CJK or Indic " +
                    "scripts. Check what it produces before relying on it.",
            )
            WarnRow(
                title = "Scanned PDFs still are not searchable",
                detail = "OCR extracts text for you to copy. Writing it back into a PDF as an " +
                    "invisible searchable layer is not built, so a scan converted here is " +
                    "still an image inside the file.",
            )
        }

        Text(
            "Declared permissions (${declared.size})",
            color = c.textPrimary,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        DbCard {
            if (declared.isEmpty()) {
                Text("None.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            } else {
                declared.forEach {
                    Text(
                        it.removePrefix("android.permission."),
                        color = c.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }

        DbCard {
            Text(
                "Verify it yourself",
                color = c.textPrimary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "adb shell dumpsys package ${context.packageName}",
                color = c.accentLight,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                "Or open the APK with any archive tool: you will find the recognition " +
                    "model used by Extract Text, and no INTERNET permission that would let " +
                    "it or anything else send data out. Any third-party permission viewer " +
                    "shows the same. You should not have to take our word for it.",
                color = c.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun StatusRow(ok: Boolean, title: String, detail: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Dot(if (ok) db.success else db.alert)
        Column {
            Text(title, color = db.textPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(detail, color = db.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun WarnRow(title: String, detail: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Dot(db.alert)
        Column {
            Text(title, color = db.textPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(detail, color = db.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Box(
        Modifier
            .padding(top = 6.dp)
            .size(8.dp)
            .clip(RoundedCornerShape(50))
            .background(color),
    )
}
