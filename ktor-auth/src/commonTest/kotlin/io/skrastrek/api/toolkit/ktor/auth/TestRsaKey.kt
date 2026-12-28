package io.skrastrek.api.toolkit.ktor.auth

import com.ionspin.kotlin.bignum.integer.BigInteger
import com.ionspin.kotlin.bignum.integer.Sign
import okio.ByteString.Companion.toByteString
import kotlin.io.encoding.Base64

// Declared before KEYS, which uses it while the file initialises.
private val testBase64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

/**
 * A fixed 2048-bit RSA key made with the openssl CLI, which signs RS256 as an issuer would: the test-only inverse of
 * the verifier, with the private exponent [d]. Fixed keys keep the tests free of a key generator.
 */
internal class TestRsaKey(
    /** base64url modulus, as in a JWK. */
    val n: String,
    /** base64url private exponent. */
    d: String,
) {
    val e = "AQAB"

    private val modulusBytes = testBase64Url.decode(n)
    private val modulus = BigInteger.fromByteArray(modulusBytes, Sign.POSITIVE)
    private val privateExponent = BigInteger.fromByteArray(testBase64Url.decode(d), Sign.POSITIVE)

    fun signRs256(message: ByteArray): ByteArray =
        BigInteger
            .fromByteArray(rs256Encoding(message, modulusBytes.size), Sign.POSITIVE)
            .toModularBigInteger(modulus)
            .pow(privateExponent)
            .residue
            .toFixedSizeByteArray(modulusBytes.size)!!

    companion object {
        private var next = 0

        /** The key the openssl-signed token in Rs256Test was signed with. */
        val first: TestRsaKey get() = KEYS.first()

        /** The fixed keys in turn, so consecutive calls give different keys. */
        fun next(): TestRsaKey = KEYS[next++ % KEYS.size]
    }
}

