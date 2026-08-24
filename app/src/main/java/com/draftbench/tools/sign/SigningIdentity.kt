package com.draftbench.tools.sign

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The signing identity: a private key and its certificate chain.
 *
 * Two ways to get one — import a PKCS#12 file issued to you, or generate a
 * self-signed identity on the device. The difference matters and the UI says so:
 * a self-signed certificate proves the document has not changed since signing,
 * but proves nothing about who signed it, and every reader will say so.
 */
object SigningIdentity {

    data class Loaded(
        val alias: String,
        val privateKey: PrivateKey,
        val chain: List<X509Certificate>,
    ) {
        val certificate: X509Certificate get() = chain.first()
        val subject: String get() = readableName(certificate.subjectX500Principal.name)
        val issuer: String get() = readableName(certificate.issuerX500Principal.name)
        val selfSigned: Boolean
            get() = certificate.subjectX500Principal == certificate.issuerX500Principal
        val expires: String
            get() = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(certificate.notAfter)
        val expired: Boolean get() = certificate.notAfter.before(Date())
    }

    private const val STORE_NAME = "draftbench-identity.p12"

    init {
        // Android ships an old, cut-down BouncyCastle under the name "BC". Leaving
        // it in place means our calls silently resolve to it and fail on modern
        // algorithms, so replace it rather than adding alongside.
        runCatching {
            Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
            Security.addProvider(BouncyCastleProvider())
        }
    }

    fun storedFile(context: Context): File = File(context.filesDir, STORE_NAME)

    fun hasStoredIdentity(context: Context): Boolean = storedFile(context).exists()

    /** Loads whichever identity is saved in app-private storage. */
    suspend fun loadStored(context: Context, password: String): Loaded =
        withContext(Dispatchers.IO) {
            val file = storedFile(context)
            require(file.exists()) { "No identity has been set up yet" }
            file.inputStream().use { open(it, password) }
        }

    /** Loads a .p12 or .pfx the user picked, without copying it anywhere. */
    suspend fun loadFromFile(context: Context, uri: Uri, password: String): Loaded =
        withContext(Dispatchers.IO) {
            val stream = context.contentResolver.openInputStream(uri)
                ?: error("Cannot read that certificate file")
            stream.use { open(it, password) }
        }

    private fun open(stream: java.io.InputStream, password: String): Loaded {
        val store = KeyStore.getInstance("PKCS12")
        runCatching { store.load(stream, password.toCharArray()) }
            .onFailure { error("That password did not open the certificate file") }

        val alias = store.aliases().toList().firstOrNull { store.isKeyEntry(it) }
            ?: error("This file has no private key in it — a certificate alone cannot sign")

        val key = store.getKey(alias, password.toCharArray()) as? PrivateKey
            ?: error("The private key could not be read")

        val chain = store.getCertificateChain(alias)?.filterIsInstance<X509Certificate>()
            ?: error("The certificate chain is missing")
        require(chain.isNotEmpty()) { "The certificate chain is empty" }

        return Loaded(alias, key, chain)
    }

    /**
     * Generates a self-signed identity and saves it as PKCS#12 in app-private
     * storage, protected by the passphrase given.
     *
     * 3072-bit RSA: 2048 is still fine today, but a signing certificate lives for
     * years and this costs a few seconds once.
     */
    suspend fun createSelfSigned(
        context: Context,
        commonName: String,
        organisation: String,
        country: String,
        password: String,
        validYears: Int = 5,
    ): Loaded = withContext(Dispatchers.IO) {
        require(commonName.isNotBlank()) { "A name is required" }
        require(password.length >= 6) { "Use a passphrase of at least six characters" }

        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(3072, SecureRandom())
        val pair = generator.generateKeyPair()

        val subject = X500Name(
            buildString {
                append("CN=${escape(commonName)}")
                if (organisation.isNotBlank()) append(", O=${escape(organisation)}")
                if (country.isNotBlank()) append(", C=${escape(country.take(2).uppercase())}")
            },
        )

        val from = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, -1) }.time
        val to = Calendar.getInstance().apply { add(Calendar.YEAR, validYears) }.time

        val builder = JcaX509v3CertificateBuilder(
            subject, // self-signed: issuer is the subject
            BigInteger(64, SecureRandom()),
            from,
            to,
            subject,
            pair.public,
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
            .build(pair.private)
        val certificate = JcaX509CertificateConverter()
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
            .getCertificate(builder.build(signer))

        val store = KeyStore.getInstance("PKCS12")
        store.load(null, null)
        store.setKeyEntry(
            "draftbench",
            pair.private,
            password.toCharArray(),
            arrayOf(certificate),
        )
        storedFile(context).outputStream().use { store.store(it, password.toCharArray()) }

        Loaded("draftbench", pair.private, listOf(certificate))
    }

    fun deleteStored(context: Context): Boolean = storedFile(context).delete()

    /** Pulls CN out of a DN so the UI can show "Jane Doe" rather than the whole string. */
    fun readableName(distinguishedName: String): String {
        val cn = Regex("CN=([^,]+)").find(distinguishedName)?.groupValues?.get(1)
        return cn?.trim() ?: distinguishedName
    }

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace(",", "\\,").replace("=", "\\=").trim()
}
