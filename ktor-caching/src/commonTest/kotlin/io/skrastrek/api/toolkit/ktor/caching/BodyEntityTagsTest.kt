package io.skrastrek.api.toolkit.ktor.caching

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.conditionalheaders.ConditionalHeaders
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.writeStringUtf8
import io.skrastrek.api.toolkit.model.Versionable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private data class Item(
    val name: String,
) : Versionable

// MD5 of the body, computed independently: md5(b'{"name":"Concert"}') and md5(b'hello').
private const val CONCERT_ETAG = "\"86e1232e5e2cec310fd12efb8aaedce1\""
private const val HELLO_ETAG = "\"5d41402abc4b2a76b9719d911017c592\""

class BodyEntityTagsTest {
    private fun test(block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            application {
                install(ContentNegotiation) { json() }
                install(ConditionalHeaders) { bodyEntityTags() }
                routing {
                    get("/json") {
                        call.response.header(HttpHeaders.CacheControl, "private, max-age=60")
                        call.respond(mapOf("name" to "Concert"))
                    }
                    get("/text") { call.respondText("hello") }
                    post("/json") { call.respond(mapOf("name" to "Concert")) }
                    get("/created") { call.respond(HttpStatusCode.Created, mapOf("name" to "Concert")) }
                    get("/missing") { call.respond(HttpStatusCode.NotFound, mapOf("message" to "Not found")) }
                    get("/seeded") {
                        call.respondIfNoneMatch(Item("Concert"), seed = "lang=no") { call.respond(mapOf("name" to "Konsert")) }
                    }
                    get("/stream") { call.respondBytesWriter { writeStringUtf8("data: 1\n\n") } }
                }
            }
            block()
        }

    @Test
    fun `tags a serialized body with the MD5 of its bytes as http4k did`() =
        test {
            assertEquals(CONCERT_ETAG, client.get("/json").headers[HttpHeaders.ETag])
            assertEquals(HELLO_ETAG, client.get("/text").headers[HttpHeaders.ETag])
        }

    @Test
    fun `answers a matching If-None-Match with 304 and keeps Cache-Control`() =
        test {
            val response = client.get("/json") { header(HttpHeaders.IfNoneMatch, CONCERT_ETAG) }

            assertEquals(HttpStatusCode.NotModified, response.status)
            assertEquals("", response.bodyAsText())
            assertEquals(CONCERT_ETAG, response.headers[HttpHeaders.ETag])
            assertEquals("private, max-age=60", response.headers[HttpHeaders.CacheControl])
        }

    @Test
    fun `answers a stale or listed If-None-Match`() =
        test {
            assertEquals(HttpStatusCode.OK, client.get("/json") { header(HttpHeaders.IfNoneMatch, "\"stale\"") }.status)
            assertEquals(
                HttpStatusCode.NotModified,
                client.get("/json") { header(HttpHeaders.IfNoneMatch, "\"stale\", $CONCERT_ETAG") }.status,
            )
        }

    @Test
    fun `leaves other methods alone`() =
        test {
            val response = client.post("/json") { header(HttpHeaders.IfNoneMatch, CONCERT_ETAG) }

            assertEquals(HttpStatusCode.OK, response.status)
            assertNull(response.headers[HttpHeaders.ETag])
        }

    @Test
    fun `leaves statuses other than 200 alone`() =
        test {
            assertNull(client.get("/created").headers[HttpHeaders.ETag])
            assertNull(client.get("/missing").headers[HttpHeaders.ETag])
        }

    @Test
    fun `keeps an ETag the route set`() =
        test {
            val seeded = "\"${Item("Concert").entityTag("lang=no").etag}\""
            val response = client.get("/seeded")

            assertEquals(listOf(seeded), response.headers.getAll(HttpHeaders.ETag))
            assertEquals(HttpStatusCode.NotModified, client.get("/seeded") { header(HttpHeaders.IfNoneMatch, seeded) }.status)
        }

    @Test
    fun `leaves streamed bodies alone`() =
        test {
            val response = client.get("/stream")

            assertEquals("data: 1\n\n", response.bodyAsText())
            assertNull(response.headers[HttpHeaders.ETag])
        }
}
