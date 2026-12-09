package cz.fotoramecek.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PIN se ukládá jen jako sůl + hash (PBKDF2), nikdy v čitelné podobě. */
object PinHasher {
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 20_000
    private const val KEY_BITS = 256

    fun isValidPin(pin: String): Boolean = pin.length in 4..6 && pin.all { it in '0'..'9' }

    fun hash(pin: String, salt: ByteArray = newSalt(), iterations: Int = ITERATIONS): String {
        require(isValidPin(pin)) { "PIN musí mít 4–6 číslic" }
        val digest = derive(pin, salt, iterations)
        val enc = Base64.getEncoder()
        return "v1:$iterations:${enc.encodeToString(salt)}:${enc.encodeToString(digest)}"
    }

    fun verify(pin: String, stored: String): Boolean {
        val parts = stored.split(':')
        if (parts.size != 4 || parts[0] != "v1") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val dec = Base64.getDecoder()
        val salt = runCatching { dec.decode(parts[2]) }.getOrNull() ?: return false
        val expected = runCatching { dec.decode(parts[3]) }.getOrNull() ?: return false
        if (!isValidPin(pin)) return false
        return MessageDigest.isEqual(expected, derive(pin, salt, iterations))
    }

    private fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

/** Po 5 chybných pokusech následuje 1 minuta čekání. */
class PinAttemptLimiter(
    private val maxAttempts: Int = 5,
    private val lockMillis: Long = 60_000,
) {
    private var failures = 0
    private var lockedUntil = 0L

    fun isLocked(nowMillis: Long): Boolean = nowMillis < lockedUntil

    fun remainingLockMillis(nowMillis: Long): Long = (lockedUntil - nowMillis).coerceAtLeast(0)

    fun onSuccess() {
        failures = 0
        lockedUntil = 0
    }

    fun onFailure(nowMillis: Long) {
        failures++
        if (failures >= maxAttempts) {
            failures = 0
            lockedUntil = nowMillis + lockMillis
        }
    }
}
