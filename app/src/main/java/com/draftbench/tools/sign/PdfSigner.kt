package com.draftbench.tools.sign

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cms.CMSException
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.CMSTypedData
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Feature 14 — cryptographic PDF signing and verification.
 *
 * Produces a detached PKCS#7 signature over the document's byte ranges — the
 * PAdES B-B baseline. Everything happens on the device: the private key never
 * leaves the process, which is the entire argument for signing here rather than
 * uploading a contract to a website.
 *
 * **Timestamps are device-attested.** A proper PAdES B-T signature needs a reply
 * from an RFC 3161 timestamp authority over the network, and this app has no
 * network. The signing time recorded is this device's clock, and the UI says so
 * rather than implying a trusted timestamp.
 */
object PdfSigner {

    data class Appearance(
        val stamp: Bitmap?,
        val page: Int,
        val xRatio: Float,
        val yRatio: Float,
        val widthRatio: Float,
    )

    data class Details(
        val name: String,
        val reason: String,
        val location: String,
        val contact: String,
    )

    data class VerifiedSignature(
        val name: String,
        val reason: String,
        val location: String,
        val signedAt: String,
        val signerSubject: String,
        val signerIssuer: String,
        val selfSigned: Boolean,
        val cryptographicallyValid: Boolean,
        val coversWholeDocument: Boolean,
        val certificateExpired: Boolean,
        val failure: String?,
    )

    /**
     * Stamps the visual mark as ordinary page content, then applies the
     * cryptographic signature over the finished document.
     *
     * Two passes on purpose. A PDF signature widget bound to the appearance is
     * fiddlier and buys little here: the mark is a picture either way, and what
     * actually protects the document is the detached signature covering it.
     */
    suspend fun sign(
        context: Context,
        source: Uri,
        password: String?,
        identity: SigningIdentity.Loaded,
        details: Details,
        appearance: Appearance?,
        output: OutputStream,
    ): Unit = withContext(Dispatchers.IO) {
        require(!identity.expired) {
            "That certificate expired on ${identity.expires}. Signing with it would produce " +
                "a signature every reader rejects."
        }

        val working = File(context.cacheDir, "sign-${System.currentTimeMillis()}.pdf")
        try {
            // Pass one: copy the source, applying the visible stamp if there is one.
            context.contentResolver.openInputStream(source)?.use { input ->
                val bytes = input.readBytes()
                PDDocument.load(bytes, password ?: "").use { doc ->
                    if (appearance?.stamp != null) {
                        drawStamp(doc, appearance)
                    }
                    working.outputStream().use { doc.save(it) }
                }
            } ?: error("Cannot read that PDF")

            // Pass two: sign incrementally, so the bytes already written stay
            // byte-identical and the signature's ranges remain valid.
            PDDocument.load(working).use { doc ->
                val signature = PDSignature().apply {
                    setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                    setSubFilter(PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED)
                    setName(details.name.ifBlank { identity.subject })
                    if (details.reason.isNotBlank()) setReason(details.reason)
                    if (details.location.isNotBlank()) setLocation(details.location)
                    if (details.contact.isNotBlank()) setContactInfo(details.contact)
                    signDate = Calendar.getInstance()
                }

                doc.addSignature(signature, Cms(identity))
                doc.saveIncremental(output)
            }
        } finally {
            working.delete()
        }
    }

    private fun drawStamp(doc: PDDocument, appearance: Appearance) {
        val stamp = appearance.stamp ?: return
        val index = (appearance.page - 1).coerceIn(0, (doc.numberOfPages - 1).coerceAtLeast(0))
        val page = doc.getPage(index)
        val box = page.mediaBox

        val width = box.width * appearance.widthRatio.coerceIn(0.08f, 0.8f)
        val height = width * stamp.height / stamp.width.coerceAtLeast(1)
        val x = box.width * appearance.xRatio.coerceIn(0f, 1f) - width / 2f
        val y = box.height * (1f - appearance.yRatio.coerceIn(0f, 1f)) - height / 2f

        val image = LosslessFactory.createFromImage(doc, stamp)
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use {
            it.drawImage(
                image,
                x.coerceIn(0f, box.width - width),
                y.coerceIn(0f, box.height - height),
                width,
                height,
            )
        }
    }

