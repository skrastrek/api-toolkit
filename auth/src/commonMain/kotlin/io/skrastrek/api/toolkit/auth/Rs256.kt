package io.skrastrek.api.toolkit.auth

import com.ionspin.kotlin.bignum.integer.BigInteger
import com.ionspin.kotlin.bignum.integer.Sign
import okio.ByteString.Companion.toByteString

/**
 * An RSA public key that verifies RS256 signatures: RSASSA-PKCS1-v1_5 with SHA-256 (RFC 8017, section 8.2.2).
 *
 * Verification uses only public data, the issuer's key and the token, so unlike signing it has no secret that its
 * timing could leak. It does not parse the decoded signature; it builds the one encoding that is valid for the message
 * and compares the two, which rules out the forgeries that lenient PKCS#1 v1.5 parsers allow.
 */
internal class RsaPublicKey private constructor(
    private val modulus: BigInteger,
    private val exponent: BigInteger,
    /** The modulus' length in bytes, which every signature has. */
    private val size: Int,
) {
    fun verifyRs256(
        message: ByteArray,
        signature: ByteArray,
    ): Boolean {
        if (signature.size != size) return false
        val s = BigInteger.fromByteArray(signature, Sign.POSITIVE)
        if (s >= modulus) return false
        val encoded =
            s
                .toModularBigInteger(modulus)
                .pow(exponent)
                .residue
                .toFixedSizeByteArray(size) ?: return false
        return encoded.constantTimeEquals(rs256Encoding(message, size))
    }

    companion object {
        /** RFC 7518 recommends no less, and it is what Cognito and other issuers use. */
        private const val MIN_MODULUS_BYTES = 256

        /** The key in a JWK's base64url `n` (modulus) and `e` (exponent). */
        fun fromJwk(
            n: String,
            e: String,
        ): RsaPublicKey {
            val modulusBytes = base64UrlDecoder.decode(n).dropLeadingZeros()
            val exponentBytes = base64UrlDecoder.decode(e).dropLeadingZeros()
            require(modulusBytes.size >= MIN_MODULUS_BYTES) { "RSA modulus shorter than ${MIN_MODULUS_BYTES * 8} bits" }
            require(modulusBytes.last().toInt() and 1 == 1) { "RSA modulus is even" }
            require(exponentBytes.isNotEmpty() && exponentBytes.last().toInt() and 1 == 1) { "RSA exponent is not odd" }
            val exponent = BigInteger.fromByteArray(exponentBytes, Sign.POSITIVE)
            require(exponent > BigInteger.ONE) { "RSA exponent is 1" }
            return RsaPublicKey(BigInteger.fromByteArray(modulusBytes, Sign.POSITIVE), exponent, modulusBytes.size)
        }
    }
}

/** DER of the DigestInfo prefix for SHA-256 (RFC 8017, section 9.2, note 1); the 32-byte hash follows it. */
private val SHA256_DIGEST_INFO_PREFIX =
    byteArrayOf(
        0x30,
        0x31,
        0x30,
        0x0d,
        0x06,
        0x09,
        0x60,
        0x86.toByte(),
        0x48,
        0x01,
        0x65,
        0x03,
        0x04,
        0x02,
        0x01,
        0x05,
        0x00,
        0x04,
        0x20,
    )

/** EMSA-PKCS1-v1_5 (RFC 8017, section 9.2): `00 01 FF…FF 00 DigestInfo`, [size] bytes long. */
internal fun rs256Encoding(
    message: ByteArray,
    size: Int,
): ByteArray {
    val digestInfo = SHA256_DIGEST_INFO_PREFIX + message.toByteString().sha256().toByteArray()
    val separator = size - digestInfo.size - 1
    // At least eight bytes of FF padding.
    require(separator >= 10) { "RSA modulus too short for SHA-256" }
    return ByteArray(size).also {
        it[1] = 0x01
        it.fill(0xFF.toByte(), 2, separator)
        digestInfo.copyInto(it, separator + 1)
    }
}

private fun ByteArray.dropLeadingZeros(): ByteArray {
    val first = indexOfFirst { it != 0.toByte() }
    return if (first < 0) ByteArray(0) else copyOfRange(first, size)
}

/** The value's big-endian bytes left-padded to [size], or null if it needs more. */
internal fun BigInteger.toFixedSizeByteArray(size: Int): ByteArray? {
    val bytes = if (isZero()) ByteArray(0) else toByteArray().dropLeadingZeros()
    if (bytes.size > size) return null
    return ByteArray(size - bytes.size) + bytes
}
