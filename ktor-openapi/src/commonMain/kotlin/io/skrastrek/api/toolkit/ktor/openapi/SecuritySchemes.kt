package io.skrastrek.api.toolkit.ktor.openapi

import io.ktor.openapi.GenericElement
import io.ktor.openapi.OAuth2SecurityScheme
import io.ktor.openapi.OAuthFlow
import io.ktor.openapi.OAuthFlows
import io.ktor.openapi.SecurityScheme

/**
 * OAuth 2.0's authorization code flow against the given endpoints, with the [scopes] and their descriptions. With
 * [pkce], the flow is marked `x-usePkce`, which Swagger UI and generated clients honour.
 */
fun oAuthAuthorizationCodeSecurityScheme(
    authorizationUrl: String,
    tokenUrl: String,
    scopes: Map<String, String> = emptyMap(),
    pkce: Boolean = true,
): SecurityScheme =
    OAuth2SecurityScheme(
        flows =
            OAuthFlows(
                authorizationCode =
                    OAuthFlow(
                        authorizationUrl = authorizationUrl,
                        tokenUrl = tokenUrl,
                        scopes = scopes,
                        extensions = if (pkce) mapOf("x-usePkce" to GenericElement("true")) else null,
                    ),
            ),
    )
