package io.skrastrek.api.toolkit.ktor.errors

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.engine.defaultExceptionStatusCode
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.CannotTransformContentToTypeException
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.plugins.statuspages.StatusPagesConfig
import io.ktor.server.response.respondText
import io.skrastrek.api.toolkit.model.Error
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The body of every error response. */
@Serializable
data class ErrorResponse(
    val message: String,
)

private val json =
    Json {
        encodeDefaults = true
        explicitNulls = false
    }

internal class RequestTargetNotFound(
    message: String,
) : Error.NotFound(message)

internal class RequestContentNotSupported(
    message: String,
) : Error.UnsupportedMediaType(message)

/**
 * Converts [this] to the [Error] it represents. Ktor's own request exceptions map to the [Error] for
 * the status Ktor gives them by default; anything else that is not an [Error] is [Error.Unexpected].
 */
fun Throwable.toError(): Error =
    when (this) {
        is Error -> this

        // Includes MissingRequestParameterException, ParameterConversionException, and request bodies
        // ContentNegotiation cannot deserialize, whose cause says what is wrong with them.
        is BadRequestException -> Error.InvalidRequest(causeChainMessage(), this)

        is NotFoundException -> RequestTargetNotFound(message ?: "Resource not found")

        is UnsupportedMediaTypeException,
        is CannotTransformContentToTypeException,
        -> RequestContentNotSupported(message.orEmpty())

        else -> Error.Unexpected(this)
    }

// "Failed to convert request body: Field 'name' is required". Repeats are dropped: with coroutine
// stack trace recovery (on the JVM in debug mode) the exception arrives as a copy of itself, with the
// original as its cause.
private fun Throwable.causeChainMessage(): String =
    generateSequence(this) { it.cause }
        .take(8)
        .mapNotNull { it.message }
        .distinct()
        .joinToString(": ")

val Error.httpStatusCode: HttpStatusCode
    get() =
        when (this) {
            is Error.InvalidRequest -> HttpStatusCode.BadRequest
            is Error.Unauthorized -> HttpStatusCode.Unauthorized
            is Error.InsufficientAccess -> HttpStatusCode.Forbidden
            is Error.NotFound -> HttpStatusCode.NotFound
            is Error.UnsupportedMediaType -> HttpStatusCode.UnsupportedMediaType
            is Error.Unexpected -> HttpStatusCode.InternalServerError
        }

/**
 * The response body for [this]. [Error.Unauthorized] and [Error.Unexpected] carry only the status
 * description: their messages say why authentication failed or what broke, which is for the logs.
 */
fun Error.toErrorResponse(): ErrorResponse =
    when (this) {
        is Error.Unauthorized, is Error.Unexpected -> ErrorResponse(httpStatusCode.description)
        else -> ErrorResponse(message)
    }

/** Responds with [error]'s status and [ErrorResponse] JSON body. Needs no ContentNegotiation. */
suspend fun ApplicationCall.respondError(error: Error) = respondErrorResponse(error.httpStatusCode, error.toErrorResponse())

private suspend fun ApplicationCall.respondErrorResponse(
    status: HttpStatusCode,
    body: ErrorResponse,
) = respondText(json.encodeToString(ErrorResponse.serializer(), body), ContentType.Application.Json, status)

/**
 * Responds to every exception a route throws with its [Error]'s status and [ErrorResponse] body.
 *
 * ```
 * install(StatusPages) {
 *     apiErrors { call, error -> if (error is Error.Unexpected) log.error(error) { "${call.request.uri} failed" } }
 * }
 * ```
 *
 * Exceptions Ktor gives a status the [Error] model has no type for (413 Payload Too Large, 504 Gateway
 * Timeout) keep that status; [onError] still sees them, as [Error.Unexpected].
 *
 * @param onError called with every error before it is responded to, e.g. to log it.
 */
fun StatusPagesConfig.apiErrors(onError: suspend (call: ApplicationCall, error: Error) -> Unit = { _, _ -> }) {
    exception<Throwable> { call, cause ->
        val ktorStatus = if (cause is Error) null else defaultExceptionStatusCode(cause)
        // Cancellation is how coroutines stop, e.g. when the client goes away; it is not an error to answer.
        if (cause is CancellationException && ktorStatus == null) throw cause

        val error = cause.toError()
        onError(call, error)
        // A response that already started (a stream, an SSE connection) cannot change its status.
        if (call.response.isCommitted) return@exception

        if (error is Error.Unexpected && ktorStatus != null) {
            call.respondErrorResponse(ktorStatus, ErrorResponse(ktorStatus.description))
        } else {
            call.respondError(error)
        }
    }
}
