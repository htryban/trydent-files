package com.trydent.files.core.net.ftp

import com.trydent.files.core.net.PinnedTrust
import org.apache.commons.net.ftp.FTPSClient
import java.net.Socket
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket

/**
 * FTPS with the two things Android and real servers need. Certificates are checked by [trust] (so a
 * pinned self-signed one works). And the data connection's TLS session is resumed from the control
 * connection's, which servers like vsftpd require: the data socket is wrapped with the control
 * connection's host and port, the key Android's session cache looks sessions up by.
 */
internal class FtpsClient(
    implicit: Boolean,
    private val ssl: SSLContext,
    private val trust: PinnedTrust,
    private val host: String,
    private val port: Int,
) : FTPSClient(implicit, ssl) {
    @Volatile private var protectData = false

    init {
        // The same context serves control and data connections: its session cache is what makes resumption possible.
        setEndpointCheckingEnabled(false)
        setHostnameVerifier(trust.hostnameVerifier)
        // TLS 1.2: session resumption for data connections is reliable there (1.3 tickets are not, on some servers).
        setEnabledProtocols(arrayOf("TLSv1.2"))
    }

    override fun execPROT(prot: String?) {
        super.execPROT(prot)
        protectData = prot == "P"
        // The parent would create TLS data sockets of its own; they are made in _openDataConnection_ instead.
        setSocketFactory(null)
    }

    override fun _openDataConnection_(command: String?, arg: String?): Socket? {
        val plain = super._openDataConnection_(command, arg) ?: return null
        if (!protectData) return plain
        val tls = ssl.socketFactory.createSocket(plain, host, port, true) as SSLSocket
        tls.useClientMode = true
        tls.enabledProtocols = arrayOf("TLSv1.2")
        tls.startHandshake()
        // The data connection's certificate must pass the same name check as the control connection's:
        // trusting the chain alone would accept any publicly valid certificate for any name.
        if (!trust.hostnameVerifier.verify(host, tls.session)) {
            runCatching { tls.close() }
            throw SSLPeerUnverifiedException("The data connection's certificate doesn't belong to $host")
        }
        return tls
    }
}
