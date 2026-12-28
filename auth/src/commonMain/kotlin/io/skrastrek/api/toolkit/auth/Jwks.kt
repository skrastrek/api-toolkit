package io.skrastrek.api.toolkit.auth

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

@Serializable
data class JwkKey(
    val kid: String? = null,
    val kty: String,
    val alg: String? = null,
    val n: String,
    val e: String,
    val use: String? = null,
)

@Serializable
internal data class JwkSet(
    val keys: List<JwkKey>,
)

private val jwksJson = Json { ignoreUnknownKeys = true }

/** Supplies the issuer's JWK Set. Called again when a token names a key it lacks. */
fun interface JwkSetProvider {
    suspend fun getKeys(): List<JwkKey>

    companion object {
        /**
         * A provider that parses the JWK Set document [fetch] returns, typically the body of a GET to
         * `<issuer>/.well-known/jwks.json` made with the caller's HTTP client.
         */
        fun fromJson(fetch: suspend () -> String): JwkSetProvider =
            JwkSetProvider { jwksJson.decodeFromString(JwkSet.serializer(), fetch()).keys }
    }
}

/**
 * The issuer's RSA keys, imported once per fetch rather than on every token.
 *
 * A token whose `kid` is not among them causes a refetch, so keys the issuer rotates in are picked up
 * without a restart. Refetches are at most one per [minRefreshInterval]: a stream of tokens with
 * made-up key ids cannot turn into a stream of requests to the issuer. The first fetch is not limited,
 * so a failure at cold start is retried on the next token instead of rejecting tokens for a while.
 */
internal class SigningKeys(
    private val provider: JwkSetProvider,
    private val clock: Clock,
    private val minRefreshInterval: Duration,
) {
    private class Snapshot(
        val keys: Map<String, RsaPublicKey>,
        val attemptedAt: Instant,
    )

    private val mutex = Mutex()

    @Volatile
    private var snapshot: Snapshot? = null

    suspend fun find(kid: String): RsaPublicKey? {
        snapshot?.keys?.get(kid)?.let { return it }
        return mutex.withLock {
            val current = snapshot
            when {
                // Another caller may have refreshed while this one waited for the lock.
                current != null && kid in current.keys -> current.keys[kid]

                current != null && clock.now() - current.attemptedAt < minRefreshInterval -> null

                else -> refresh(current).keys[kid]
            }
        }
    }

    private suspend fun refresh(current: Snapshot?): Snapshot {
        val attemptedAt = clock.now()
        val jwks =
            try {
                provider.getKeys()
            } catch (e: Throwable) {
                // Keep the known keys, but count the attempt so a failing issuer is not retried per token.
                if (current != null) snapshot = Snapshot(current.keys, attemptedAt)
                throw e
            }
        return Snapshot(jwks.importRsaKeys(), attemptedAt).also { snapshot = it }
    }
}

// Keys this validator cannot use are left out: a token signed with one then fails as an unknown key.
// Tokens must name their key, so a key without a `kid` could never be selected.
private fun List<JwkKey>.importRsaKeys(): Map<String, RsaPublicKey> =
    buildMap {
        for (jwk in this@importRsaKeys) {
            val kid = jwk.kid ?: continue
            if (jwk.kty != "RSA") continue
            if (jwk.use != null && jwk.use != "sig") continue
            if (jwk.alg != null && jwk.alg != "RS256") continue
            runCatching { RsaPublicKey.fromJwk(jwk.n, jwk.e) }.onSuccess { put(kid, it) }
        }
    }
