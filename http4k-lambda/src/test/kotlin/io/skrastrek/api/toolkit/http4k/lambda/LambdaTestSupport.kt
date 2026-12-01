package io.skrastrek.api.toolkit.http4k.lambda

import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.core.EmptyContext
import io.skrastrek.aws.lambda.kotlin.core.LambdaLogger
import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestStreamHandler
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Proxy
import com.amazonaws.services.lambda.runtime.Context as AwsContext

/** Captures what the lambda functions log on their error paths, so tests can assert on it. */
class TestContext : Context by EmptyContext {
    val logged = mutableListOf<String>()

    override val logger = LambdaLogger { logged += it }
}

/** Bare AWS context for the managed-runtime `handleRequest` bridge; the happy path reads nothing from it. */
val awsTestContext: AwsContext =
    Proxy.newProxyInstance(AwsContext::class.java.classLoader, arrayOf(AwsContext::class.java)) { _, _, _ -> null } as AwsContext

/** Lets tests drive a handler with plain java.io streams, the way the managed Java runtime does. */
suspend fun SuspendingRequestStreamHandler.handle(
    input: InputStream,
    output: OutputStream,
    context: Context,
) {
    val sink = output.asSink().buffered()
    handle(input.asSource().buffered(), sink, context)
    sink.flush()
}

fun apiGatewayProxyV1EventJson(
    path: String = "/events",
    httpMethod: String = "GET",
    headers: Map<String, List<String>> = emptyMap(),
    queryStringParameters: Map<String, List<String>> = emptyMap(),
    body: String? = null,
    isBase64Encoded: Boolean = false,
    unknownFields: Map<String, String> = emptyMap(),
): String =
    buildJsonObject {
        unknownFields.forEach { (k, v) -> put(k, v) }
        put("resource", path)
        put("path", path)
        put("httpMethod", httpMethod)
        put(
            "multiValueHeaders",
            buildJsonObject {
                headers.forEach { (k, vs) -> put(k, buildJsonArray { vs.forEach { add(it) } }) }
            },
        )
        put(
            "multiValueQueryStringParameters",
            buildJsonObject {
                queryStringParameters.forEach { (k, vs) -> put(k, buildJsonArray { vs.forEach { add(it) } }) }
            },
        )
        put("isBase64Encoded", isBase64Encoded)
        if (body != null) put("body", body)
        put(
            "requestContext",
            buildJsonObject {
                put("accountId", "123456789012")
                put("apiId", "api-id")
                put("domainName", "api-id.execute-api.eu-west-1.amazonaws.com")
                put("domainPrefix", "api-id")
                put("extendedRequestId", "extended-request-id")
                put("httpMethod", httpMethod)
                put("identity", buildJsonObject { })
                put("path", path)
                put("protocol", "HTTP/1.1")
                put("requestId", "request-id")
                put("requestTime", "14/Aug/2026:09:00:00 +0000")
                put("requestTimeEpoch", 1_776_157_200_000)
                put("resourcePath", path)
                put("stage", "prod")
            },
        )
    }.toString()

/**
 * The streaming wire format is the prelude JSON, then eight NUL bytes, then the payload.
 * Splits a captured stream back into those two halves.
 */
fun ByteArray.splitOnPrelude(): Pair<String, String> {
    val separator = (0..size - 8).firstOrNull { i -> (0 until 8).all { this[i + it] == 0.toByte() } }
    requireNotNull(separator) { "no 8-byte prelude separator found in $size bytes" }
    return String(copyOfRange(0, separator), Charsets.UTF_8) to
        String(copyOfRange(separator + 8, size), Charsets.UTF_8)
}