    /** Generates the detached CMS blob PDFBox asks for over the signed byte range. */
    private class Cms(private val identity: SigningIdentity.Loaded) : SignatureInterface {
        override fun sign(content: InputStream): ByteArray {
            val generator = CMSSignedDataGenerator()
            val signer = JcaContentSignerBuilder("SHA256withRSA")
                .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                .build(identity.privateKey)

            generator.addSignerInfoGenerator(
                JcaSignerInfoGeneratorBuilder(
                    JcaDigestCalculatorProviderBuilder()
                        .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                        .build(),
                ).build(signer, identity.certificate),
            )
            // The whole chain goes in so a verifier can build a path without
            // needing to fetch anything — which it could not do here anyway.
            generator.addCertificates(JcaCertStore(identity.chain))

            val data: CMSTypedData = CMSProcessableByteArray(content.readBytes())
            // encapsulate = false: the PDF holds the content, the signature is detached.
            return generator.generate(data, false).encoded
        }
    }

    // ---- verification ------------------------------------------------------

    suspend fun verify(
        context: Context,
        uri: Uri,
        password: String?,
    ): List<VerifiedSignature> = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read that PDF")

        PDDocument.load(bytes, password ?: "").use { doc ->
            doc.signatureDictionaries.map { signature ->
                describe(signature, bytes)
            }
        }
    }

    private fun describe(signature: PDSignature, fileBytes: ByteArray): VerifiedSignature {
        val format = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
        val signedAt = signature.signDate?.let { format.format(it.time) } ?: "unknown"
        val ranges = signature.byteRange

        // A signature covers the whole file when its ranges span everything except
        // the hole its own bytes sit in. Anything else means content was added
        // afterwards, which is the case people actually care about.
        val covers = ranges != null && ranges.size == 4 &&
            ranges[0] == 0 && (ranges[2] + ranges[3]) == fileBytes.size

        return runCatching {
            val contents = signature.getContents(fileBytes)
            val signed = signature.getSignedContent(fileBytes)

            val cms = CMSSignedData(CMSProcessableByteArray(signed), contents)
            val signerInfo = cms.signerInfos.signers.firstOrNull()
                ?: error("The signature contains no signer information")

            // getMatches(null) returns every certificate; the signer is then picked
            // with SignerId.match. Passing the SignerId as a Selector directly fails
            // to compile because it implements the raw interface in this build.
            @Suppress("UNCHECKED_CAST")
            val allCertificates = cms.certificates.getMatches(null) as Collection<X509CertificateHolder>
            val holder = allCertificates.firstOrNull { signerInfo.sid.match(it) }
                ?: allCertificates.firstOrNull()
                ?: error("The signer's certificate is not in the file")

            val certificate = org.bouncycastle.cert.jcajce.JcaX509CertificateConverter()
                .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                .getCertificate(holder)

            val valid = signerInfo.verify(
                JcaSimpleSignerInfoVerifierBuilder()
                    .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                    .build(holder),
            )

            VerifiedSignature(
                name = signature.name ?: SigningIdentity.readableName(
                    certificate.subjectX500Principal.name,
                ),
                reason = signature.reason.orEmpty(),
                location = signature.location.orEmpty(),
                signedAt = signedAt,
                signerSubject = SigningIdentity.readableName(certificate.subjectX500Principal.name),
                signerIssuer = SigningIdentity.readableName(certificate.issuerX500Principal.name),
                selfSigned = certificate.subjectX500Principal == certificate.issuerX500Principal,
                cryptographicallyValid = valid,
                coversWholeDocument = covers,
                certificateExpired = certificate.notAfter.before(java.util.Date()),
                failure = null,
            )
        }.getOrElse { error ->
            VerifiedSignature(
                name = signature.name ?: "unknown",
                reason = signature.reason.orEmpty(),
                location = signature.location.orEmpty(),
                signedAt = signedAt,
                signerSubject = "",
                signerIssuer = "",
                selfSigned = false,
                cryptographicallyValid = false,
                coversWholeDocument = covers,
                certificateExpired = false,
                failure = when (error) {
                    is CMSException -> "The signature could not be parsed: ${error.message}"
                    else -> error.message ?: "The signature could not be checked"
                },
            )
        }
    }
}
