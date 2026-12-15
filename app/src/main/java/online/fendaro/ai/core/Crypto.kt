package online.fendaro.ai.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Field-level encryption used for personal memory, profile and API keys. */
interface TextCipher {
    fun encrypt(plain: String): String
    fun decrypt(stored: String): String
}

/**
 * AES-256-GCM with a non-exportable key held in the Android Keystore (hardware-backed
 * on the Galaxy A56). Values look like "enc1:<base64(iv||ciphertext)>". Plain values
 * (written before encryption was enabled) are returned unchanged by [decrypt].
 */
class KeystoreCipher(private val alias: String = "fendaro_main_key_v1") : TextCipher {

    private val key: SecretKey by lazy { loadOrCreate() }

    private fun loadOrCreate(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    override fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        return try {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        } catch (e: Exception) {
            "" // key lost (e.g. app data restored to another phone) — value is unreadable
        }
    }

    companion object { const val PREFIX = "enc1:" }
}

/** No-op cipher for unit tests. */
object PlainCipher : TextCipher {
    override fun encrypt(plain: String) = plain
    override fun decrypt(stored: String) = stored
}

/**
 * Password-based encryption for backup files (PBKDF2-HMAC-SHA256, 120k iterations,
 * AES-256-GCM). Format: "FENDARO-BACKUP1" + salt(16) + iv(12) + ciphertext.
 */
object PasswordCrypto {
    private val MAGIC = "FENDARO-BACKUP1".toByteArray()

    fun isEncrypted(data: ByteArray) = data.size > MAGIC.size && data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    private fun derive(password: CharArray, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password, salt, 120_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    fun encrypt(data: ByteArray, password: String): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, derive(password.toCharArray(), salt), GCMParameterSpec(128, iv))
        return MAGIC + salt + iv + c.doFinal(data)
    }

    fun decrypt(data: ByteArray, password: String): ByteArray {
        require(isEncrypted(data)) { "Not an encrypted Fendaro backup" }
        var p = MAGIC.size
        val salt = data.copyOfRange(p, p + 16); p += 16
        val iv = data.copyOfRange(p, p + 12); p += 12
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, derive(password.toCharArray(), salt), GCMParameterSpec(128, iv))
        return c.doFinal(data, p, data.size - p)
    }
}
