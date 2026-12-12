package com.trydent.files.core.net.webdav

import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/**
 * Basic and Digest login for one server. Answers a 401 once, remembers which scheme the server wants,
 * and then sends the credentials with every request so uploads don't need a second round trip.
 * Credentials only ever go to [allowed] addresses (the server's own scheme, host and port): never to
 * another host a redirect points at, nor over plain http after https.
 */
internal class DavAuth(
    private val user: String,
    private val password: () -> String,
    private val allowed: (HttpUrl) -> Boolean,
) : Interceptor, Authenticator {
    private class Digest(val realm: String, val nonce: String, val opaque: String?, val qop: String?, val algorithm: String) {
        val count = AtomicInteger(0)
    }

    @Volatile private var basic = false
    @Volatile private var digest: Digest? = null
    private val random = SecureRandom()

    /** Forgets what was learned (the connection is being reset). */
    fun reset() { basic = false; digest = null }

    /** A login was learned: later requests carry it from the start. */
    val ready: Boolean get() = basic || digest != null

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (user.isEmpty() || req.header("Authorization") != null || !allowed(req.url)) return chain.proceed(req)
        val d = digest
        val value = when {
            d != null -> digestHeader(d, req)
            basic -> Credentials.basic(user, password(), Charsets.UTF_8)
            else -> return chain.proceed(req)
        }
        return chain.proceed(req.newBuilder().header("Authorization", value).build())
    }

    override fun authenticate(route: Route?, response: Response): Request? {
        if (user.isEmpty() || !allowed(response.request.url)) return null
        // A body that was streamed once can't be sent again; the caller warms the login up first.
        if (response.request.body?.isOneShot() == true) return null
        val had = response.request.header("Authorization")
        val challenges = response.headers("WWW-Authenticate")
        val dig = challenges.firstOrNull { it.startsWith("Digest", ignoreCase = true) }
        if (dig != null) {
            val p = params(dig)
            val stale = p["stale"].equals("true", ignoreCase = true)
            if (had != null && had.startsWith("Digest", ignoreCase = true) && !stale) return null
            val d = Digest(
                p["realm"].orEmpty(), p["nonce"] ?: return null, p["opaque"],
                p["qop"]?.split(',')?.map { it.trim() }?.let { q -> if ("auth" in q) "auth" else null },
                p["algorithm"] ?: "MD5",
            )
            digest = d
            return response.request.newBuilder().header("Authorization", digestHeader(d, response.request)).build()
        }
        if (challenges.any { it.startsWith("Basic", ignoreCase = true) }) {
            if (had != null && had.startsWith("Basic", ignoreCase = true)) return null
            basic = true
            return response.request.newBuilder().header("Authorization", Credentials.basic(user, password(), Charsets.UTF_8)).build()
        }
        return null
    }

    private fun params(header: String): Map<String, String> =
        PARAM.findAll(header.substringAfter(' ')).associate { m ->
            m.groupValues[1].lowercase() to (m.groups[3]?.value ?: m.groupValues[2])
        }

    private fun digestHeader(d: Digest, req: Request): String {
        val alg = d.algorithm.removeSuffix("-sess").uppercase().let { if (it == "SHA-256") "SHA-256" else "MD5" }
        fun h(s: String) = MessageDigest.getInstance(alg).digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        val uri = req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
        val cnonce = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val nc = "%08x".format(d.count.incrementAndGet())
        var ha1 = h("$user:${d.realm}:${password()}")
        if (d.algorithm.endsWith("-sess", ignoreCase = true)) ha1 = h("$ha1:${d.nonce}:$cnonce")
        val ha2 = h("${req.method}:$uri")
        val response = if (d.qop != null) h("$ha1:${d.nonce}:$nc:$cnonce:${d.qop}:$ha2") else h("$ha1:${d.nonce}:$ha2")
        return buildString {
            append("Digest username=\"").append(user.replace("\"", "\\\"")).append("\", realm=\"").append(d.realm)
            append("\", nonce=\"").append(d.nonce).append("\", uri=\"").append(uri).append("\", response=\"").append(response).append('"')
            append(", algorithm=").append(d.algorithm)
            if (d.qop != null) append(", qop=").append(d.qop).append(", nc=").append(nc).append(", cnonce=\"").append(cnonce).append('"')
            if (d.opaque != null) append(", opaque=\"").append(d.opaque).append('"')
        }
    }

    private companion object {
        val PARAM = Regex("""(\w+)=("([^"]*)"|[^,\s]*)""")
    }
}
