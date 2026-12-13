package ro.personalmedia.pms.data

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** PKCE (RFC 7636, S256) plus the `state` value that binds a browser step to the app transaction that began it. */
class Pkce private constructor(val verifier: String, val challenge: String, val state: String) {
    companion object {
        private val rnd = SecureRandom()
        private val b64 = Base64.getUrlEncoder().withoutPadding()

        private fun random(bytes: Int): String = ByteArray(bytes).also(rnd::nextBytes).let(b64::encodeToString)

        fun challengeOf(verifier: String): String =
            b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        fun create(): Pkce {
            val v = random(48)
            return Pkce(v, challengeOf(v), random(24))
        }
    }
}
