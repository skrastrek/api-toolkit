package io.skrastrek.api.toolkit.auth

import kotlin.io.encoding.Base64

// JWS (RFC 7515) and the HMAC tokens both use unpadded base64url. Decoding accepts padding too, as
// java.util.Base64.getUrlDecoder() did before this module was multiplatform.
internal val base64UrlEncoder = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
internal val base64UrlDecoder = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

/** Compares in time that depends only on the sizes, so a signature check leaks no matching prefix. */
internal fun ByteArray.constantTimeEquals(other: ByteArray): Boolean {
    if (size != other.size) return false
    var diff = 0
    for (i in indices) diff = diff or (this[i].toInt() xor other[i].toInt())
    return diff == 0
}
