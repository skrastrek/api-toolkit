package io.skrastrek.api.toolkit.ktor.openapi

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.openapi.ExampleObject
import io.ktor.openapi.GenericElement
import io.ktor.openapi.MediaType
import io.ktor.openapi.RequestBody
import io.ktor.openapi.Responses
import io.ktor.openapi.jsonSchema
import io.skrastrek.api.toolkit.ktor.errors.ErrorResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/** How examples are encoded by default: with defaults and without nulls, as an API typically sends its bodies. */
val exampleJson: Json =
    Json {
        encodeDefaults = true
        explicitNulls = false
    }

/**
 * Documents a required `application/json` body of [T], with [example] encoded by [json]. [name] names both the example
 * and the body's schema, so a class with two roles (create and update) can have a schema for each.
 */
inline fun <reified T : Any> RequestBody.Builder.json(
    example: T,
    name: String,
    json: Json = exampleJson,
) {
    required = true
    ContentType.Application.Json { jsonBody<T>(example, exampleName = name, schemaName = name, json = json) }
}

/** Documents a [status] response with an `application/json` body of [T], with [example]; [name] as for a request body. */
inline fun <reified T : Any> Responses.Builder.json(
    status: HttpStatusCode,
    example: T,
    name: String,
    description: String = status.description,
    json: Json = exampleJson,
) {
    status {
        this.description = description
        ContentType.Application.Json { jsonBody<T>(example, exampleName = name, schemaName = name, json = json) }
    }
}

/** Documents a [status] response without a body. */
fun Responses.Builder.empty(
    status: HttpStatusCode,
    description: String = status.description,
) {
    status { this.description = description }
}

/**
 * Documents the [statuses] as error responses: an [ErrorResponse] whose message is the status description, as
 * `apiErrors` responds. Its schema is the component `openApiDocument` names it.
 */
fun Responses.Builder.errors(vararg statuses: HttpStatusCode) {
    statuses.forEach { status ->
        status {
            description = status.description
            ContentType.Application.Json {
                jsonBody(ErrorResponse(status.description), exampleName = status.description, schemaName = null, json = exampleJson)
            }
        }
    }
}

@PublishedApi
internal inline fun <reified T : Any> MediaType.Builder.jsonBody(
    example: T,
    exampleName: String,
    schemaName: String?,
    json: Json,
) {
    schema = jsonSchema<T>().let { schema -> schemaName?.let(schema::named) ?: schema }
    example(exampleName, ExampleObject(value = GenericElement(json.encodeToJsonElement(serializer<T>(), example))))
}
