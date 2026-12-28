package io.skrastrek.api.toolkit.auth

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JwtValidatorTest {
    private suspend fun fixture(): Pair<TestSigningKey, JwtValidator> {
        val key = TestSigningKey.generate()
        val validator =
            JwtValidator(
                issuer = ISSUER,
                allowedClientIds = setOf(CLIENT_ID),
                jwkSetProvider = JwkSetProvider { mapOf(KID to key.jwk) },
            )
        return key to validator
    }

    // --- Happy paths ---

    @Test
    fun `valid user token returns non-client-credentials JwtClaims`() =
        runTest {
            val (key, validator) = fixture()
            val claims =
                validator.validate(
                    key.buildToken(
                        payloadJson =
                            buildPayloadJson(
                                sub = "user-abc",
                                email = "alice@example.com",
                                givenName = "Alice",
                                groups = listOf("organizers"),
                                scope = "openid profile",
                            ),
                    ),
                )
            assertEquals("user-abc", claims.sub)
            assertEquals(CLIENT_ID, claims.clientId)
            assertEquals(listOf("openid", "profile"), claims.scope)
            assertFalse(claims.isClientCredentials())
            assertEquals("alice@example.com", claims.raw["email"]?.jsonPrimitive?.content)
            assertEquals("Alice", claims.raw["given_name"]?.jsonPrimitive?.content)
        }

    @Test
    fun `valid client credentials token returns isClientCredentials true`() =
        runTest {
            val (key, validator) = fixture()
            val claims = validator.validate(key.buildToken(payloadJson = buildPayloadJson(sub = CLIENT_ID)))
            assertEquals(CLIENT_ID, claims.sub)
            assertTrue(claims.isClientCredentials())
        }

    // --- Structural failures ---

    @Test
    fun `token with wrong number of parts throws MalformedJwt`() =
        runTest {
            val (_, validator) = fixture()
            assertFailsWith<MalformedJwt> { validator.validate("only.two") }
        }

    @Test
    fun `non-base64 header throws MalformedJwt`() =
        runTest {
            val (_, validator) = fixture()
            assertFailsWith<MalformedJwt> { validator.validate("!!!.payload.sig") }
        }

    // --- Algorithm check ---

    @Test
    fun `token with unsupported algorithm throws UnsupportedAlgorithm`() =
        runTest {
            val (key, validator) = fixture()
            assertFailsWith<UnsupportedAlgorithm> { validator.validate(key.buildToken(alg = "HS256")) }
        }

    @Test
    fun `token with missing alg header throws UnsupportedAlgorithm`() =
        runTest {
            val (key, validator) = fixture()
            val token = key.sign("""{"kid":"$KID"}""", buildPayloadJson())
            assertFailsWith<UnsupportedAlgorithm> { validator.validate(token) }
        }

    // --- Key lookup ---

    @Test
    fun `token signed by different key throws InvalidSignature`() =
        runTest {
            val (_, validator) = fixture()
            val other = TestSigningKey.generate()
            assertFailsWith<InvalidSignature> { validator.validate(other.buildToken()) }
        }

    @Test
    fun `token with unknown kid throws UnknownSigningKey`() =
        runTest {
            val (key, validator) = fixture()
            assertFailsWith<UnknownSigningKey> { validator.validate(key.buildToken(kid = "unknown-kid")) }
        }

    @Test
    fun `published key not meant for RS256 signatures is not used`() =
        runTest {
            val key = TestSigningKey.generate()
            val validator =
                JwtValidator(ISSUER, setOf(CLIENT_ID), JwkSetProvider { mapOf(KID to key.jwk.copy(use = "enc")) })
            assertFailsWith<UnknownSigningKey> { validator.validate(key.buildToken()) }
        }

    // --- Signature ---

    @Test
    fun `token with tampered payload throws InvalidSignature`() =
        runTest {
            val (key, validator) = fixture()
            val parts = key.buildToken().split(".")
            val tampered = base64UrlEncoder.encode(buildPayloadJson(sub = "x").encodeToByteArray())
            assertFailsWith<InvalidSignature> { validator.validate("${parts[0]}.$tampered.${parts[2]}") }
        }

    @Test
    fun `token with non-base64 signature throws InvalidSignature`() =
        runTest {
            val (key, validator) = fixture()
            val parts = key.buildToken().split(".")
            assertFailsWith<InvalidSignature> { validator.validate("${parts[0]}.${parts[1]}.!!!") }
        }

    // --- Claim validation ---

    @Test
    fun `wrong issuer throws InvalidIssuer`() =
        runTest {
            val (key, validator) = fixture()
            assertFailsWith<InvalidIssuer> {
                validator.validate(key.buildToken(payloadJson = buildPayloadJson(iss = "https://evil.example.com")))
            }
        }

    @Test
    fun `wrong token_use throws MalformedJwt`() =
        runTest {
            val (key, validator) = fixture()
            assertFailsWith<MalformedJwt> { validator.validate(key.buildToken(payloadJson = buildPayloadJson(tokenUse = "id"))) }
        }

    @Test
    fun `unauthorized client_id throws UnauthorizedClient`() =
        runTest {
            val (key, validator) = fixture()
            assertFailsWith<UnauthorizedClient> {
                validator.validate(key.buildToken(payloadJson = buildPayloadJson(clientId = "other")))
            }
        }

    @Test
    fun `expired token throws TokenExpired`() =
        runTest {
            val (key, validator) = fixture()
            assertFailsWith<TokenExpired> {
                validator.validate(key.buildToken(payloadJson = buildPayloadJson(exp = nowEpochSeconds() - 3600)))
            }
        }

    @Test
    fun `token expiring within clock skew is accepted`() =
        runTest {
            val (key, validator) = fixture()
            validator.validate(key.buildToken(payloadJson = buildPayloadJson(exp = nowEpochSeconds() - 20)))
        }
}
