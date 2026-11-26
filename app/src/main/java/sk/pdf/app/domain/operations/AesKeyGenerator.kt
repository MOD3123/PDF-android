// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import java.security.SecureRandom

/** Strength of the AES encryption applied to a PDF. */
enum class AesStrength(val keyBits: Int, val label: String) {
    AES_256(256, "AES-256"),
    AES_128(128, "AES-128")
}

/**
 * Generates the random key the "Encrypt PDF" tool uses instead of a user-chosen password.
 *
 * PDF encryption derives the real AES key from a password, so the generated key is a random
 * password with at least as many bits of entropy as the AES key itself. It uses a 32-symbol
 * alphabet without look-alike characters (no I, O, 0, 1), so every symbol carries exactly
 * 5 bits and the key can still be read or typed by hand: 26 symbols for AES-128, 52 for AES-256.
 */
object AesKeyGenerator {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val random = SecureRandom()

    fun length(strength: AesStrength): Int = (strength.keyBits + 4) / 5

    fun generate(strength: AesStrength, rnd: SecureRandom = random): String {
        val len = length(strength)
        return buildString(len) {
            repeat(len) { append(ALPHABET[rnd.nextInt(ALPHABET.length)]) }
        }
    }
}
