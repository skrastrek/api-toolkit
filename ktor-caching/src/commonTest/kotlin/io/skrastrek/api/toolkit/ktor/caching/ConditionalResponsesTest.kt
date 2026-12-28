package io.skrastrek.api.toolkit.ktor.caching

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.toHttpDate
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.util.date.GMTDate
import io.skrastrek.api.toolkit.model.Modifiable
import io.skrastrek.api.toolkit.model.Versionable
import io.skrastrek.api.toolkit.model.md5
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private data class Event(
    val name: String,
    override val createdAt: Instant,
    override val updatedAt: Instant? = null,
) : Versionable,
    Modifiable

private val created = Instant.parse("2026-03-01T12:00:00Z")
private val event = Event("Concert", created, updatedAt = created + 30.minutes)
private val other = Event("Festival", created)

private fun Instant.httpDate() = GMTDate(toEpochMilliseconds()).toHttpDate()

class ConditionalResponsesTest {
    private class Result(
        val response: HttpResponse,
        val body: String,
        val responded: Boolean,
    )

    private fun request(
        vararg headers: Pair<String, String>,
        handler: suspend RoutingContext.(respond: suspend () -> Unit) -> Unit,
    ): Result {
        var responded = false
        lateinit var response: HttpResponse
        lateinit var body: String
        testApplication {
            routing {
                get("/") {
                    handler {
                        responded = true
                        call.respondText("body")
                    }
                }
            }
            response = client.get("/") { headers.forEach { (k, v) -> header(k, v) } }
            body = response.bodyAsText()
        }
        return Result(response, body, responded)
    }

    // --- ETag ---

    @Test
    fun `responds and sets the ETag when the request is unconditional`() {
        val result = request { respond -> call.respondIfNoneMatch(event, respond = respond) }
        assertEquals(HttpStatusCode.OK, result.response.status)
        assertEquals("body", result.body)
        assertEquals("\"${event.md5()}\"", result.response.headers[HttpHeaders.ETag])
    }

    @Test
    fun `responds 304 without running respond when If-None-Match is current`() {
        val result =
            request(HttpHeaders.IfNoneMatch to "\"${event.md5()}\"") { respond -> call.respondIfNoneMatch(event, respond = respond) }
        assertEquals(HttpStatusCode.NotModified, result.response.status)
        assertEquals("", result.body)
        assertEquals(false, result.responded)
        assertEquals("\"${event.md5()}\"", result.response.headers[HttpHeaders.ETag])
    }

    @Test
    fun `weak and listed If-None-Match tags match`() {
        val weak = request(HttpHeaders.IfNoneMatch to "W/\"${event.md5()}\"") { call.respondIfNoneMatch(event, respond = it) }
        val listed = request(HttpHeaders.IfNoneMatch to "\"stale\", \"${event.md5()}\"") { call.respondIfNoneMatch(event, respond = it) }
        assertEquals(HttpStatusCode.NotModified, weak.response.status)
        assertEquals(HttpStatusCode.NotModified, listed.response.status)
    }

    @Test
    fun `responds when If-None-Match is stale`() {
        val result = request(HttpHeaders.IfNoneMatch to "\"${other.md5()}\"") { call.respondIfNoneMatch(event, respond = it) }
        assertEquals(HttpStatusCode.OK, result.response.status)
        assertEquals("body", result.body)
    }

    @Test
    fun `seed is part of the ETag`() {
        val result =
            request(HttpHeaders.IfNoneMatch to "\"${event.md5()}\"") { call.respondIfNoneMatch(event, seed = "lang=no", respond = it) }
        assertEquals(HttpStatusCode.OK, result.response.status)
        assertEquals("\"${event.md5("lang=no")}\"", result.response.headers[HttpHeaders.ETag])
    }

    @Test
    fun `list ETag is the md5 of the list`() {
        val events = listOf(event, other)
        val result = request(HttpHeaders.IfNoneMatch to "\"${events.md5()}\"") { call.respondIfNoneMatch(events, respond = it) }
        assertEquals(HttpStatusCode.NotModified, result.response.status)
        assertEquals("\"${events.md5()}\"", result.response.headers[HttpHeaders.ETag])
    }

    // --- Last-Modified ---

    @Test
    fun `responds and sets Last-Modified when the request is unconditional`() {
        val result = request { call.respondIfModifiedSince(event, respond = it) }
        assertEquals(HttpStatusCode.OK, result.response.status)
        assertEquals(event.updatedAt!!.httpDate(), result.response.headers[HttpHeaders.LastModified])
    }

    @Test
    fun `responds 304 when not modified since`() {
        val result =
            request(HttpHeaders.IfModifiedSince to event.updatedAt!!.httpDate()) { call.respondIfModifiedSince(event, respond = it) }
        assertEquals(HttpStatusCode.NotModified, result.response.status)
        assertEquals(false, result.responded)
    }

    @Test
    fun `change within the same second as If-Modified-Since counts as not modified`() {
        val subSecond = event.copy(updatedAt = event.updatedAt!! + 500.milliseconds)
        val result =
            request(HttpHeaders.IfModifiedSince to event.updatedAt.httpDate()) { call.respondIfModifiedSince(subSecond, respond = it) }
        assertEquals(HttpStatusCode.NotModified, result.response.status)
    }

    @Test
    fun `responds when modified since`() {
        val result = request(HttpHeaders.IfModifiedSince to created.httpDate()) { call.respondIfModifiedSince(event, respond = it) }
        assertEquals(HttpStatusCode.OK, result.response.status)
        assertEquals(true, result.responded)
    }

    @Test
    fun `list uses its latest modification`() {
        val events = listOf(other, event)
        val since = (created + 10.minutes).httpDate()
        val result = request(HttpHeaders.IfModifiedSince to since) { call.respondIfModifiedSince(events, respond = it) }
        assertEquals(HttpStatusCode.OK, result.response.status)
        assertEquals(event.updatedAt!!.httpDate(), result.response.headers[HttpHeaders.LastModified])
    }

    @Test
    fun `empty list always responds without Last-Modified`() {
        val result = request(HttpHeaders.IfModifiedSince to created.httpDate()) { call.respondIfModifiedSince(emptyList(), respond = it) }
        assertEquals(HttpStatusCode.OK, result.response.status)
        assertNull(result.response.headers[HttpHeaders.LastModified])
    }

    // --- Combined ---

    @Test
    fun `respondConditionally sets every version and fails an unmet If-Match`() {
        val result =
            request(HttpHeaders.IfMatch to "\"${other.md5()}\"") {
                call.respondConditionally(event.entityTag(), event.lastModifiedVersion(), respond = it)
            }
        assertEquals(HttpStatusCode.PreconditionFailed, result.response.status)
        assertEquals("\"${event.md5()}\"", result.response.headers[HttpHeaders.ETag])
        assertEquals(event.updatedAt!!.httpDate(), result.response.headers[HttpHeaders.LastModified])
        assertEquals(false, result.responded)
    }
}
