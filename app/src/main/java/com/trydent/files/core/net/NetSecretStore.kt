package com.trydent.files.core.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.trydent.files.core.vfs.FsException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Passwords, private keys and passphrases, one encrypted blob per connection in
 * filesDir/network-secrets.json. The AES/GCM key lives in the Android Keystore and never leaves it.
 */
class NetSecretStore(context: Context, fileName: String = "network-secrets.json") {
    private val file = File(context.filesDir, fileName)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), String.serializer())
    private val lock = Any()
    private val store = SafeFile(file)
    private var blobs: MutableMap<String, String> = read()

    fun get(id: String): NetSecrets? = synchronized(lock) {
        val blob = blobs[id] ?: return null
        runCatching { json.decodeFromString(NetSecrets.serializer(), String(decrypt(Base64.decode(blob, Base64.NO_WRAP)))) }.getOrNull()
    }

    fun set(id: String, secrets: NetSecrets) = synchronized(lock) {
        val blob = try {
            Base64.encodeToString(encrypt(json.encodeToString(NetSecrets.serializer(), secrets).toByteArray()), Base64.NO_WRAP)
        } catch (e: Exception) {
            throw FsException("Couldn't store the password securely on this phone", e)
        }
        blobs[id] = blob
        write()
    }

    fun remove(id: String) = synchronized(lock) { if (blobs.remove(id) != null) write() }

    private fun read(): MutableMap<String, String> =
        store.read { json.decodeFromString(serializer, it) }?.toMutableMap() ?: mutableMapOf()

    private fun write() {
        try {
            store.write(json.encodeToString(serializer, blobs))
        } catch (e: Exception) {
            throw FsException("Couldn't save the password on this phone", e)
        }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    /** IV (12 bytes) followed by the ciphertext. */
    private fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key())
        return c.iv + c.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        return c.doFinal(data, 12, data.size - 12)
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "trydent_net"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
