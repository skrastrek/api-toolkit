package io.skrastrek.api.toolkit.auth

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Rs256Test {
    private val key = TestRsaKey.first.let { RsaPublicKey.fromJwk(it.n, it.e) }

    // Signed by the openssl CLI with the first test key, so the verifier is checked against an independent signer.
    private val token =
        "eyJhbGciOiJSUzI1NiIsImtpZCI6Im9wZW5zc2wifQ.eyJpc3MiOiJodHRwczovL2F1dGguZXhhbXBsZS5jb20iLCJzdWIiO" +
            "iJ1c2VyLWFiYyIsImNsaWVudF9pZCI6InRlc3QtY2xpZW50IiwiZXhwIjo0MTAyNDQ0ODAwLCJ0b2tlbl91c2UiOiJhY2Nlc" +
            "3MiLCJzY29wZSI6Im9wZW5pZCJ9.ZvmTTGYYNCOfx5uTmrdzX9m13-yusw-0pNhF559qhPxwa6e76hZsD3cSBDxEApWx78Zg" +
            "zRYSIve794VrIW7bQCGxekt8pHJuiYBJJ8ES4qVJFMgXgApp883yV-yErD3Pp4aQhFRIXXg4av3lHOAG2HbICh6NUS6YrZRi" +
            "CbDzj8o8aXWVpps6_6cdUsseExcgtCYpY3u3foTTo89kRXwpeQbmmIhiLYPTJ9iaZ1ekvdZEIB1NZT9N5uB91s6ZH88fg_mT" +
            "0R-3Yu9YrtXP7PL7ZMTfNj9cF83EG9yFXq3X7TmmSjkdd0-TJNTMfmIqefaw10PRdDbB1KmivkiJFpfdMA"

    private val signingInput = token.substringBeforeLast('.').encodeToByteArray()
    private val signature = base64UrlDecoder.decode(token.substringAfterLast('.'))

    @Test
    fun `verifies a signature made by openssl`() {
        assertTrue(key.verifyRs256(signingInput, signature))
    }

    @Test
    fun `rejects a changed message`() {
        assertFalse(key.verifyRs256(signingInput + 0x20, signature))
    }

    @Test
    fun `rejects a changed signature`() {
        for (index in listOf(0, signature.size / 2, signature.size - 1)) {
            val changed = signature.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertFalse(key.verifyRs256(signingInput, changed), "byte $index")
        }
    }

    @Test
    fun `rejects a signature of the wrong length`() {
        assertFalse(key.verifyRs256(signingInput, signature.copyOf(signature.size - 1)))
        assertFalse(key.verifyRs256(signingInput, byteArrayOf(0) + signature))
    }

    @Test
    fun `rejects a signature not below the modulus`() {
        assertFalse(key.verifyRs256(signingInput, ByteArray(signature.size) { 0xFF.toByte() }))
    }

    @Test
    fun `rejects the zero signature`() {
        assertFalse(key.verifyRs256(signingInput, ByteArray(signature.size)))
    }

    @Test
    fun `refuses keys shorter than 2048 bits`() {
        val n1024 = base64UrlEncoder.encode(ByteArray(128) { 0xFF.toByte() })
        assertFailsWith<IllegalArgumentException> { RsaPublicKey.fromJwk(n1024, "AQAB") }
    }

    @Test
    fun `refuses an even or trivial exponent`() {
        val n = TestRsaKey.next().n
        assertFailsWith<IllegalArgumentException> { RsaPublicKey.fromJwk(n, "AQ") }
        assertFailsWith<IllegalArgumentException> { RsaPublicKey.fromJwk(n, "Ag") }
    }
}
