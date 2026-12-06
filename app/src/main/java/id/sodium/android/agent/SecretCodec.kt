package id.sodium.android.agent

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted storage for the agent's secrets (LLM API key, Telegram
 * bot token) — the Android equivalent of desktop's DPAPI storage
 * (`agent.rs`: `AgentSecrets`, DPAPI-encrypted in config.json).
 *
 * The key is a 256-bit AES key generated inside AndroidKeyStore and
 * never leaves it; values are AES/GCM/NoPadding with a fresh random
 * 12-byte IV per value, stored as Base64 `iv:ciphertext`. There is
 * NO plaintext fallback: if the KeyStore is unavailable (broken
 * device keystore, some emulators), [AndroidKeyStoreCodec] throws
 * and the Agent settings show an error instead of silently writing
 * the secret in clear text.
 *
 * The interface exists so the round-trip logic is unit-testable on
 * the JVM with an in-memory AES/GCM codec (see test sources) — the
 * KeyStore itself cannot run in a JVM unit test.
 */
interface SecretCodec {
    fun encrypt(plain: String): String
    fun decrypt(cipherText: String): String?
}

class AndroidKeyStoreCodec : SecretCodec {

    private val alias = "sodium_agent_key"

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipherText, Base64.NO_WRAP)
    }

    override fun decrypt(cipherText: String): String? {
        return try {
            val parts = cipherText.split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val bytes = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(bytes), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
