package io.skrastrek.api.toolkit.ktor.caching

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.MD5
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.EntityTagVersion
import io.ktor.http.content.OutgoingContent
import io.ktor.server.plugins.conditionalheaders.ConditionalHeadersConfig
import io.ktor.server.request.httpMethod

/**
 * Gives successful GET responses an ETag from a hash of their body, so clients can revalidate any of them with
 * `If-None-Match` and get `304 Not Modified` back, with no per-route code. It replaces http4k's
 * `ResponseFilters.EtagSupport`.
 *
 * ```
 * install(ConditionalHeaders) { bodyEntityTags() }
 * ```
 *
 * A response gets one when all of these hold, as with http4k:
 * - the request is GET (or HEAD, which mirrors GET) and the status is 200 OK;
 * - the body is complete in memory, as `respondText`, `respondBytes` and ContentNegotiation's serialized bodies are.
 *   Streams, such as SSE, NDJSON or files, are left alone;
 * - the route set no ETag of its own. One it set, e.g. with [respondIfNoneMatch] and a seed, is the one used.
 *
 * The ETag is strong and the MD5 of the body in hex, the same value http4k computed, so tags clients hold stay valid
 * as long as the body is unchanged. `ConditionalHeaders` then answers `If-None-Match` (including lists, `*` and weak
 * comparison) and keeps the response's other headers, such as `Cache-Control`, on the 304.
 */
fun ConditionalHeadersConfig.bodyEntityTags() =
    version { call, content ->
        val method = call.request.httpMethod
        val status = call.response.status() ?: content.status ?: HttpStatusCode.OK
        val hasOwnEntityTag = call.response.headers.contains(HttpHeaders.ETag) || content.headers.contains(HttpHeaders.ETag)
        val body = (content as? OutgoingContent.ByteArrayContent)?.takeUnless { hasOwnEntityTag }?.bytes()
        if (body == null || (method != HttpMethod.Get && method != HttpMethod.Head) || status != HttpStatusCode.OK) {
            emptyList()
        } else {
            listOf(EntityTagVersion(body.md5(), weak = false))
        }
    }

// MD5 fingerprints the body for an ETag, which is no security use. Resolved on first use, so the provider the
// application adds is registered by then.
@OptIn(DelicateCryptographyApi::class)
private val md5Hasher by lazy { CryptographyProvider.Default.get(MD5).hasher() }

private fun ByteArray.md5(): String = md5Hasher.hashBlocking(this).toHexString()
