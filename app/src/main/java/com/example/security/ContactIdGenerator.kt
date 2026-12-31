package com.example.security

import java.security.SecureRandom

/**
 * Generates and validates exactly 10-digit application Contact IDs using CSPRNG.
 * Contact IDs are random app identifiers, NOT phone numbers and NOT proof of identity.
 */
object ContactIdGenerator {

    private val secureRandom = SecureRandom()
    private val TEN_DIGIT_REGEX = Regex("^\\d{10}$")

    /**
     * Generates a cryptographically random 10-digit Contact ID in range [1000000000, 9999999999]
     * using rejection sampling to avoid modulo bias.
     */
    fun generate(random: SecureRandom = secureRandom): String {
        val bound = 9_000_000_000L
        var candidate: Long
        do {
            val raw = random.nextLong() and Long.MAX_VALUE
            candidate = raw % bound
            // Rejection sampling check to eliminate modulo bias
        } while (raw - candidate + (bound - 1L) < 0L)
        return (1_000_000_000L + candidate).toString()
    }

    fun isValid(id: String): Boolean = TEN_DIGIT_REGEX.matches(id.trim())

    fun normalize(raw: String): String = raw.filter { it.isDigit() }.take(10)

    fun formatGrouped(id: String): String {
        val clean = id.trim()
        return if (TEN_DIGIT_REGEX.matches(clean)) {
            "${clean.substring(0, 3)} ${clean.substring(3, 6)} ${clean.substring(6, 10)}"
        } else {
            clean
        }
    }
}
