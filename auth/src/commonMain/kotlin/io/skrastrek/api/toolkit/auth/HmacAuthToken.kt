package io.skrastrek.api.toolkit.auth

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.SHA256
import io.skrastrek.api.toolkit.model.Error
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

internal class MalformedHmacToken(
    reason: String,
) : Error.Unauthorized("Malformed HMAC token: $reason.")

internal class InvalidHmacSignature : Error.Unauthorized("Invalid HMAC token signature.")

internal class HmacTokenExpired : Error.Unauthorized("HMAC token has expired.")

// The token is `base64url(envelope JSON).base64url(HMAC-SHA256 of the first part)`. Tokens are long
// lived, so this format and the JSON configuration must not change: HmacAuthTokenCompatibilityTest
// pins a token issued before this module existed.
@Serializable
internal data class HmacEnvelope(
    val payload: JsonElement,
    val exp: Long,
)

internal val hmacJson = Json { ignoreUnknownKeys = true }

internal class HmacSha256(
    secret: String,
) {
    private val key =
        CryptographyProvider.Default
            .get(HMAC)
            .keyDecoder(SHA256)
            .decodeFromByteArrayBlocking(HMAC.Key.Format.RAW, secret.encodeToByteArray())

    private val generator = key.signatureGenerator()

    fun sign(data: String): ByteArray = generator.generateSignatureBlocking(data.encodeToByteArray())
}

class HmacAuthTokenGenerator<P>(
    secret: String,
    private val serializer: KSerializer<P>,
    private val tokenExpiry: Duration = 30.days,
) {
    private val hmac = HmacSha256(secret)

    fun generateToken(
        payload: P,
        createdAt: Instant,
    ): String {
        val envelope =
            HmacEnvelope(
                payload = hmacJson.encodeToJsonElement(serializer, payload),
                exp = (createdAt + tokenExpiry).epochSeconds,
            )
        val envelopeEncoded =
            base64UrlEncoder.encode(hmacJson.encodeToString(HmacEnvelope.serializer(), envelope).encodeToByteArray())
        return "$envelopeEncoded.${base64UrlEncoder.encode(hmac.sign(envelopeEncoded))}"
    }
}

class HmacAuthTokenValidator<P>(
    secret: String,
    private val serializer: KSerializer<P>,
    private val clock: Clock = Clock.System,
) : TokenValidator<P> {
    private val hmac = HmacSha256(secret)

    override suspend fun validate(token: String): P {
        val dotIndex = token.lastIndexOf('.')
        if (dotIndex < 0) throw MalformedHmacToken("missing separator")
        val envelopeEncoded = token.substring(0, dotIndex)
        val signaturePart = token.substring(dotIndex + 1)

        val providedSig =
            runCatching { base64UrlDecoder.decode(signaturePart) }
                .getOrElse { throw MalformedHmacToken("invalid signature encoding") }
        // Not cryptography-kotlin's signatureVerifier(): its OpenSSL provider, the one on Linux native,
        // compares with contentEquals, which returns at the first differing byte.
        if (!hmac.sign(envelopeEncoded).constantTimeEquals(providedSig)) throw InvalidHmacSignature()

        val envelopeJson =
            runCatching { base64UrlDecoder.decode(envelopeEncoded).decodeToString(throwOnInvalidSequence = true) }
                .getOrElse { throw MalformedHmacToken("invalid envelope encoding") }
        val envelope =
            runCatching { hmacJson.decodeFromString(HmacEnvelope.serializer(), envelopeJson) }
                .getOrElse { throw MalformedHmacToken("invalid JSON envelope") }

        if (envelope.exp < clock.now().epochSeconds) throw HmacTokenExpired()

        return runCatching { hmacJson.decodeFromJsonElement(serializer, envelope.payload) }
            .getOrElse { throw MalformedHmacToken("invalid payload") }
    }
}
