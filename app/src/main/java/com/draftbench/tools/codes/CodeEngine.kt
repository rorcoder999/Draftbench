package com.draftbench.tools.codes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Features 37 and 38 — barcode generation and reading.
 *
 * ZXing is an encoder/decoder, not a model: the same input always produces the
 * same modules, and reading is a deterministic scan of the pixels. Nothing here
 * touches the network, which is what makes a QR containing a password safe to
 * generate on this device.
 */
object CodeEngine {

    enum class Kind(val label: String, val format: BarcodeFormat, val square: Boolean) {
        QR("QR", BarcodeFormat.QR_CODE, true),
        DATA_MATRIX("Data Matrix", BarcodeFormat.DATA_MATRIX, true),
        AZTEC("Aztec", BarcodeFormat.AZTEC, true),
        PDF417("PDF417", BarcodeFormat.PDF_417, false),
        CODE_128("Code 128", BarcodeFormat.CODE_128, false),
        CODE_39("Code 39", BarcodeFormat.CODE_39, false),
        EAN_13("EAN-13", BarcodeFormat.EAN_13, false),
        EAN_8("EAN-8", BarcodeFormat.EAN_8, false),
        UPC_A("UPC-A", BarcodeFormat.UPC_A, false),
        ITF("ITF", BarcodeFormat.ITF, false),
    }

    enum class Ec(val label: String, val level: ErrorCorrectionLevel, val recoverable: Int) {
        L("L", ErrorCorrectionLevel.L, 7),
        M("M", ErrorCorrectionLevel.M, 15),
        Q("Q", ErrorCorrectionLevel.Q, 25),
        H("H", ErrorCorrectionLevel.H, 30),
    }

    /** Structured payloads, formatted the way scanners expect. */
    enum class Payload(val label: String) {
        TEXT("Text"),
        URL("Link"),
        WIFI("Wi-Fi"),
        CONTACT("Contact"),
        EMAIL("Email"),
        SMS("SMS"),
        PHONE("Phone"),
        GEO("Location"),
    }

    data class Spec(
        val kind: Kind = Kind.QR,
        val ec: Ec = Ec.M,
        val sizePx: Int = 1024,
        val margin: Int = 2,
        val foreground: Int = Color.BLACK,
        val background: Int = Color.WHITE,
        val logo: Bitmap? = null,
    )

    data class Decoded(val text: String, val format: String)

    fun buildPayload(kind: Payload, fields: Map<String, String>): String {
        fun f(key: String) = fields[key].orEmpty().trim()
        fun escape(v: String) = v.replace("\\", "\\\\").replace(";", "\\;")
            .replace(",", "\\,").replace(":", "\\:")

        return when (kind) {
            Payload.TEXT -> f("text")
            Payload.URL -> f("url").let {
                if (it.isBlank() || it.contains("://")) it else "https://$it"
            }
            Payload.WIFI -> {
                val security = f("security").ifBlank { "WPA" }
                "WIFI:T:$security;S:${escape(f("ssid"))};P:${escape(f("password"))};;"
            }
            Payload.CONTACT -> buildString {
                append("BEGIN:VCARD\nVERSION:3.0\n")
                if (f("name").isNotBlank()) append("FN:${f("name")}\n")
                if (f("org").isNotBlank()) append("ORG:${f("org")}\n")
                if (f("phone").isNotBlank()) append("TEL:${f("phone")}\n")
                if (f("email").isNotBlank()) append("EMAIL:${f("email")}\n")
                append("END:VCARD")
            }
            Payload.EMAIL -> "mailto:${f("email")}" +
                if (f("subject").isNotBlank()) "?subject=${f("subject")}" else ""
            Payload.SMS -> "smsto:${f("phone")}:${f("text")}"
            Payload.PHONE -> "tel:${f("phone")}"
            Payload.GEO -> "geo:${f("lat")},${f("lon")}"
        }
    }

