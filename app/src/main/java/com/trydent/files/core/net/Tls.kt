package com.trydent.files.core.net

import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Trust for a server with a self-signed (or private-CA) certificate, as NAS boxes have. Certificates the
 * system trusts pass as usual. Otherwise only the one the user pinned ([pinned], SHA-256) is accepted,
 * even if its name doesn't match the host; any other certificate is kept in [problem] for the caller to
 * show in a trust dialog.
 */
class PinnedTrust(
    private val connId: String,
    private val host: String,
    private val port: Int,
    private val pinned: String?,
) : X509TrustManager {
    @Volatile var problem: CertProblem? = null

    private val system: X509TrustManager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }
        .trustManagers.filterIsInstance<X509TrustManager>().first()

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        try {
            system.checkServerTrusted(chain, authType)
        } catch (e: CertificateException) {
            val leaf = chain.firstOrNull() ?: throw e
            val print = fingerprint(leaf)
            if (pinned != null && print.equals(pinned, ignoreCase = true)) return
            problem = CertProblem(connId, host, port, print, leaf.subjectX500Principal.name, leaf.notAfter.time, changed = pinned != null)
            throw e
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = system.checkClientTrusted(chain, authType)

    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

    /**
     * A pinned certificate is accepted whatever name it has; any other must match the host as usual. The
     * connection's own name counts too: reached through its second address (a Tailscale 100.x one), a
     * server still presents the certificate for its real name, which the system already trusts.
     */
    val hostnameVerifier = HostnameVerifier { name: String, session: SSLSession ->
        val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
        val default = HttpsURLConnection.getDefaultHostnameVerifier()
        when {
            pinned != null && leaf != null && fingerprint(leaf).equals(pinned, ignoreCase = true) -> true
            default.verify(name, session) -> true
            !name.equals(host, ignoreCase = true) && default.verify(host, session) -> true
            else -> false
        }
    }

    /** A TLS 1.2+ context that uses this trust manager. */
    fun sslContext(): SSLContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(this@PinnedTrust), null) }

    companion object {
        /** SHA-256 of the certificate as "AB:CD:…". */
        fun fingerprint(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) }
    }
}
