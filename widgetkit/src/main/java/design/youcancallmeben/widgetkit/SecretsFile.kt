package design.youcancallmeben.widgetkit

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secrets at rest: one JSON blob, AES-256-GCM, key in Android Keystore,
 * fresh IV each write, file in noBackupFilesDir. A blob that cannot be
 * decrypted is deleted and reads as empty, never a crash.
 */
class SecretsFile<T>(
    context: Context,
    fileName: String,
    private val keyAlias: String,
    private val serializer: KSerializer<T>,
) {
    private val baseFile = File(context.noBackupFilesDir, fileName)
    private val file = AtomicFile(baseFile)
    private val json = Json { ignoreUnknownKeys = true }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val IV_LENGTH = 12
        const val TAG_LENGTH_BITS = 128
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    @Synchronized
    fun write(value: T) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(json.encodeToString(serializer, value).toByteArray())
        val stream = file.startWrite()
        try {
            stream.write(cipher.iv + encrypted)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    /** What was last written, or null if nothing was. Throws when it cannot be read for now. */
    @Synchronized
    fun read(): T? = try {
        val blob = file.readFully()
        if (blob.size < IV_LENGTH + TAG_LENGTH_BITS / 8) throw SerializationException("Truncated secrets")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_LENGTH_BITS, blob, 0, IV_LENGTH))
        val plain = cipher.doFinal(blob, IV_LENGTH, blob.size - IV_LENGTH)
        try {
            json.decodeFromString(serializer, plain.toString(Charsets.UTF_8))
        } catch (_: IllegalArgumentException) {
            file.delete()
            null
        }
    } catch (e: java.io.FileNotFoundException) {
        if (baseFile.exists() || File(baseFile.path + ".bak").exists()) throw e
        null
    } catch (e: Exception) {
        val invalidated = generateSequence<Throwable>(e) { it.cause }
            .any { it is KeyPermanentlyInvalidatedException }
        when {
            invalidated -> {
                file.delete()
                KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(keyAlias)
            }
            e is BadPaddingException || e is IllegalBlockSizeException ||
                e is SerializationException -> file.delete()
            else -> throw e
        }
        null
    }

    @Synchronized
    fun clear() = file.delete()
}
