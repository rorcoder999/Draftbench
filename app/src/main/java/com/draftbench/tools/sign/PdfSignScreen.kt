package com.draftbench.tools.sign

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.draftbench.data.Handoff
import com.draftbench.data.Journal
import com.draftbench.tools.image.ImageBatch
import com.draftbench.tools.pdf.PdfChip
import com.draftbench.tools.pdf.PdfDropzone
import com.draftbench.tools.pdf.PdfField
import com.draftbench.tools.pdf.PdfLabel
import com.draftbench.tools.pdf.PdfToggle
import com.draftbench.tools.pdf.PdfToolkit
import com.draftbench.ui.common.DbCard
import com.draftbench.ui.common.HandoffOffer
import com.draftbench.ui.theme.db
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Feature 14 — Digital Signature. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfSignScreen() {
    val c = db
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf("Sign") }

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<PdfToolkit.Info?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }

    // Identity
    var identity by remember { mutableStateOf<SigningIdentity.Loaded?>(null) }
    var identityPassword by remember { mutableStateOf("") }
    var identityError by remember { mutableStateOf<String?>(null) }
    var commonName by remember { mutableStateOf("") }
    var organisation by remember { mutableStateOf("") }
    var country by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }

    // Appearance
    var strokes by remember { mutableStateOf<List<List<Offset>>>(emptyList()) }

    // Reported by the pad once it is laid out. The starting value is only a
    // placeholder: strokesToBitmap clamps the ink box to this, so a value smaller
    // than the real pad would crop the signature rather than merely scale it.
    var padSize by remember { mutableStateOf(600f to 180f) }
    val inkWidthPx = with(LocalDensity.current) { SignatureInkWidth.toPx() }
    var showStamp by remember { mutableStateOf(true) }
    var page by remember { mutableIntStateOf(1) }
    var xRatio by remember { mutableFloatStateOf(0.72f) }
    var yRatio by remember { mutableFloatStateOf(0.86f) }
    var widthRatio by remember { mutableFloatStateOf(0.28f) }

    var reason by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var verified by remember { mutableStateOf<List<PdfSigner.VerifiedSignature>?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = ImageBatch.displayName(context, uri)
            result = null
            verified = null
        }
    }

    val importCertificate = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { SigningIdentity.loadFromFile(context, uri, identityPassword) }
                .onSuccess { identity = it; identityError = null }
                .onFailure { identityError = it.message }
        }
    }

    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        runCatching { PdfToolkit.read(context, uri) }
            .onSuccess { info = it; openError = null; page = 1 }
            .onFailure { openError = it.message; info = null }
    }

    LaunchedEffect(mode, source) {
        if (mode == "Verify" && source != null) {
            runCatching { PdfSigner.verify(context, source!!, null) }
                .onSuccess { verified = it }
                .onFailure { verified = emptyList() }
        }
    }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { target ->
        val uri = source
        val id = identity
        if (target == null || uri == null || id == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val stamp: Bitmap? = if (showStamp) {
                strokesToBitmap(strokes, padSize.first, padSize.second, inkWidthPx = inkWidthPx)
            } else {
                null
            }
            runCatching {
                context.contentResolver.openOutputStream(target)?.use { out ->
                    PdfSigner.sign(
                        context, uri, null, id,
                        PdfSigner.Details(
                            name = id.subject,
                            reason = reason,
                            location = location,
                            contact = "",
                        ),
                        stamp?.let {
                            PdfSigner.Appearance(it, page, xRatio, yRatio, widthRatio)
                        },
                        out,
                    )
                } ?: error("Could not write the file")
            }.onSuccess {
                result = "Signed"
                Journal.recordSaved(context, "sign", target, info?.pages ?: 0)
                Handoff.offer(
                    target,
                    ImageBatch.displayName(context, target) ?: "document.pdf",
                    "sign",
                    Handoff.MIME_PDF,
                )
            }.onFailure { result = "Failed: ${it.message}" }
            busy = false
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PdfChip("Sign", mode == "Sign") { mode = "Sign" }
            PdfChip("Verify", mode == "Verify") { mode = "Verify" }
        }

        HandoffOffer(
            accepts = "application/pdf",
            onAccept = { handedUri, handedName ->
                source = handedUri
                sourceName = handedName
            },
        )
        PdfDropzone(
            name = sourceName,
            subtitle = info?.let { "${it.pages} pages" }
                ?: if (mode == "Sign") "Choose the PDF to sign" else "Check who signed a PDF",
            onPick = { pick.launch(arrayOf("application/pdf")) },
        )

        openError?.let {
            DbCard {
                Text("Could not open", color = c.alert, fontWeight = FontWeight.SemiBold)
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (mode == "Verify") {
            VerifySection(verified)
            return@Column
        }

        // ---- identity ------------------------------------------------------
        DbCard {
            Text("Signing identity", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)

            identity?.let { id ->
                Text(
                    id.subject,
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    "Issued by ${id.issuer} · expires ${id.expires}",
                    color = if (id.expired) c.alert else c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (id.selfSigned) {
                    Text(
                        "Self-signed. This proves the document has not changed since you " +
                            "signed it. It does not prove who you are — every reader will " +
                            "show the signature as valid but the signer as unverified.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    "Change identity",
                    color = c.accent,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .clickable { identity = null },
                )
            } ?: run {
                PdfLabel("Passphrase")
                PdfField(identityPassword, "Protects the private key", isPassword = true) {
                    identityPassword = it
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PdfChip("Import .p12", false) {
                        importCertificate.launch(
                            arrayOf(
                                "application/x-pkcs12",
                                "application/octet-stream",
                                "*/*",
                            ),
                        )
                    }
                    if (SigningIdentity.hasStoredIdentity(context)) {
                        PdfChip("Use saved identity", false) {
                            scope.launch {
                                runCatching { SigningIdentity.loadStored(context, identityPassword) }
                                    .onSuccess { identity = it; identityError = null }
                                    .onFailure { identityError = it.message }
                            }
                        }
                    }
                    PdfChip("Create new", creating) { creating = !creating }
                }

                if (creating) {
                    PdfLabel("Name")
                    PdfField(commonName, "Jane Doe") { commonName = it }
                    PdfLabel("Organisation")
                    PdfField(organisation, "Optional") { organisation = it }
                    PdfLabel("Country code")
                    PdfField(country, "IN, GB, US…") { country = it }

                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                runCatching {
                                    SigningIdentity.createSelfSigned(
                                        context, commonName, organisation, country, identityPassword,
                                    )
                                }.onSuccess { identity = it; identityError = null; creating = false }
                                    .onFailure { identityError = it.message }
                                busy = false
                            }
                        },
                        enabled = commonName.isNotBlank() && identityPassword.length >= 6 && !busy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                    ) {
                        Text(if (busy) "Generating…" else "Create self-signed identity")
                    }
                    Text(
                        "Generates a 3072-bit RSA key on this device and saves it here, " +
                            "encrypted with your passphrase. It never leaves the device — " +
                            "and cannot, since the app has no network.",
                        color = c.textTertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                identityError?.let {
                    Text(
                        it,
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }

        if (identity != null && info != null) {
            DbCard {
                PdfToggle("Show a visible signature", showStamp) { showStamp = it }
                if (showStamp) {
                    SignaturePad(
                        onChanged = { strokes = it },
                        modifier = Modifier.padding(top = 10.dp),
                        onPadSizeChanged = { w, h -> padSize = w to h },
                    )

                    PdfLabel("Page — $page of ${info!!.pages}")
                    Slider(
                        value = page.toFloat(),
                        onValueChange = { page = it.roundToInt().coerceIn(1, info!!.pages) },
                        valueRange = 1f..info!!.pages.toFloat().coerceAtLeast(1f),
                        colors = sliderColors(),
                    )
                    PdfLabel("Across — ${(xRatio * 100).roundToInt()}%")
                    Slider(xRatio, { xRatio = it }, valueRange = 0.05f..0.95f, colors = sliderColors())
                    PdfLabel("Down — ${(yRatio * 100).roundToInt()}%")
                    Slider(yRatio, { yRatio = it }, valueRange = 0.05f..0.95f, colors = sliderColors())
                    PdfLabel("Size — ${(widthRatio * 100).roundToInt()}% of page width")
                    Slider(widthRatio, { widthRatio = it }, valueRange = 0.1f..0.6f, colors = sliderColors())
                }
            }

            DbCard {
                PdfLabel("Reason")
                PdfField(reason, "I approve this document") { reason = it }
                PdfLabel("Location")
                PdfField(location, "City, country") { location = it }
            }

            DbCard {
                Text("About the timestamp", color = c.textSecondary, fontWeight = FontWeight.Medium)
                Text(
                    "The signing time recorded is this device's clock. A legally timestamped " +
                        "signature needs a reply from a timestamp authority over the internet, " +
                        "and Draftbench has no network. If you need PAdES B-T, sign here and " +
                        "add the timestamp on a connected machine.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Button(
                onClick = { save.launch("${sourceName?.substringBeforeLast('.') ?: "document"}-signed.pdf") },
                enabled = !busy,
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
                Text(if (busy) "Signing…" else "Sign and save", fontWeight = FontWeight.SemiBold)
            }
        }

        result?.let {
            DbCard {
                Text(
                    if (it.startsWith("Failed")) it else "Signed",
                    color = if (it.startsWith("Failed")) c.alert else c.success,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!it.startsWith("Failed")) {
                    Text(
                        "The signature covers the whole document. Any change made afterwards " +
                            "will show as invalid in any reader that checks.",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VerifySection(signatures: List<PdfSigner.VerifiedSignature>?) {
    val c = db
    when {
        signatures == null -> Unit
        signatures.isEmpty() -> DbCard {
            Text("No signatures", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
            Text(
                "This PDF is not digitally signed.",
                color = c.textTertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        else -> signatures.forEachIndexed { index, signature ->
            DbCard {
                val trustworthy = signature.cryptographicallyValid &&
                    signature.coversWholeDocument && !signature.certificateExpired

                Text(
                    when {
                        signature.failure != null -> "Signature ${index + 1}: could not be checked"
                        !signature.cryptographicallyValid -> "Signature ${index + 1}: INVALID"
                        !signature.coversWholeDocument ->
                            "Signature ${index + 1}: valid, but the document was changed after signing"
                        else -> "Signature ${index + 1}: valid"
                    },
                    color = if (trustworthy) c.success else c.alert,
                    fontWeight = FontWeight.SemiBold,
                )

                signature.failure?.let {
                    Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                }

                Text(
                    "Signed by ${signature.signerSubject.ifBlank { signature.name }}",
                    color = c.textPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    "Issued by ${signature.signerIssuer.ifBlank { "unknown" }} · ${signature.signedAt}",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (signature.reason.isNotBlank()) {
                    Text(
                        "Reason: ${signature.reason}",
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                if (signature.selfSigned) {
                    Text(
                        "Self-signed: the maths checks out, but nothing vouches for who the " +
                            "signer is.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (signature.certificateExpired) {
                    Text(
                        "The signing certificate has expired.",
                        color = c.alert,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    "The signing time comes from the signer's own clock — there is no " +
                        "timestamp authority involved.",
                    color = c.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = db.accent,
    activeTrackColor = db.accent,
    inactiveTrackColor = db.border,
)
