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
| `api-toolkit-ktor-caching` | Conditional responses from `Versionable`/`Modifiable`: `respondIfNoneMatch`, `respondIfModifiedSince`, `respondConditionally`; ETags from response bodies for `ConditionalHeaders`: `bodyEntityTags` |
| `api-toolkit-ktor-auth` | Ktor authentication providers: `jwtBearer`, `hmacAuthToken`, `token`; `JwkSetProvider.fromIssuer` |

## Usage

```kotlin
val jwtValidator = JwtValidator(issuer, allowedClientIds = setOf(clientId), JwkSetProvider.fromIssuer(issuer, httpClient))
val linkValidator = HmacAuthTokenValidator(linkSecret, LinkPayload.serializer())

fun Application.module() {
    install(StatusPages) {
        apiErrors { call, error -> if (error is Error.Unexpected) log.error("${call.request.uri} failed", error) }
    }
    // Every GET 200 without an ETag of its own gets one from its body, and 304 when the client's copy is current.
    install(ConditionalHeaders) { bodyEntityTags() }
    install(Authentication) {
        hmacAuthToken(validator = linkValidator) { payload -> User(payload.userId) }
        jwtBearer(validator = jwtValidator) { claims -> User(claims.sub) }
    }
    routing {
        // A link token, if present, takes precedence; otherwise a bearer token is required.
        authenticate(HMAC_AUTH_TOKEN, JWT_BEARER) {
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

## Cryptography provider

`api-toolkit-model` (ETags) and `api-toolkit-auth` (JWT and HMAC) use [cryptography-kotlin](https://github.com/whyoleg/cryptography-kotlin)
through its API only. The application, e.g. the Lambda function, adds the provider that implements it; without one,
the first ETag or token fails with `No providers registered`.

| Provider | Platforms | Notes |
|---|---|---|
| `cryptography-provider-optimal` | JVM, Linux native | The JDK provider on the JVM, `openssl3-prebuilt` on native |
| `cryptography-provider-jdk` | JVM | The JDK's own cryptography |
| `cryptography-provider-openssl3-prebuilt` | Linux native | OpenSSL 3 linked statically: larger binaries, but no system library needed and cross-compiles from any host |
| `cryptography-provider-openssl3-shared` | Linux native | The system's `libcrypto.so.3`, which `provided.al2023` ships and AWS patches: smaller binaries, but linking needs `libcrypto` for the target architecture, so build in a matching Amazon Linux environment |

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("dev.whyoleg.cryptography:cryptography-provider-optimal:<version>")
        }
    }
}
```

## License

Apache-2.0 — see [LICENSE](LICENSE).
