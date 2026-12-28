# api-toolkit

[![CI](https://github.com/skrastrek/api-toolkit/actions/workflows/push-to-main.yml/badge.svg)](https://github.com/skrastrek/api-toolkit/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.skrastrek/api-toolkit-model)](https://central.sonatype.com/search?q=g:io.skrastrek)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)

Kotlin Multiplatform utilities for API development with Ktor — error handling, HTTP caching and JWT/HMAC authentication.

Every module targets the JVM and Kotlin/Native `linuxX64` and `linuxArm64` (the `provided.al2023` Lambda runtime).
To serve a Ktor application from AWS Lambda, see [aws-lambda-kotlin](https://github.com/skrastrek/aws-lambda-kotlin)'s `ktor` module.

## Modules

| Module | Description |
|---|---|
| `api-toolkit-model` | Core interfaces: `Error`, `Versionable`, `Modifiable` |
| `api-toolkit-auth` | Framework-independent `JwtValidator` (RS256, JWKS with key rotation), `HmacAuthTokenGenerator/Validator`, `TokenValidator` |
| `api-toolkit-ktor-errors` | `StatusPages` integration: `apiErrors`, `respondError`, `toError()`, `ErrorResponse` |
| `api-toolkit-ktor-caching` | Conditional responses from `Versionable`/`Modifiable`: `respondIfNoneMatch`, `respondIfModifiedSince`, `respondConditionally` |
| `api-toolkit-ktor-auth` | Ktor authentication providers: `jwtBearer`, `hmacAuthToken`, `token`; `JwkSetProvider.fromIssuer` |

## Usage

```kotlin
val jwtValidator = JwtValidator(issuer, allowedClientIds = setOf(clientId), JwkSetProvider.fromIssuer(issuer, httpClient))
val linkValidator = HmacAuthTokenValidator(linkSecret, LinkPayload.serializer())

fun Application.module() {
    install(StatusPages) {
        apiErrors { call, error -> if (error is Error.Unexpected) log.error("${call.request.uri} failed", error) }
    }
    install(Authentication) {
        hmacAuthToken("link", linkValidator) { payload -> User(payload.userId) }
        jwtBearer("jwt", jwtValidator) { claims -> User(claims.sub) }
    }
    routing {
        authenticate("link", "jwt") {
            get("/events/{id}") {
                val event = events.find(call.parameters.getOrFail("id")) ?: throw EventNotFound()
                call.respondIfNoneMatch(event) { call.respond(event.toResponse()) }
            }
        }
    }
}
```

For OpenAPI documentation, use Ktor's `ktor-server-routing-openapi`: it derives JSON schemas from kotlinx.serialization
descriptors, including sealed `oneOf` types, and its `io.ktor.openapi.JsonSchema` annotations replace the former
`api-toolkit-openapi-annotations`.

## Installation

Replace `<version>` with the latest release.

**Gradle (Kotlin DSL)**

```kotlin
dependencies {
    implementation("io.skrastrek:api-toolkit-model:<version>")
    implementation("io.skrastrek:api-toolkit-auth:<version>")
    implementation("io.skrastrek:api-toolkit-ktor-errors:<version>")
    implementation("io.skrastrek:api-toolkit-ktor-caching:<version>")
    implementation("io.skrastrek:api-toolkit-ktor-auth:<version>")
}
```

## License

Apache-2.0 — see [LICENSE](LICENSE).
