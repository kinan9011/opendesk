package de.swovo.opendesk.core.security

import de.swovo.opendesk.core.support.Secret
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** RFC 7636 PKCE with the S256 method, and the unguessable `state` a sign-in carries. */
object Pkce {
    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    const val VERIFIER_LENGTH = 64
    const val STATE_BYTES = 24

    /** 64 characters of the unreserved alphabet (RFC 7636 allows 43 to 128), each drawn without bias. */
    fun verifier(random: SecureRandom = SecureRandom()): Secret =
        Secret(String(CharArray(VERIFIER_LENGTH) { UNRESERVED[random.nextInt(UNRESERVED.length)] }))

    /** `BASE64URL(SHA256(verifier))` without padding: 43 characters. */
    fun challenge(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** 32 characters of base64url from 24 random bytes. */
    fun state(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(STATE_BYTES).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
