package io.skrastrek.api.toolkit.auth

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.RSA
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

internal const val ISSUER = "https://auth.example.com"
internal const val CLIENT_ID = "test-client"
internal const val KID = "test-key-1"

/** An RSA signing key as an issuer holds it: the private half signs, [jwk] is what it publishes. */
internal class TestSigningKey private constructor(
    private val keyPair: RSA.PKCS1.KeyPair,
    val jwk: JwkKey,
) {
    suspend fun sign(
        headerJson: String,
        payloadJson: String,
    ): String {
        val h = base64UrlEncoder.encode(headerJson.encodeToByteArray())
        val p = base64UrlEncoder.encode(payloadJson.encodeToByteArray())
        val sig = keyPair.privateKey.signatureGenerator().generateSignature("$h.$p".encodeToByteArray())
        return "$h.$p.${base64UrlEncoder.encode(sig)}"
    }

    companion object {
        suspend fun generate(kid: String = KID): TestSigningKey {
            val keyPair =
                CryptographyProvider.Default
                    .get(RSA.PKCS1)
                    .keyPairGenerator(digest = SHA256)
                    .generateKey()
            val publicJwk =
                Json.decodeFromString<JsonObject>(keyPair.publicKey.encodeToByteArray(RSA.PublicKey.Format.JWK).decodeToString())
            val jwk =
                JwkKey(
                    kid = kid,
                    kty = "RSA",
                    n = publicJwk.getValue("n").jsonPrimitive.content,
                    e = publicJwk.getValue("e").jsonPrimitive.content,
                )
            return TestSigningKey(keyPair, jwk)
        }
    }
}

internal class TestClock(
    var now: Instant = Clock.System.now(),
) : Clock {
    override fun now(): Instant = now

    fun advance(by: Duration) {
        now += by
    }
}

internal fun nowEpochSeconds() = Clock.System.now().epochSeconds

internal fun futureExp() = nowEpochSeconds() + 3600

internal fun buildPayloadJson(
    iss: String = ISSUER,
    sub: String = "user-abc",
    clientId: String = CLIENT_ID,
    exp: Long = futureExp(),
    tokenUse: String = "access",
    scope: String = "openid",
    email: String? = null,
    givenName: String? = null,
    groups: List<String> = emptyList(),
): String =
    buildString {
        append("""{"iss":"$iss","sub":"$sub","client_id":"$clientId","exp":$exp,"token_use":"$tokenUse","scope":"$scope"""")
        if (email != null) append(""","email":"$email"""")
        if (givenName != null) append(""","given_name":"$givenName"""")
        if (groups.isNotEmpty()) append(""","cognito:groups":${groups.joinToString(",", "[", "]") { "\"$it\"" }}""")
        append("}")
    }

internal suspend fun TestSigningKey.buildToken(
    kid: String? = jwk.kid,
    alg: String = "RS256",
    payloadJson: String = buildPayloadJson(),
): String = sign(if (kid == null) """{"alg":"$alg"}""" else """{"alg":"$alg","kid":"$kid"}""", payloadJson)
