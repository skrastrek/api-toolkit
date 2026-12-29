package io.skrastrek.api.toolkit.ktor.openapi

import io.ktor.http.ContentType
import io.ktor.openapi.OpenApiDoc
import io.ktor.openapi.OpenApiInfo
import io.ktor.openapi.Operation
import io.ktor.openapi.ParameterType
import io.ktor.openapi.PathItem
import io.ktor.openapi.ReferenceOr
import io.ktor.openapi.SecurityScheme
import io.ktor.openapi.Server
import io.ktor.openapi.Tag
import io.ktor.server.application.Application
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.OpenApiDocSource
import io.ktor.server.routing.openapi.hide
import io.ktor.server.routing.openapi.registerSecurityScheme
import io.ktor.server.routing.routing
import io.ktor.server.routing.routingRoot
import io.skrastrek.api.toolkit.ktor.errors.ErrorResponse
import kotlinx.serialization.json.Json

/**
 * Serves the OpenAPI document of the application's routes at [path], in JSON, generated once on first request.
 *
 * Schemas are inferred by an [ApiSchemaInference] of [schemas], naming any other class by [schemaName] of its simple
 * name, e.g. `{ it.removeSuffix("Request") }`; [ErrorResponse], as [errors] documents it, is the
 * component [errorSchemaName]. The [securitySchemes] are registered with the application, so a route in
 * `authenticate(name) { }` is documented with the requirement of the scheme named like the provider, and its scopes.
 *
 * The document is stable however routes are declared, so the clients generated from it keep their shape:
 * - Paths and component schemas are sorted by name. Component schemas lose the titles that named them: a title only
 *   tells Ktor which component an inferred schema is, and generators would turn it into a doc comment.
 * - An operation's query parameters come before its path parameters, as generators order a client function's
 *   arguments by them.
 * - Security requirements name only declared schemes: an `authenticate` provider without one, such as an HMAC link
 *   token, is not documented. A route whose authentication is optional (`authenticate(..., optional = true)`) has none
 *   (`security: []`), so clients call it as a public route.
 */
fun Application.openApiDocument(
    info: OpenApiInfo,
    servers: List<Server> = emptyList(),
    tags: List<Tag> = emptyList(),
    securitySchemes: Map<String, SecurityScheme> = emptyMap(),
    schemas: List<ApiSchema> = emptyList(),
    schemaName: (simpleName: String) -> String = { it },
    errorSchemaName: String = "Error",
    path: String = "/openapi.json",
) {
    securitySchemes.forEach { (name, scheme) -> registerSecurityScheme(name, scheme) }
    val source =
        OpenApiDocSource.Routing(
            schemaInference =
                ApiSchemaInference(
                    schemas = schemas + ApiSchema(errorSchemaName, ErrorResponse.serializer()),
                    schemaName = schemaName,
                ),
            serializeModel = { document -> documentJson.encodeToString(document.normalized()) },
            routes = { routingRoot.descendants() },
        )
    val defaults = OpenApiDoc(info = info, servers = servers, tags = tags)
    val document by lazy { source.read(this, defaults).content }
    routing {
        get(path) { call.respondText(document, ContentType.Application.Json) }.hide()
    }
}

private val documentJson = Json { explicitNulls = false }

internal fun OpenApiDoc.normalized(): OpenApiDoc {
    val declaredSchemes = components?.securitySchemes?.keys.orEmpty()
    return copy(
        paths =
            paths
                .toList()
                .sortedBy { (path, _) -> path }
                .associate { (path, item) ->
                    path to
                        (
                            (item as? ReferenceOr.Value)?.let {
                                ReferenceOr.Value(it.value.mapOperations { operation -> operation.normalized(declaredSchemes) })
                            } ?: item
                        )
                },
        components =
            components?.copy(
                schemas =
                    components?.schemas?.entries?.sortedBy { it.key }?.associate { (name, schema) ->
                        name to schema.copy(title = null)
                    },
            ),
    )
}

private fun PathItem.mapOperations(transform: (Operation) -> Operation): PathItem =
    copy(
        get = get?.let(transform),
        put = put?.let(transform),
        post = post?.let(transform),
        delete = delete?.let(transform),
        options = options?.let(transform),
        head = head?.let(transform),
        patch = patch?.let(transform),
        trace = trace?.let(transform),
    )

private fun Operation.normalized(declaredSchemes: Set<String>): Operation =
    copy(
        // Stable, so query and path parameters each keep their order.
        parameters = parameters?.sortedBy { (it as? ReferenceOr.Value)?.value?.`in` != ParameterType.query },
        security =
            security?.let { requirements ->
                if (requirements.any { it.isEmpty() }) {
                    emptyList()
                } else {
                    requirements.map { requirement -> requirement.filterKeys { it in declaredSchemes } }.filter { it.isNotEmpty() }
                }
            },
    )
