package io.skrastrek.api.toolkit.ktor.errors

import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.plugins.PayloadTooLargeException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.util.getOrFail
import io.skrastrek.api.toolkit.model.Error
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class Forbidden : Error.InsufficientAccess("Not your event.")

private class Missing : Error.NotFound("Event 42 not found.")

private class BadToken : Error.Unauthorized("JWT has expired.")

private class WrongType : Error.UnsupportedMediaType("Only JSON is accepted.")

class ApiErrorsTest {
    private class Result(
        val status: HttpStatusCode,
        val body: String,
        val contentType: ContentType?,
        val reported: Error?,
    )

    private fun respondTo(route: Route.() -> Unit): Result {
        var reported: Error? = null
        lateinit var response: HttpResponse
        lateinit var body: String
        testApplication {
            install(StatusPages) { apiErrors { _, error -> reported = error } }
            routing { route() }
            response = client.get("/")
            body = response.bodyAsText()
        }
        return Result(response.status, body, response.contentType()?.withoutParameters(), reported)
    }

    private fun throwing(error: Throwable) = respondTo { get("/") { throw error } }

    // --- Errors of the model ---

    @Test
    fun `InvalidRequest responds 400 with its message`() {
        val result = throwing(Error.InvalidRequest("Name is too long."))
        assertEquals(HttpStatusCode.BadRequest, result.status)
        assertEquals("""{"message":"Name is too long."}""", result.body)
        assertEquals(ContentType.Application.Json, result.contentType)
    }

    @Test
    fun `Unauthorized responds 401 without saying why`() {
        val result = throwing(BadToken())
        assertEquals(HttpStatusCode.Unauthorized, result.status)
        assertEquals("""{"message":"Unauthorized"}""", result.body)
        assertIs<BadToken>(result.reported)
    }

    @Test
    fun `InsufficientAccess responds 403 with its message`() {
        val result = throwing(Forbidden())
        assertEquals(HttpStatusCode.Forbidden, result.status)
        assertEquals("""{"message":"Not your event."}""", result.body)
    }

    @Test
    fun `NotFound responds 404 with its message`() {
        val result = throwing(Missing())
        assertEquals(HttpStatusCode.NotFound, result.status)
        assertEquals("""{"message":"Event 42 not found."}""", result.body)
    }

    @Test
    fun `UnsupportedMediaType responds 415 with its message`() {
        val result = throwing(WrongType())
        assertEquals(HttpStatusCode.UnsupportedMediaType, result.status)
        assertEquals("""{"message":"Only JSON is accepted."}""", result.body)
    }

    @Test
    fun `Unexpected responds 500 without its message`() {
        val result = throwing(Error.Unexpected("database password rejected"))
        assertEquals(HttpStatusCode.InternalServerError, result.status)
        assertEquals("""{"message":"Internal Server Error"}""", result.body)
    }

    // --- Other exceptions ---

    @Test
    fun `any other exception responds 500 and is reported as Unexpected`() {
        val result = throwing(IllegalStateException("boom"))
        assertEquals(HttpStatusCode.InternalServerError, result.status)
        assertEquals("""{"message":"Internal Server Error"}""", result.body)
        val reported = assertIs<Error.Unexpected>(result.reported)
        // Not the same instance: coroutine stack trace recovery may hand over a copy.
        assertIs<IllegalStateException>(reported.cause)
        assertEquals("boom", reported.message)
    }

    @Test
    fun `missing request parameter responds 400`() {
        val result = respondTo { get("/") { call.respondText(call.parameters.getOrFail("id")) } }
        assertEquals(HttpStatusCode.BadRequest, result.status)
        assertEquals("""{"message":"Request parameter id is missing"}""", result.body)
        assertIs<Error.InvalidRequest>(result.reported)
    }

    @Test
    fun `BadRequestException responds 400 with its cause's explanation`() {
        val result = throwing(BadRequestException("Failed to convert request body", IllegalArgumentException("Field 'name' is required")))
        assertEquals(HttpStatusCode.BadRequest, result.status)
        assertEquals("""{"message":"Failed to convert request body: Field 'name' is required"}""", result.body)
    }

    @Test
    fun `NotFoundException responds 404`() {
        val result = throwing(NotFoundException("No such event"))
        assertEquals(HttpStatusCode.NotFound, result.status)
        assertEquals("""{"message":"No such event"}""", result.body)
    }

    @Test
    fun `UnsupportedMediaTypeException responds 415`() {
        val result = throwing(UnsupportedMediaTypeException(ContentType.Text.Plain))
        assertEquals(HttpStatusCode.UnsupportedMediaType, result.status)
        assertEquals("""{"message":"Content type text/plain is not supported"}""", result.body)
    }

    @Test
    fun `exception with a Ktor status outside the model keeps that status`() {
        val result = throwing(PayloadTooLargeException(1024))
        assertEquals(HttpStatusCode.PayloadTooLarge, result.status)
        assertEquals("""{"message":"Payload Too Large"}""", result.body)
        assertIs<Error.Unexpected>(result.reported)
    }

    @Test
    fun `successful route is untouched`() {
        val result = respondTo { get("/") { call.respondText("ok") } }
        assertEquals(HttpStatusCode.OK, result.status)
        assertEquals("ok", result.body)
        assertNull(result.reported)
    }

    @Test
    fun `toError passes an Error through unchanged`() {
        val error = Forbidden()
        assertTrue(error.toError() === error)
    }
}
