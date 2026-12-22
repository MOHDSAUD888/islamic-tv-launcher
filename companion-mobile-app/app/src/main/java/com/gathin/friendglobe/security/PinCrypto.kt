package com.gathin.friendglobe.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class HashedSecret(
    val hashBase64: String,
    val saltBase64: String,
    val iterations: Int,
    val algorithm: String
)

/** PBKDF2 hashing and verification helpers for app PINs and recovery codes. */
object PinCrypto {

    const val ALGORITHM = "PBKDF2WithHmacSHA256"
    const val DEFAULT_ITERATIONS = 120_000
    const val SALT_BYTES = 16
    const val KEY_LENGTH_BITS = 256
    const val RECOVERY_CODE_LENGTH = 12

    private const val RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val secureRandom = SecureRandom()

    fun isValidPin(pin: String): Boolean =
        pin.length in 4..6 && pin.all { it in '0'..'9' }

    fun generateSalt(bytes: Int = SALT_BYTES): ByteArray {
        require(bytes > 0) { "Salt length must be positive" }
        return ByteArray(bytes).also(secureRandom::nextBytes)
    }

    fun hashSecret(
        secret: String,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray = generateSalt()
    ): HashedSecret {
        require(iterations > 0) { "Iterations must be positive" }
        require(salt.isNotEmpty()) { "Salt must not be empty" }

        val chars = secret.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_LENGTH_BITS)
        return try {
            val hash = SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
            val encoder = Base64.getEncoder()
            HashedSecret(
                hashBase64 = encoder.encodeToString(hash),
                saltBase64 = encoder.encodeToString(salt),
                iterations = iterations,
                algorithm = ALGORITHM
            )
        } finally {
            chars.fill('\u0000')
            spec.clearPassword()
        }
    }

    fun verifySecret(secret: String, stored: HashedSecret): Boolean {
        if (secret.isEmpty() ||
            stored.hashBase64.isBlank() ||
            stored.saltBase64.isBlank() ||
            stored.iterations <= 0 ||
            stored.algorithm.isBlank()
        ) {
            return false
        }

        val decoder = Base64.getDecoder()
        val expectedHash = try {
            decoder.decode(stored.hashBase64)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val salt = try {
            decoder.decode(stored.saltBase64)
        } catch (_: IllegalArgumentException) {
            return false
        }
        if (expectedHash.isEmpty() || salt.isEmpty()) {
            return false
        }

        val chars = secret.toCharArray()
        val spec = PBEKeySpec(chars, salt, stored.iterations, KEY_LENGTH_BITS)
        return try {
            val derived = SecretKeyFactory.getInstance(stored.algorithm).generateSecret(spec).encoded
            MessageDigest.isEqual(derived, expectedHash)
        } catch (_: Exception) {
            false
        } finally {
            chars.fill('\u0000')
            spec.clearPassword()
        }
    }

    fun generateRecoveryCode(): String {
        val raw = buildString(RECOVERY_CODE_LENGTH + 2) {
            repeat(RECOVERY_CODE_LENGTH) { index ->
                if (index == 4 || index == 8) append('-')
                append(RECOVERY_ALPHABET[secureRandom.nextInt(RECOVERY_ALPHABET.length)])
            }
        }
        return raw
    }

    fun normalizeRecoveryCode(raw: String): String =
        buildString(raw.length) {
            for (ch in raw) {
                if (ch != '-' && !ch.isWhitespace()) {
                    append(ch)
                }
            }
        }.uppercase(Locale.US)

    fun hashRecoveryCode(code: String, iterations: Int = DEFAULT_ITERATIONS): HashedSecret =
        hashSecret(normalizeRecoveryCode(code), iterations = iterations)

    fun verifyRecoveryCode(rawInput: String, stored: HashedSecret): Boolean {
        val normalized = normalizeRecoveryCode(rawInput)
        if (normalized.length != RECOVERY_CODE_LENGTH) return false
        return verifySecret(normalized, stored)
    }
}