private val KEYS =
    listOf(
        TestRsaKey(
            n =
                "nifiBNlbZJ2W5S9fPEZvP2JkXfjQ0__FVxapPNS7rGhlV7xi-VzW9HmWXFMQeW3FrXwUw3wsHjSV2o-1yu-q75-SbpQZL7B5" +
                    "DEZ0bmPvzNqzEwsxyiwfAKKJhNsXCYfhuwpDgdyoonmRK-gsGE2TKQKSv_H6b8SdbVQFHwz-Ch8SOhwuHwI6zKqNo9pTrvYS" +
                    "t45FaRbODN3z3NIhxh9hDNvZn4wS-ev13Fk6dRHqknqyLaMUlzzc663mr9QSSLK237N6WS-Fg8IY7xNJjD5gcuFh0n8GOg4y" +
                    "uUF0m2Lo15V8SiD23qhZ-J8rCahfF50l6xnVr2H4b21rIuO2ty2HeQ",
            d =
                "CmLZyRy8ZOqjyVrnjlidH1Sm_QmFLpmU4ZJnkcrx-jFZj73w4qmx-hhureh3OVTipEZ07J41HX9cOfVcaGkog2z_cPXr2NcQ" +
                    "0_lf1bddZ569yine3q_avLAah4LbIUaZpdlXiT8u7zXm493ENjezStWpl85cdnDl2min9MaQe6SSmke_WQo6Mm1U_Qo8B3N8" +
                    "hw6wGmty2ym8-FhTHLVXGhvAwSJPUI8N5JLYu5NYoCDm0FVBklGnFjTiDDXvAzY9BN7TWr3AP2bqpOvs_AwNMaotTmj2__zP" +
                    "Hhyub84k9pI-ONHt9ygzbOnW1MIEbPJ7QfoWT6BgvgZvDK8V9TViaQ",
        ),
        TestRsaKey(
            n =
                "zgwWQGkFBvEC8XJ7YNKm6XIItxtde1U0SXeAtQCPidrLpP2c8CtDYBQWnQwwyldHvBeJM0qL9-I69XlqdCBmixgUtTAOvG03" +
                    "ve5iKDy9OY-xODQY1wmivzvJ8tryUO_ynmrwtzjJO2xFqCNLrcrx9PAJ4W0ec_nTD-uWRH_Au_HN68_q2jXN_gf_cF3N0z7s" +
                    "6GkBBTeiXZGb-aJ2Li0ShYum2JIGjoMn7j61a-z9PjSIPzSzw92b3DvLEAIQ_SxeEqS-9GHWvaa9G9JnHWK4tEIZIM4Y2cPG" +
                    "HEWssyoOgPTnqmj-90ZcMg51GF7jHwSyDIYd3s8F2sTGwhgL3uzkIw",
            d =
                "TMfhRNg9qNQH0jxkcHSfAS_ewoj-gVaDWPsgqZJPasHvEAj3weGFRljGAnjH96alkxg8JrJZTSJu8QlxG1v1ilCLaudBHoMe" +
                    "efbKeg8EPl5m3jg_p2YuUM-xVf-zu2hmwxS7pbMR_cQ_gsPAUD9ngWwvamL0ragDOBQEl3r5sa7ihL8lvaBsWrmE0wUZ4Egq" +
                    "IG2gudIJkoE_IDEOIje0fh3Or6yBZhUDaH58GvTzmCelE3tRCY940L26ij74AnkOB2UZrwBvVrW9NTaDZF90Sd-LbPlwVztj" +
                    "l8bsNHtDUOQjxUUv_0SgDFNldg8loD8FlaBEbwNIYoZWLMN9jaKPnQ",
        ),
        TestRsaKey(
            n =
                "wAiKL_da5wKIYKZp53RPIiprpw-7OYP9z7RKydB73b1G40lgvZep5FpVSvpfwDhrR9cxa9-31st3EgKTsEo3eGB5XfLiUtZE" +
                    "pp6dyIvBf0PPlX8M0ER9YnaXDSUtTd6rZ2VcYPczlMw7YZgFlfZBl6kipnOrZialWWdqmhDjSEx6YXL91tbhyqrWG6_OhneG" +
                    "KJDzew3k0srcNR4jU4uC_lC4RZfMobHAbn0LwoEhmvpNT10dDCG-nqatgUsplyvOV_IaKs3PKynk_Yf8nieEShf5flS-4oZm" +
                    "KGZszmxP2hN_ogAOjc-gd6OHNklidZMofvWRzvDIqCIsJFmPtzeHCQ",
            d =
                "HLhKPoE-gaUx006gMSMGgMQaZJpoNGJmr801kDhThia8NtrvEnvfx0yxS-zlLCDj_pMTC6CiZIf6j2F-SBPZdvHqxN_B9ISi" +
                    "MM8xJuCr-EYigifFuVI89GBrF-ay_13pgaW5qrDd8IeY6_AqCbMSPUXo7j8HZ9goy5W5bkBPVa0Dr_7cqTSXBgujXRS8uqyp" +
                    "7pf_xHdDk_6wT-5bv_quHhcssyfSFUNweg1xr80DD-reoF9d0FsEe3UHxV4_E0UmAY-qlTedKn-0sHp6U0dwsKqNzi_IeFsZ" +
                    "6NyX83nUDTJfNsVIgyHBUnLa6omgLUHprIsgMt3XsureHUtaS2MIJw",
        ),
    )

// The auth module's RS256 encoding is internal to it; this copy serves only to sign test tokens.
private val SHA256_DIGEST_INFO_PREFIX =
    byteArrayOf(0x30, 0x31, 0x30, 0x0d, 0x06, 0x09, 0x60, 0x86.toByte(), 0x48, 0x01, 0x65, 0x03, 0x04, 0x02, 0x01, 0x05, 0x00, 0x04, 0x20)

private fun rs256Encoding(
    message: ByteArray,
    size: Int,
): ByteArray {
    val digestInfo = SHA256_DIGEST_INFO_PREFIX + message.toByteString().sha256().toByteArray()
    return ByteArray(size).also {
        it[1] = 0x01
        it.fill(0xFF.toByte(), 2, size - digestInfo.size - 1)
        digestInfo.copyInto(it, size - digestInfo.size)
    }
}

private fun BigInteger.toFixedSizeByteArray(size: Int): ByteArray? {
    val bytes = toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
    return if (bytes.size > size) null else ByteArray(size - bytes.size) + bytes
}
