package com.trydent.files.core.cloud.oauth

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

/** PKCE (RFC 7636) with the S256 method. */
object Pkce {
    private val rng = SecureRandom()

    fun random(bytes: Int = 32): String {
        val b = ByteArray(bytes)
        rng.nextBytes(b)
        return b64(b)
    }

    fun challenge(verifier: String): String = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}
