package io.skrastrek.api.toolkit.model

import org.kotlincrypto.hash.md.MD5

interface Versionable {
    /**
     * @param seed optional extra context folded into the hash. Use it to make the version depend on
     * something beyond the entity's own fields — e.g. the representation that will actually be served
     * (requested language, which texts are translatable). An empty seed reproduces the bare version.
     */
    fun md5(seed: String = ""): String = (toString() + seed).md5()
}

fun <T : Versionable> List<T>.md5(seed: String = ""): String = (joinToString { it.md5() } + seed).md5()

// MD5 is broken for security, which is not its use here: it only fingerprints a representation for ETags.
internal fun String.md5(): String = MD5().digest(encodeToByteArray()).toHexString()
