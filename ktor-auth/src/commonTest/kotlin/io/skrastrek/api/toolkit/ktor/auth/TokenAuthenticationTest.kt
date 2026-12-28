package io.skrastrek.api.toolkit.ktor.auth

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.RSA
import dev.whyoleg.cryptography.algorithms.SHA256
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.skrastrek.api.toolkit.auth.HmacAuthTokenGenerator
import io.skrastrek.api.toolkit.auth.HmacAuthTokenValidator
import io.skrastrek.api.toolkit.auth.JwkSetProvider
import io.skrastrek.api.toolkit.auth.JwtValidator
import io.skrastrek.api.toolkit.ktor.auth.AuthProviderNames.HMAC_AUTH_TOKEN
import io.skrastrek.api.toolkit.ktor.auth.AuthProviderNames.JWT_BEARER
import io.skrastrek.api.toolkit.ktor.errors.apiErrors
import io.skrastrek.api.toolkit.model.Error
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Clock

private const val ISSUER = "https://issuer.test"
private const val CLIENT_ID = "test-client"
private const val KID = "key-1"
private const val SECRET = "link-secret"

private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

private data class User(
    val id: String,
    val via: String,
)

@Serializable
private data class LinkPayload(
    val userId: String,
)

/** An issuer: signs access tokens and serves its JWK Set to the mock HTTP client. */
private class Issuer private constructor(
    private val keyPair: RSA.PKCS1.KeyPair,
    private val jwksJson: String,
) {
    var jwksStatus = HttpStatusCode.OK
    var jwksFetches = 0

    val httpClient =
        HttpClient(
            MockEngine { request ->
                check(request.url.toString() == "$ISSUER/.well-known/jwks.json") { "unexpected ${request.url}" }
                jwksFetches++
                respond(jwksJson, jwksStatus, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        )

    suspend fun accessToken(sub: String): String {
        val exp = Clock.System.now().epochSeconds + 3600
        val h = base64Url.encode("""{"alg":"RS256","kid":"$KID"}""".encodeToByteArray())
        val p =
            base64Url.encode(
                """{"iss":"$ISSUER","sub":"$sub","client_id":"$CLIENT_ID","exp":$exp,"token_use":"access","scope":"openid"}"""
                    .encodeToByteArray(),
            )
        val sig = keyPair.privateKey.signatureGenerator().generateSignature("$h.$p".encodeToByteArray())
        return "$h.$p.${base64Url.encode(sig)}"
    }

    companion object {
        suspend fun create(): Issuer {
            val keyPair =
                CryptographyProvider.Default
                    .get(RSA.PKCS1)
                    .keyPairGenerator(digest = SHA256)
                    .generateKey()
            val jwk = Json.decodeFromString<JsonObject>(keyPair.publicKey.encodeToByteArray(RSA.PublicKey.Format.JWK).decodeToString())
            val n = jwk.getValue("n").jsonPrimitive.content
            val e = jwk.getValue("e").jsonPrimitive.content
            return Issuer(keyPair, """{"keys":[{"kid":"$KID","kty":"RSA","alg":"RS256","use":"sig","n":"$n","e":"$e"}]}""")
        }
    }
}

class TokenAuthenticationTest {
    private class Result(
        val response: HttpResponse,
        val body: String,
        val reported: Error?,
    )

    private val links = HmacAuthTokenGenerator(SECRET, LinkPayload.serializer())

    private fun linkToken(userId: String) = links.generateToken(LinkPayload(userId), Clock.System.now())

    /** GET [path] against an app with the HMAC link token and JWT bearer providers, registered under their default names. */
    private fun call(
        issuer: Issuer,
        path: String,
        bearer: String? = null,
        authorization: String? = bearer?.let { "Bearer $it" },
    ): Result {
        var reported: Error? = null
        lateinit var response: HttpResponse
        lateinit var body: String
        testApplication {
            configure(issuer) { reported = it }
            response = client.get(path) { authorization?.let { header(HttpHeaders.Authorization, it) } }
            body = response.bodyAsText()
        }
        return Result(response, body, reported)
    }

    private fun ApplicationTestBuilder.configure(
        issuer: Issuer,
        onError: (Error) -> Unit,
    ) {
        install(StatusPages) { apiErrors { _, error -> onError(error) } }
        install(io.ktor.server.auth.Authentication) {
            hmacAuthToken(validator = HmacAuthTokenValidator(SECRET, LinkPayload.serializer())) { User(it.userId, via = "link") }
            jwtBearer(
                validator =
                    JwtValidator(ISSUER, setOf(CLIENT_ID), JwkSetProvider.fromIssuer(ISSUER, issuer.httpClient)),
            ) { User(it.sub, via = "jwt") }
        }
        routing {
            val whoAmI: suspend io.ktor.server.routing.RoutingContext.() -> Unit = {
                val user = call.principal<User>()
                call.respondText(user?.let { "${it.id} via ${it.via}" } ?: "anonymous")
            }
            authenticate(JWT_BEARER) { get("/jwt", whoAmI) }
            authenticate(JWT_BEARER, optional = true) { get("/optional", whoAmI) }
            authenticate(HMAC_AUTH_TOKEN, JWT_BEARER) { get("/link-or-jwt", whoAmI) }
        }
    }

    // --- JWT bearer ---

    @Test
    fun `valid bearer token authenticates with keys fetched from the issuer`() =
        runTest {
            val issuer = Issuer.create()
            val result = call(issuer, "/jwt", bearer = issuer.accessToken("alice"))
            assertEquals(HttpStatusCode.OK, result.response.status)
            assertEquals("alice via jwt", result.body)
            assertEquals(1, issuer.jwksFetches)
        }

    @Test
    fun `missing bearer token is challenged with 401 JSON and WWW-Authenticate`() =
        runTest {
            val result = call(Issuer.create(), "/jwt")
            assertEquals(HttpStatusCode.Unauthorized, result.response.status)
            assertEquals("""{"message":"Unauthorized"}""", result.body)
            assertEquals("Bearer", result.response.headers[HttpHeaders.WWWAuthenticate])
        }

    @Test
    fun `non-bearer Authorization header counts as no token`() =
        runTest {
            val result = call(Issuer.create(), "/jwt", authorization = "Basic YWxpY2U6c2VjcmV0")
            assertEquals(HttpStatusCode.Unauthorized, result.response.status)
            assertNull(result.reported)
        }

    @Test
    fun `invalid bearer token is answered as an Unauthorized error and reported`() =
        runTest {
            val issuer = Issuer.create()
            val forged = Issuer.create().accessToken("mallory")
            val result = call(issuer, "/jwt", bearer = forged)
            assertEquals(HttpStatusCode.Unauthorized, result.response.status)
            assertEquals("""{"message":"Unauthorized"}""", result.body)
            assertIs<Error.Unauthorized>(result.reported)
        }

    @Test
    fun `issuer failing to serve its keys is a 500 and not a 401`() =
        runTest {
            val issuer = Issuer.create().apply { jwksStatus = HttpStatusCode.ServiceUnavailable }
            val result = call(issuer, "/jwt", bearer = issuer.accessToken("alice"))
            assertEquals(HttpStatusCode.InternalServerError, result.response.status)
            assertIs<Error.Unexpected>(result.reported)
        }

    // --- Optional ---

    @Test
    fun `optional authentication lets a call without a token through anonymously`() =
        runTest {
            val result = call(Issuer.create(), "/optional")
            assertEquals(HttpStatusCode.OK, result.response.status)
            assertEquals("anonymous", result.body)
        }

    @Test
    fun `optional authentication still rejects an invalid token`() =
        runTest {
            val result = call(Issuer.create(), "/optional", bearer = "not.a.jwt")
            assertEquals(HttpStatusCode.Unauthorized, result.response.status)
            assertIs<Error.Unauthorized>(result.reported)
        }

    // --- HMAC link token, then JWT ---

    @Test
    fun `link token in the query authenticates without a bearer token`() =
        runTest {
            val result = call(Issuer.create(), "/link-or-jwt?authToken=${linkToken("bob")}")
            assertEquals(HttpStatusCode.OK, result.response.status)
            assertEquals("bob via link", result.body)
        }

    @Test
    fun `without a link token the bearer token is used`() =
        runTest {
            val issuer = Issuer.create()
            val result = call(issuer, "/link-or-jwt", bearer = issuer.accessToken("alice"))
            assertEquals(HttpStatusCode.OK, result.response.status)
            assertEquals("alice via jwt", result.body)
        }

    @Test
    fun `invalid link token is rejected even with a valid bearer token`() =
        runTest {
            val issuer = Issuer.create()
            val result = call(issuer, "/link-or-jwt?authToken=forged.token", bearer = issuer.accessToken("alice"))
            assertEquals(HttpStatusCode.Unauthorized, result.response.status)
            assertIs<Error.Unauthorized>(result.reported)
        }

    @Test
    fun `neither token is challenged with 401`() =
        runTest {
            val result = call(Issuer.create(), "/link-or-jwt")
            assertEquals(HttpStatusCode.Unauthorized, result.response.status)
            assertEquals("""{"message":"Unauthorized"}""", result.body)
        }
}
