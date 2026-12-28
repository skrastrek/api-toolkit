package io.skrastrek.api.toolkit.auth

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SigningKeyRotationTest {
    private class CountingProvider(
        var keys: Map<String?, JwkKey>,
    ) : JwkSetProvider {
        var fetches = 0
        var failNext = false

        override suspend fun getKeys(): Map<String?, JwkKey> {
            fetches++
            if (failNext) {
                failNext = false
                error("issuer unavailable")
            }
            return keys
        }
    }

    private fun validator(
        provider: JwkSetProvider,
        clock: TestClock,
    ) = JwtValidator(ISSUER, setOf(CLIENT_ID), provider, clock, minKeyRefreshInterval = 1.minutes)

    @Test
    fun `keys are fetched once for repeated tokens`() =
        runTest {
            val key = TestSigningKey.generate("a")
            val provider = CountingProvider(mapOf("a" to key.jwk))
            val validator = validator(provider, TestClock())

            repeat(3) { validator.validate(key.buildToken()) }

            assertEquals(1, provider.fetches)
        }

    @Test
    fun `key rotated in at the issuer is picked up without a restart`() =
        runTest {
            val old = TestSigningKey.generate("old")
            val new = TestSigningKey.generate("new")
            val provider = CountingProvider(mapOf("old" to old.jwk))
            val clock = TestClock()
            val validator = validator(provider, clock)
            validator.validate(old.buildToken())

            provider.keys = mapOf("old" to old.jwk, "new" to new.jwk)
            clock.advance(2.minutes)
            validator.validate(new.buildToken())

            assertEquals(2, provider.fetches)
        }

    @Test
    fun `unknown key ids refetch at most once per interval`() =
        runTest {
            val key = TestSigningKey.generate("a")
            val provider = CountingProvider(mapOf("a" to key.jwk))
            val clock = TestClock()
            val validator = validator(provider, clock)
            validator.validate(key.buildToken())

            clock.advance(2.minutes)
            repeat(5) { i ->
                assertFailsWith<UnknownSigningKey> { validator.validate(key.buildToken(kid = "made-up-$i")) }
                clock.advance(1.seconds)
            }

            assertEquals(2, provider.fetches)
        }

    @Test
    fun `failed first fetch is retried on the next token`() =
        runTest {
            val key = TestSigningKey.generate("a")
            val provider = CountingProvider(mapOf("a" to key.jwk)).apply { failNext = true }
            val validator = validator(provider, TestClock())

            assertFailsWith<IllegalStateException> { validator.validate(key.buildToken()) }
            validator.validate(key.buildToken())

            assertEquals(2, provider.fetches)
        }

    @Test
    fun `failed refresh keeps the known keys`() =
        runTest {
            val key = TestSigningKey.generate("a")
            val provider = CountingProvider(mapOf("a" to key.jwk))
            val clock = TestClock()
            val validator = validator(provider, clock)
            validator.validate(key.buildToken())

            clock.advance(2.minutes)
            provider.failNext = true
            assertFailsWith<IllegalStateException> { validator.validate(key.buildToken(kid = "unknown")) }
            // Within the interval of the failed attempt: no new fetch, known keys still work.
            assertFailsWith<UnknownSigningKey> { validator.validate(key.buildToken(kid = "unknown")) }
            validator.validate(key.buildToken())

            assertEquals(2, provider.fetches)
        }

    @Test
    fun `fromJson parses a JWK Set document`() =
        runTest {
            val provider =
                JwkSetProvider.fromJson {
                    """{"keys":[{"kid":"k1","kty":"RSA","alg":"RS256","n":"abc","e":"AQAB","use":"sig","x5t":"ignored"}]}"""
                }
            assertEquals(JwkKey(kid = "k1", kty = "RSA", alg = "RS256", n = "abc", e = "AQAB", use = "sig"), provider.getKeys()["k1"])
        }
}