    /**
     * @throws IllegalArgumentException with a readable reason. Linear formats are
     * strict about their input — EAN-13 wants exactly 12 or 13 digits — and the
     * raw library exception is not something to show a user.
     */
    fun encode(content: String, spec: Spec): Bitmap {
        require(content.isNotBlank()) { "There is nothing to encode yet" }
        validate(content, spec.kind)

        val hints = buildMap<EncodeHintType, Any> {
            put(EncodeHintType.MARGIN, spec.margin)
            put(EncodeHintType.CHARACTER_SET, "UTF-8")
            if (spec.kind == Kind.QR) {
                // A logo covers part of the code, so it only survives if the error
                // correction can rebuild what it hides.
                put(EncodeHintType.ERROR_CORRECTION, if (spec.logo != null) ErrorCorrectionLevel.H else spec.ec.level)
            }
        }

        val width = spec.sizePx
        val height = if (spec.kind.square) spec.sizePx else (spec.sizePx * 0.42f).toInt().coerceAtLeast(120)

        val matrix = runCatching {
            MultiFormatWriter().encode(content, spec.kind.format, width, height, hints)
        }.getOrElse {
            throw IllegalArgumentException(
                "${spec.kind.label} cannot encode this content. ${hintFor(spec.kind)}",
            )
        }

        val pixels = IntArray(matrix.width * matrix.height)
        for (y in 0 until matrix.height) {
            val row = y * matrix.width
            for (x in 0 until matrix.width) {
                pixels[row + x] = if (matrix.get(x, y)) spec.foreground else spec.background
            }
        }

        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)

        spec.logo?.let { logo -> drawLogo(bitmap, logo, spec.background) }
        return bitmap
    }

    /** Capped at 22% of the width: EC level H recovers about 30%, with margin. */
    private fun drawLogo(target: Bitmap, logo: Bitmap, plateColor: Int) {
        val canvas = Canvas(target)
        val side = (target.width * 0.22f)
        val left = (target.width - side) / 2f
        val top = (target.height - side) / 2f
        val pad = side * 0.12f

        canvas.drawRoundRect(
            RectF(left - pad, top - pad, left + side + pad, top + side + pad),
            side * 0.16f,
            side * 0.16f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = plateColor },
        )
        val scaled = Bitmap.createScaledBitmap(logo, side.toInt().coerceAtLeast(1), side.toInt().coerceAtLeast(1), true)
        canvas.drawBitmap(scaled, left, top, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        if (scaled != logo) scaled.recycle()
    }

    private fun validate(content: String, kind: Kind) {
        val digits = content.all { it.isDigit() }
        when (kind) {
            Kind.EAN_13 -> require(digits && content.length in 12..13) {
                "EAN-13 needs 12 or 13 digits. This has ${content.length} characters."
            }
            Kind.EAN_8 -> require(digits && content.length in 7..8) {
                "EAN-8 needs 7 or 8 digits. This has ${content.length} characters."
            }
            Kind.UPC_A -> require(digits && content.length in 11..12) {
                "UPC-A needs 11 or 12 digits. This has ${content.length} characters."
            }
            Kind.ITF -> require(digits && content.length % 2 == 0) {
                "ITF needs an even number of digits."
            }
            Kind.CODE_39 -> require(
                content.all { it.isUpperCase() || it.isDigit() || it in " -.$/+%" },
            ) { "Code 39 allows A–Z, 0–9 and - . $ / + % and space only." }
            else -> Unit
        }
    }

    private fun hintFor(kind: Kind): String = when (kind) {
        Kind.EAN_13, Kind.EAN_8, Kind.UPC_A, Kind.ITF -> "These formats hold digits only."
        Kind.CODE_39 -> "Code 39 is limited to uppercase letters, digits and a few symbols."
        else -> "Try shortening the content or choosing QR."
    }

    /** Reads every code it can find, so a photo of a sheet of labels works. */
    fun decodeAll(bitmap: Bitmap): List<Decoded> {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val source = RGBLuminanceSource(width, height, pixels)
        val binary = BinaryBitmap(HybridBinarizer(source))
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)

        val reader = GenericMultipleBarcodeReader(MultiFormatReader())
        val results = runCatching { reader.decodeMultiple(binary, hints) }.getOrNull()
        if (results != null && results.isNotEmpty()) {
            return results.map { Decoded(it.text, it.barcodeFormat.name.replace('_', ' ')) }
        }

        // decodeMultiple can miss a single large code that the plain reader finds.
        val single = runCatching { MultiFormatReader().decode(binary, hints) }.getOrNull()
        return single?.let { listOf(Decoded(it.text, it.barcodeFormat.name.replace('_', ' '))) }.orEmpty()
    }
}
