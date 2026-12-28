package io.skrastrek.api.toolkit.auth

import io.skrastrek.api.toolkit.model.Error

interface TokenValidator<out C> {
    /**
     * Validates [token] and returns its claims, or throws an [Error.Unauthorized] that says why it was
     * rejected.
     */
    suspend fun validate(token: String): C
}

/** Thrown by framework adapters when a request that requires a token carries none. */
class MissingToken : Error.Unauthorized("Missing bearer token.")
