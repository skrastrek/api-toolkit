package io.skrastrek.api.toolkit.ktor.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.auth.HttpAuthHeader
import io.ktor.http.isSuccess
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.AuthenticationConfig
import io.ktor.server.auth.AuthenticationContext
import io.ktor.server.auth.AuthenticationFailedCause
import io.ktor.server.auth.AuthenticationProvider
import io.ktor.server.auth.parseAuthorizationHeader
import io.skrastrek.api.toolkit.auth.HmacAuthTokenValidator
import io.skrastrek.api.toolkit.auth.JwkSetProvider
import io.skrastrek.api.toolkit.auth.JwtClaims
import io.skrastrek.api.toolkit.auth.JwtValidator
import io.skrastrek.api.toolkit.auth.MissingToken
import io.skrastrek.api.toolkit.auth.TokenValidator
import io.skrastrek.api.toolkit.ktor.errors.respondError

/**
 * The provider names [hmacAuthToken] and [jwtBearer] register under unless given another, for routes to
 * refer to them by: `authenticate(HMAC_AUTH_TOKEN, JWT_BEARER) { ... }`. Pass a name explicitly only to
 * register a second provider of the same kind, e.g. for another issuer.
 */
object AuthProviderNames {
    const val HMAC_AUTH_TOKEN = "hmac-auth-token"
    const val JWT_BEARER = "jwt-bearer"
}

/**
 * Authenticates with a token that [extract] takes from the call and [validator] checks.
 *
 * - No token: the provider challenges with 401 and an `ErrorResponse` body (plus `WWW-Authenticate:
 *   [challengeScheme]` when given). As for any Ktor provider, `authenticate(optional = true)` lets the
 *   call through without a principal instead, and with several providers the next one is tried.
 * - A token [validator] rejects: its `Error.Unauthorized` is thrown and answered by `StatusPages` with
 *   `apiErrors` (from api-toolkit-ktor-errors) like any other error, so it is logged by `onError`. A bad
 *   token is never treated as no token, also with `optional = true`.
 * - A valid token: [toPrincipal] of the claims becomes the call's principal.
 *
 * ```
 * install(Authentication) {
 *     hmacAuthToken(validator = hmacValidator) { payload -> User(payload.userId) }
 *     jwtBearer(validator = jwtValidator) { claims -> User(claims.sub) }
 * }
 * routing {
 *     // A link token, if present, takes precedence; otherwise a bearer token is required.
 *     authenticate(HMAC_AUTH_TOKEN, JWT_BEARER) { get("/me") { call.respond(call.principal<User>()!!) } }
 * }
 * ```
 */
fun <C, P : Any> AuthenticationConfig.token(
    name: String? = null,
    validator: TokenValidator<C>,
    challengeScheme: String? = null,
    extract: ApplicationCall.() -> String?,
    toPrincipal: suspend ApplicationCall.(claims: C) -> P,
) = register(
    TokenAuthenticationProvider(TokenAuthenticationProvider.Config(name), challengeScheme) {
        extract()?.let { token -> toPrincipal(validator.validate(token)) }
    },
)

/**
 * [token] authentication with an `Authorization: Bearer <JWT>` header, validated by [validator]. Replaces
 * the http4k `authFilter`, `optionalAuthFilter` (with `authenticate(optional = true)`) and
 * `authOrPrincipalFilter` (by listing this provider after the one whose principal takes precedence).
 */
fun <P : Any> AuthenticationConfig.jwtBearer(
    name: String = AuthProviderNames.JWT_BEARER,
    validator: JwtValidator,
    toPrincipal: suspend ApplicationCall.(claims: JwtClaims) -> P,
) = token(name, validator, challengeScheme = "Bearer", extract = { bearerToken() }, toPrincipal = toPrincipal)

/** [token] authentication with an HMAC token in the [queryParameter] query parameter, as links carry it. */
fun <C, P : Any> AuthenticationConfig.hmacAuthToken(
    name: String = AuthProviderNames.HMAC_AUTH_TOKEN,
    validator: HmacAuthTokenValidator<C>,
    queryParameter: String = "authToken",
    toPrincipal: suspend ApplicationCall.(payload: C) -> P,
) = token(name, validator, extract = { request.queryParameters[queryParameter] }, toPrincipal = toPrincipal)

/** Fetches [issuer]'s signing keys from `<issuer>/.well-known/jwks.json` with [httpClient]. */
fun JwkSetProvider.Companion.fromIssuer(
    issuer: String,
    httpClient: HttpClient,
): JwkSetProvider =
    fromJson {
        val response = httpClient.get("$issuer/.well-known/jwks.json")
        check(response.status.isSuccess()) { "Fetching the JWK Set of $issuer failed with HTTP ${response.status.value}." }
        response.bodyAsText()
    }

/** The token of an `Authorization: Bearer` header; null when there is none or it cannot be parsed. */
internal fun ApplicationCall.bearerToken(): String? =
    runCatching { request.parseAuthorizationHeader() }
        .getOrNull()
        .let { it as? HttpAuthHeader.Single }
        ?.takeIf { it.authScheme.equals("Bearer", ignoreCase = true) }
        ?.blob

internal class TokenAuthenticationProvider(
    config: Config,
    private val challengeScheme: String?,
    private val authenticate: suspend ApplicationCall.() -> Any?,
) : AuthenticationProvider(config) {
    class Config(
        name: String?,
    ) : AuthenticationProvider.Config(name)

    private val challengeKey = Any()

    override suspend fun onAuthenticate(context: AuthenticationContext) {
        val principal = context.call.authenticate()
        if (principal != null) {
            context.principal(name, principal)
            return
        }
        context.challenge(challengeKey, AuthenticationFailedCause.NoCredentials) { challenge, call ->
            challengeScheme?.let { call.response.headers.append(HttpHeaders.WWWAuthenticate, it) }
            call.respondError(MissingToken())
            challenge.complete()
        }
    }
}
