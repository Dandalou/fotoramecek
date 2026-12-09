package cz.fotoramecek.core

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN se ukládá jen jako sůl + hash (PBKDF2), nikdy v čitelné podobě.
 * Formát: "v2:<algoritmus>:<iterace>:<sůl hex>:<hash hex>". PBKDF2WithHmacSHA256 je na Androidu až
 * od verze 8, na Androidu 7 se použije PBKDF2WithHmacSHA1 (pro 4–6místný PIN s omezením pokusů stačí).
 */
object PinHasher {
    private val ALGORITHMS = listOf("PBKDF2WithHmacSHA256", "PBKDF2WithHmacSHA1")
    private const val ITERATIONS = 20_000
    private const val KEY_BITS = 256

    fun isValidPin(pin: String): Boolean = pin.length in 4..6 && pin.all { it in '0'..'9' }

    fun hash(
        pin: String,
        salt: ByteArray = newSalt(),
        iterations: Int = ITERATIONS,
        algorithm: String = availableAlgorithm(),
    ): String {
        require(isValidPin(pin)) { "PIN musí mít 4–6 číslic" }
        val digest = derive(pin, salt, iterations, algorithm)
        return "v2:$algorithm:$iterations:${salt.toHex()}:${digest.toHex()}"
    }

    fun verify(pin: String, stored: String): Boolean {
        val parts = stored.split(':')
        if (parts.size != 5 || parts[0] != "v2" || parts[1] !in ALGORITHMS) return false
        val iterations = parts[2].toIntOrNull()?.takeIf { it > 0 } ?: return false
        val salt = parts[3].hexToBytesOrNull() ?: return false
        val expected = parts[4].hexToBytesOrNull() ?: return false
        if (!isValidPin(pin)) return false
        val actual = runCatching { derive(pin, salt, iterations, parts[1]) }.getOrNull() ?: return false
        return MessageDigest.isEqual(expected, actual)
    }

    /** Nejlepší algoritmus, který zařízení umí. */
    fun availableAlgorithm(): String =
        ALGORITHMS.first { runCatching { SecretKeyFactory.getInstance(it) }.isSuccess }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytesOrNull(): ByteArray? {
        if (length % 2 != 0 || isEmpty()) return null
        return runCatching { ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }

    private fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    private fun derive(pin: String, salt: ByteArray, iterations: Int, algorithm: String): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance(algorithm).generateSecret(spec).encoded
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
