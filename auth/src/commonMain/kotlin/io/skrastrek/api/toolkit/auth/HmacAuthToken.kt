package io.skrastrek.api.toolkit.auth

import io.skrastrek.api.toolkit.model.Error
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.kotlincrypto.macs.hmac.sha2.HmacSHA256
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
    private val key = secret.encodeToByteArray()

    // A Mac keeps state between calls, so each signature gets its own.
    fun sign(data: String): ByteArray = HmacSHA256(key).doFinal(data.encodeToByteArray())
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
        // Compared in constant time, so the check leaks no matching prefix of the signature.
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
