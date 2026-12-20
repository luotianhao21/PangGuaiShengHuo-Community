package io.github.luotianhao21.pangguai.community.core.id

import java.util.UUID

/**
 * Identifier factory. Kept behind an interface so tests can produce deterministic
 * ids (and so sync mutations can be replayed byte-identically).
 */
fun interface IdGenerator {
    fun newId(): String
}

object UuidGenerator : IdGenerator {
    override fun newId(): String = UUID.randomUUID().toString()
}

/** Deterministic generator for fixtures and unit tests. */
class SequentialIdGenerator(private val prefix: String = "id") : IdGenerator {
    private var counter = 0

    override fun newId(): String {
        counter += 1
        return "$prefix-$counter"
    }
}

/**
 * Stable, non-reversible account partition key. The PangGuai account id itself is
 * never written to the local database in clear text; every table is partitioned by
 * this digest so a single device can hold several accounts without collisions.
 */
object AccountKeys {
    fun of(vendorAccountId: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(vendorAccountId.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }.take(32)
    }
}
