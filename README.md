# api-toolkit

[![CI](https://github.com/skrastrek/api-toolkit/actions/workflows/push-to-main.yml/badge.svg)](https://github.com/skrastrek/api-toolkit/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.skrastrek/api-toolkit-model)](https://central.sonatype.com/search?q=g:io.skrastrek)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)

Kotlin Multiplatform utilities for API development with Ktor — error handling, HTTP caching, JWT/HMAC authentication and OpenAPI documentation.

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
| `api-toolkit-ktor-openapi` | A stable OpenAPI document from the routes' `describe { }`: `openApiDocument`, `ApiSchemaInference`, `json`/`empty`/`errors` bodies, `oAuthAuthorizationCodeSecurityScheme` |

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

## OpenAPI

`api-toolkit-ktor-openapi` builds on Ktor's `ktor-server-routing-openapi`, so routes document themselves with
`describe { }`, and keeps the document stable for the clients generated from it:

```kotlin
fun Application.module() {
    openApiDocument(
        info = OpenApiInfo(title = "Event API", version = "1.0.0"),
        servers = listOf(Server(url = "https://api.example.com/event/v1")),
        securitySchemes = mapOf(JWT_BEARER to oAuthAuthorizationCodeSecurityScheme(authorizeUrl, tokenUrl)),
        // A class with its own component name; any other is named by schemaName of its simple name (default: as is).
        schemas = listOf(ApiSchema("CreateEvent", CreateEventRequest.serializer())),
        schemaName = { it.removeSuffix("Response") },
    )
    routing {
        authenticate(HMAC_AUTH_TOKEN, JWT_BEARER) {
            post("/events") { /* ... */ }.describe {
                operationId = "createEvent"
                requestBody { json(exampleCreateEvent, name = "CreateEvent") }
                responses {
                    json(HttpStatusCode.Created, exampleEvent, name = "Event")
                    errors(HttpStatusCode.BadRequest, HttpStatusCode.Unauthorized)
                }
            }
        }
    }
}
```

- **`ApiSchemaInference`:** infers schemas from kotlinx.serialization descriptors.
  - Every class, sealed type and enum is a named component.
  - Sealed types are `oneOf` with a discriminator mapping.
  - Nullable properties are optional, not typed as `null`.
  - The `io.ktor.openapi.JsonSchema` constraint annotations apply (they replace the former `api-toolkit-openapi-annotations`).
- **`json(example, name)`:** documents a body with its example, encoded as the API sends it. `name` names both the example and the schema, so one class can be documented as, say, `CreateThing` and `UpdateThing`.
- **`errors(...)`:** documents `ErrorResponse` bodies, as `apiErrors` sends them.
- **The served document:**
  - Paths and schemas are sorted.
  - Query parameters come before path parameters.
  - Security requirements name only declared schemes, so an HMAC link token is left out.
  - A route with `authenticate(..., optional = true)` is documented as `security: []`.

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
    implementation("io.skrastrek:api-toolkit-ktor-openapi:<version>")
}
```

## Cryptography

`api-toolkit-model` and `api-toolkit-ktor-caching` (ETags) and `api-toolkit-auth` (JWT and HMAC) need no cryptography
provider. Digests and HMAC come from [Okio](https://square.github.io/okio/): the JDK's on the JVM, Kotlin on
Kotlin/Native. RS256 JWT signatures are verified in Kotlin over [bignum](https://github.com/ionspin/kotlin-multiplatform-bignum).
Nothing native is linked, so a Kotlin/Native binary gets no libcrypto from api-toolkit that could clash with one it
already has, such as the AWS-LC the AWS SDK for Kotlin links.

## License

Apache-2.0 — see [LICENSE](LICENSE).
