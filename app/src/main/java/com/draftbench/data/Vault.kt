package com.draftbench.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Feature 47 — the Encrypted Local Vault.
 *
 * AES-256-GCM per file, with the key derived from a passphrase by PBKDF2. GCM
 * because it authenticates as well as encrypts: a tampered file fails to open
 * rather than decrypting to plausible rubbish.
 *
 * There is no recovery path and no key escrow. Losing the passphrase loses the
 * data, permanently — the setup screen says so before anything is encrypted,
 * because the alternative would mean a copy of the key existing somewhere, which
 * is the thing this feature exists to avoid.
 */
object Vault {

    private const val DIR_NAME = "vault"
    private const val INDEX_NAME = "index.json"
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    /**
     * The spec asked for Argon2id, which needs a native library. PBKDF2 with a
     * high count is what the platform offers without one; the iteration count is
     * recorded per vault so it can be raised later without breaking old files.
     */
    private const val ITERATIONS = 210_000

    data class Item(
        val id: String,
        val name: String,
        val originalBytes: Long,
        val addedAt: Long,
        val mime: String,
    )

    class Session(val key: SecretKey)

    private fun dir(context: Context): File =
        File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun indexFile(context: Context) = File(dir(context), INDEX_NAME)

    fun exists(context: Context): Boolean = indexFile(context).exists()

    // ---- key handling ------------------------------------------------------

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    /** Creates the vault and stores a verifier so a wrong passphrase is detectable. */
    suspend fun create(context: Context, passphrase: String): Session =
        withContext(Dispatchers.IO) {
            require(passphrase.length >= 8) { "Use a passphrase of at least eight characters" }
            require(!exists(context)) { "A vault already exists on this device" }

            val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
            val key = deriveKey(passphrase.toCharArray(), salt, ITERATIONS)

            // Encrypting a known string gives us a way to check the passphrase
            // without keeping a hash of it anywhere.
            val verifier = encryptBytes(key, VERIFIER_PLAINTEXT.toByteArray())

            writeIndex(
                context,
                salt = salt,
                iterations = ITERATIONS,
                verifier = verifier,
                items = emptyList(),
            )
            Session(key)
        }

    suspend fun unlock(context: Context, passphrase: String): Session =
        withContext(Dispatchers.IO) {
            val index = readIndexJson(context) ?: error("There is no vault on this device yet")
            val salt = android.util.Base64.decode(index.getString("salt"), android.util.Base64.NO_WRAP)
            val iterations = index.optInt("iterations", ITERATIONS)
            val key = deriveKey(passphrase.toCharArray(), salt, iterations)

            val verifier = android.util.Base64.decode(
                index.getString("verifier"),
                android.util.Base64.NO_WRAP,
            )
            val plain = runCatching { decryptBytes(key, verifier) }.getOrNull()
            require(plain != null && String(plain) == VERIFIER_PLAINTEXT) {
                "That passphrase does not open this vault"
            }
            Session(key)
        }

    // ---- contents ----------------------------------------------------------

    fun list(context: Context): List<Item> {
        val index = readIndexJson(context) ?: return emptyList()
        val array = index.optJSONArray("items") ?: return emptyList()
        return (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            Item(
                id = item.getString("id"),
                name = item.getString("name"),
                originalBytes = item.optLong("bytes"),
                addedAt = item.optLong("at"),
                mime = item.optString("mime", "application/octet-stream"),
            )
        }.sortedByDescending { it.addedAt }
    }

    suspend fun add(
        context: Context,
        session: Session,
        uri: Uri,
        name: String,
        mime: String,
    ): Item = withContext(Dispatchers.IO) {
        val plain = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read that file")

        val id = java.util.UUID.randomUUID().toString()
        val encrypted = encryptBytes(session.key, plain)
        File(dir(context), id).writeBytes(encrypted)

        val item = Item(id, name, plain.size.toLong(), System.currentTimeMillis(), mime)
        val index = readIndexJson(context) ?: error("Vault index is missing")
        val items = list(context) + item
        writeIndex(
            context,
            salt = android.util.Base64.decode(index.getString("salt"), android.util.Base64.NO_WRAP),
            iterations = index.optInt("iterations", ITERATIONS),
            verifier = android.util.Base64.decode(
                index.getString("verifier"),
                android.util.Base64.NO_WRAP,
            ),
            items = items,
        )
        item
    }

    suspend fun extract(
        context: Context,
        session: Session,
        item: Item,
        output: OutputStream,
    ): Long = withContext(Dispatchers.IO) {
        val encrypted = File(dir(context), item.id)
        require(encrypted.exists()) { "That file is missing from the vault" }
        val plain = decryptBytes(session.key, encrypted.readBytes())
        output.write(plain)
        output.flush()
        plain.size.toLong()
    }

    suspend fun remove(context: Context, item: Item) = withContext(Dispatchers.IO) {
        File(dir(context), item.id).delete()
        val index = readIndexJson(context) ?: return@withContext
        writeIndex(
            context,
            salt = android.util.Base64.decode(index.getString("salt"), android.util.Base64.NO_WRAP),
            iterations = index.optInt("iterations", ITERATIONS),
            verifier = android.util.Base64.decode(
                index.getString("verifier"),
                android.util.Base64.NO_WRAP,
            ),
            items = list(context).filterNot { it.id == item.id },
        )
    }

    /** Deletes everything, including the index. Irreversible and clearly labelled. */
    suspend fun destroy(context: Context) = withContext(Dispatchers.IO) {
        dir(context).listFiles()?.forEach { it.delete() }
        dir(context).delete()
    }

    fun totalBytes(context: Context): Long =
        dir(context).listFiles()?.filter { it.name != INDEX_NAME }?.sumOf { it.length() } ?: 0L

    // ---- crypto ------------------------------------------------------------

    private fun encryptBytes(key: SecretKey, plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(plain)
        // The IV is not secret, but it must never repeat for a given key — a fresh
        // random one per file, stored alongside it.
        return iv + encrypted
    }

    private fun decryptBytes(key: SecretKey, payload: ByteArray): ByteArray {
        require(payload.size > IV_BYTES) { "This file is truncated" }
        val iv = payload.copyOfRange(0, IV_BYTES)
        val body = payload.copyOfRange(IV_BYTES, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(body)
    }

    // ---- index -------------------------------------------------------------

    private const val VERIFIER_PLAINTEXT = "draftbench-vault-v1"

    private fun readIndexJson(context: Context): JSONObject? = runCatching {
        val file = indexFile(context)
        if (!file.exists()) null else JSONObject(file.readText())
    }.getOrNull()

    private fun writeIndex(
        context: Context,
        salt: ByteArray,
        iterations: Int,
        verifier: ByteArray,
        items: List<Item>,
    ) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("bytes", item.originalBytes)
                    put("at", item.addedAt)
                    put("mime", item.mime)
                },
            )
        }
        val json = JSONObject().apply {
            put("salt", android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            put("iterations", iterations)
            put("verifier", android.util.Base64.encodeToString(verifier, android.util.Base64.NO_WRAP))
            put("items", array)
        }
        indexFile(context).writeText(json.toString())
    }
}
