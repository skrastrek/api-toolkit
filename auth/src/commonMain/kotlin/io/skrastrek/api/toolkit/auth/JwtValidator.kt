package io.skrastrek.api.toolkit.auth

import io.skrastrek.api.toolkit.model.Error
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal class MalformedJwt(
    reason: String,
) : Error.Unauthorized("Malformed JWT: $reason.")

internal class UnsupportedAlgorithm(
    alg: String?,
) : Error.Unauthorized("Unsupported JWT algorithm: $alg.")

internal class UnknownSigningKey : Error.Unauthorized("Unknown JWT signing key.")

internal class InvalidSignature : Error.Unauthorized("Invalid JWT signature.")

internal class InvalidIssuer : Error.Unauthorized("Invalid JWT issuer.")

internal class TokenExpired : Error.Unauthorized("JWT has expired.")

internal class UnauthorizedClient : Error.Unauthorized("JWT client_id is not allowed.")

/**
 * Validated JWT claims. Standard claims are extracted directly; [raw] exposes all
 * remaining claims for project-specific extraction (e.g. Cognito groups, custom attributes).
 */
data class JwtClaims(
    val sub: String,
    val clientId: String,
    val scope: List<String>,
    val raw: JsonObject,
) {
    fun isClientCredentials() = sub == clientId
}

private val json = Json { ignoreUnknownKeys = true }

private val CLOCK_SKEW = 30.seconds

/**
 * Validates RS256-signed access tokens (as issued by Amazon Cognito) against [issuer]'s signing keys.
 *
 * @param jwkSetProvider where the signing keys come from, e.g.
 *   `JwkSetProvider.fromJson { httpClient.get("$issuer/.well-known/jwks.json").bodyAsText() }`.
 * @param minKeyRefreshInterval the least time between refetches of the keys when a token names an
 *   unknown key; see [SigningKeys].
 */
class JwtValidator(
    private val issuer: String,
    private val allowedClientIds: Set<String>,
    jwkSetProvider: JwkSetProvider,
    private val clock: Clock = Clock.System,
    minKeyRefreshInterval: Duration = 1.minutes,
) : TokenValidator<JwtClaims> {
    private val signingKeys = SigningKeys(jwkSetProvider, clock, minKeyRefreshInterval)

    override suspend fun validate(token: String): JwtClaims {
        val parts = token.split(".")
        if (parts.size != 3) throw MalformedJwt("expected 3 parts, got ${parts.size}")
        val (headerPart, payloadPart, signaturePart) = parts

        val header =
            runCatching { decodeJsonPart(headerPart) }
                .getOrElse { throw MalformedJwt("invalid header") }
        val alg = header.string("alg")
        if (alg != "RS256") throw UnsupportedAlgorithm(alg)
        val kid = header.string("kid") ?: throw MalformedJwt("missing kid")
        val publicKey = signingKeys.find(kid) ?: throw UnknownSigningKey()

        val signatureValid =
            runCatching {
                publicKey.verifyRs256("$headerPart.$payloadPart".encodeToByteArray(), base64UrlDecoder.decode(signaturePart))
            }.getOrElse { throw InvalidSignature() }
        if (!signatureValid) throw InvalidSignature()

        val claims =
            runCatching { decodeJsonPart(payloadPart) }
                .getOrElse { throw MalformedJwt("Invalid JWT payload") }
                .also { it.validateClaims() }

        return claims.toJwtClaims()
    }

    private fun decodeJsonPart(part: String): JsonObject =
        json.decodeFromString<JsonObject>(base64UrlDecoder.decode(part).decodeToString(throwOnInvalidSequence = true))

    private fun JsonObject.validateClaims() {
        val iss = string("iss")
        val tokenUse = string("token_use")
        val clientId = string("client_id")
        val exp = (this["exp"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

        if (iss != issuer) throw InvalidIssuer()
        if (tokenUse != "access") throw MalformedJwt("unexpected token_use: $tokenUse")
        if (clientId == null || clientId !in allowedClientIds) throw UnauthorizedClient()
        if (exp == null || exp + CLOCK_SKEW.inWholeSeconds < clock.now().epochSeconds) throw TokenExpired()
    }

    private fun JsonObject.toJwtClaims(): JwtClaims {
        val sub = string("sub") ?: throw MalformedJwt("Missing sub claim")
        val clientId = string("client_id") ?: throw UnauthorizedClient()
        val scope =
            string("scope")
                ?.split(" ")
                .orEmpty()
        return JwtClaims(
            sub = sub,
            clientId = clientId,
            scope = scope,
            raw = this,
        )
    }

    /** Lets consumers add factories, such as `fun JwtValidator.Companion.fromEnvironment()`. */
    companion object
}

// The value of a string member; null when it is absent, JSON null, or not a string. Reading members
// with `jsonPrimitive` instead would throw on an object or array, outside the checks that answer 401.
private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
