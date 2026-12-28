package io.skrastrek.api.toolkit.ktor.caching

import io.ktor.http.HeadersBuilder
import io.ktor.http.content.EntityTagVersion
import io.ktor.http.content.LastModifiedVersion
import io.ktor.http.content.Version
import io.ktor.http.content.VersionCheckResult
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.util.date.GMTDate
import io.skrastrek.api.toolkit.model.Modifiable
import io.skrastrek.api.toolkit.model.Versionable
import io.skrastrek.api.toolkit.model.md5

/** A strong ETag of [Versionable.md5]; see there for [seed]. */
fun Versionable.entityTag(seed: String = ""): EntityTagVersion = EntityTagVersion(md5(seed), weak = false)

/** A strong ETag of the list's [md5]: it changes when any element, or the order, changes. */
fun List<Versionable>.entityTag(seed: String = ""): EntityTagVersion = EntityTagVersion(md5(seed), weak = false)

fun Modifiable.lastModifiedVersion(): LastModifiedVersion = LastModifiedVersion(GMTDate(lastModifiedAt().toEpochMilliseconds()))

/** The last modification of any element, or null for an empty list. */
fun List<Modifiable>.lastModifiedVersion(): LastModifiedVersion? =
    maxOfOrNull {
        it.lastModifiedAt()
    }?.let { LastModifiedVersion(GMTDate(it.toEpochMilliseconds())) }

/**
 * Responds to a conditional request without running [respond] when the client's copy is current.
 *
 * The [versions] headers (`ETag`, `Last-Modified`) are set on the response either way. When the
 * request's `If-None-Match`, `If-Modified-Since`, `If-Match` or `If-Unmodified-Since` show the client
 * already has this version, the response is 304 Not Modified (or 412 Precondition Failed) with no
 * body, and [respond] does not run: that is the point, so that serializing the body, or loading what
 * it needs, is skipped.
 *
 * The checks are Ktor's own, as in its ConditionalHeaders plugin; this differs in deciding before the
 * body exists rather than after.
 */
suspend fun ApplicationCall.respondConditionally(
    vararg versions: Version,
    respond: suspend () -> Unit,
) {
    val headers = HeadersBuilder().apply { versions.forEach { it.appendHeadersTo(this) } }.build()
    headers.forEach { name, values -> values.forEach { response.headers.append(name, it) } }

    val result = versions.asSequence().map { it.check(request.headers) }.firstOrNull { it != VersionCheckResult.OK }
    if (result != null) respond(result.statusCode) else respond()
}

/** [respondConditionally] on [entity]'s [entityTag]. */
suspend fun ApplicationCall.respondIfNoneMatch(
    entity: Versionable,
    seed: String = "",
    respond: suspend () -> Unit,
) = respondConditionally(entity.entityTag(seed), respond = respond)

/** [respondConditionally] on the [entityTag] of [entities]. */
suspend fun ApplicationCall.respondIfNoneMatch(
    entities: List<Versionable>,
    seed: String = "",
    respond: suspend () -> Unit,
) = respondConditionally(entities.entityTag(seed), respond = respond)

/**
 * [respondConditionally] on [entity]'s [lastModifiedVersion]. HTTP dates have whole seconds, so a
 * change within the second of the client's `If-Modified-Since` counts as not modified.
 */
suspend fun ApplicationCall.respondIfModifiedSince(
    entity: Modifiable,
    respond: suspend () -> Unit,
) = respondConditionally(entity.lastModifiedVersion(), respond = respond)

/** [respondConditionally] on the latest [lastModifiedVersion] of [entities]; an empty list always responds. */
suspend fun ApplicationCall.respondIfModifiedSince(
    entities: List<Modifiable>,
    respond: suspend () -> Unit,
) = respondConditionally(*listOfNotNull(entities.lastModifiedVersion()).toTypedArray(), respond = respond)
