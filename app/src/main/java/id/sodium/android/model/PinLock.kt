package id.sodium.android.model

import java.security.MessageDigest
import java.util.UUID

/**
 * Optional app PIN lock (desktop: Keamanan / PIN lock).
 * The PIN is never stored in plaintext: only `salt` + SHA-256
 * ("$salt:$pin") are kept in DataStore. A wrong PIN reveals nothing
 * about the right one. Pure JVM — unit-testable.
 */
object PinLock {

    fun isValidPin(pin: String): Boolean =
        pin.length >= 4 && pin.all { it.isDigit() }

    fun generateSalt(): String = UUID.randomUUID().toString()

    fun hash(pin: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest("$salt:$pin".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun verify(pin: String, salt: String?, storedHash: String?): Boolean {
        if (salt.isNullOrEmpty() || storedHash.isNullOrEmpty()) return false
        if (!isValidPin(pin)) return false
        return hash(pin, salt) == storedHash
    }
}
