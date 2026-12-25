package com.gabrieli2806.gring.ring

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** There is a key, but Android's Keystore did not open it now. It is not the same as having none. */
class KeyUnreadable(cause: Throwable) : Exception(cause)

/** Null only when nothing is [sealed]. */
internal fun openSealed(sealed: String?, open: (String) -> String): String? = sealed?.let { try { open(it) } catch (e: Exception) { throw KeyUnreadable(e) } }

/**
 * The ring's key, encrypted with a key that never leaves the phone's Keystore. It is the only way back into the
 * ring without a reset, so it is never logged and never goes into a backup or an export of the data.
 */
class KeyVault(context: Context) {
    private val prefs = context.getSharedPreferences("ring_vault", Context.MODE_PRIVATE)

    /** Does not open it, so a Keystore that fails does not look like a ring that was never connected. */
    val hasKey: Boolean get() = prefs.contains("key")

    /** Throws [KeyUnreadable], as [pending] does. */
    val key: String? get() = read("key")
    /** Saved before a pairing starts: if the link breaks half way, the ring may already have it. */
    val pending: String? get() = read("pending")

    fun save(hex: String) = write("key", hex)

    fun mint(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }.also { write("pending", it) }

    /** The ring took the pending key. It moves as it is, still sealed: nothing here may fail now. */
    fun promote() { prefs.getString("pending", null)?.let { prefs.edit(commit = true) { putString("key", it); remove("pending") } } }

    fun clear() = prefs.edit(commit = true) { remove("key") }

    private fun read(name: String): String? = openSealed(prefs.getString(name, null)) { sealed ->
        val raw = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, checkNotNull(stored()) { "no Keystore key" }, GCMParameterSpec(128, raw, 0, IV)) }
        String(c.doFinal(raw, IV, raw.size - IV), Charsets.US_ASCII)
    }

    private fun write(name: String, hex: String) {
        val c = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        val sealed = Base64.encodeToString(c.iv + c.doFinal(hex.toByteArray(Charsets.US_ASCII)), Base64.NO_WRAP)
        check(prefs.edit().putString(name, sealed).commit()) { "The key could not be saved" }
    }

    private fun stored(): SecretKey? = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as? SecretKey

    private fun secret(): SecretKey {
        stored()?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    companion object {
        private const val ALIAS = "gring.ring-key"
        private const val MODE = "AES/GCM/NoPadding"
        private const val IV = 12

        /** Reads a key file: 32 hexadecimal characters, as Open Ring and GRing write it. */
        fun parse(text: String): String? = text.trim().lowercase().takeIf { t -> t.length == 32 && t.all { it in '0'..'9' || it in 'a'..'f' } }
    }
}
