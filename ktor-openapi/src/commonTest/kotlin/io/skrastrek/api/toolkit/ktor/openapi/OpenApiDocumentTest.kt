package io.skrastrek.api.toolkit.ktor.openapi

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.openapi.OpenApiInfo
import io.ktor.openapi.jsonSchema
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class OpenApiDocumentTest {
    @Serializable
    data class Thing(
        val name: String,
        val note: String? = null,
    )

    private fun withDocument(block: (JsonObject) -> Unit) =
        testApplication {
            install(Authentication) {
                bearer("OAuth") { authenticate { null } }
                // Declares no security scheme, as an HMAC link token provider.
                provider("Link") { authenticate { } }
            }
            application {
                openApiDocument(
                    info = OpenApiInfo(title = "Things", version = "1"),
                    securitySchemes = mapOf("OAuth" to oAuthAuthorizationCodeSecurityScheme("https://a/authorize", "https://a/token")),
                )
                routing {
                    authenticate("OAuth", "Link") {
                        post("/things/{id}") { call.respond(HttpStatusCode.NoContent) }.describe {
                            parameters {
                                path("id") { schema = jsonSchema<String>() }
                                query("dryRun") { schema = jsonSchema<Boolean>() }
                            }
                            requestBody { json(Thing("A thing"), name = "CreateThing") }
                            responses {
                                json(HttpStatusCode.Created, Thing("A thing"), name = "Thing")
                                errors(HttpStatusCode.BadRequest)
                            }
                        }
                    }
                    authenticate("OAuth", optional = true) {
                        get("/public") { call.respond(HttpStatusCode.NoContent) }.describe {
                            responses { empty(HttpStatusCode.NoContent) }
                        }
                    }
                }
            }
            block(Json.parseToJsonElement(client.get("/openapi.json").bodyAsText()).jsonObject)
        }

    @Test
    fun `paths and schemas are sorted`() =
        withDocument { document ->
            assertEquals(
                listOf("/public", "/things/{id}"),
                document
                    .getValue("paths")
                    .jsonObject.keys
                    .toList(),
            )
            val schemas =
                document
                    .getValue("components")
                    .jsonObject
                    .getValue("schemas")
                    .jsonObject
            assertEquals(listOf("CreateThing", "Error", "Thing"), schemas.keys.toList())
            assertFalse("title" in schemas.getValue("Thing").jsonObject)
        }

    @Test
    fun `query parameters come before path parameters`() =
        withDocument { document ->
            val parameters = document.operation("/things/{id}", "post").getValue("parameters").jsonArray
            assertEquals(
                listOf("dryRun", "id"),
                parameters.map {
                    it.jsonObject
                        .getValue("name")
                        .jsonPrimitive.content
                },
            )
        }

    @Test
    fun `security names only declared schemes and optional authentication none`() =
        withDocument { document ->
            assertEquals(
                Json.parseToJsonElement("""[{"OAuth":[]}]"""),
                document.operation("/things/{id}", "post").getValue("security"),
            )
            assertEquals(JsonArray(emptyList()), document.operation("/public", "get").getValue("security"))
        }

    @Test
    fun `bodies are named and have examples`() =
        withDocument { document ->
            val operation = document.operation("/things/{id}", "post")
            val request =
                operation
                    .getValue(
                        "requestBody",
                    ).jsonObject
                    .getValue("content")
                    .jsonObject
                    .getValue("application/json")
                    .jsonObject
            assertEquals(
                "#/components/schemas/CreateThing",
                request
                    .getValue("schema")
                    .jsonObject
                    .getValue("\$ref")
                    .jsonPrimitive.content,
            )
            assertEquals(
                Json.parseToJsonElement("""{"CreateThing":{"value":{"name":"A thing"}}}"""),
                request.getValue("examples"),
            )
            val error =
                operation
                    .getValue("responses")
                    .jsonObject
                    .getValue("400")
                    .jsonObject
                    .getValue("content")
                    .jsonObject
            assertEquals(
                "#/components/schemas/Error",
                error
                    .getValue("application/json")
                    .jsonObject
                    .getValue("schema")
                    .jsonObject
                    .getValue("\$ref")
                    .jsonPrimitive.content,
            )
        }

    private fun JsonObject.operation(
        path: String,
        method: String,
    ): JsonObject =
        getValue("paths")
            .jsonObject
            .getValue(path)
            .jsonObject
            .getValue(method)
            .jsonObject
}
