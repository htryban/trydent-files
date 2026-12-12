package com.trydent.files.core.net

import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security
import javax.net.ssl.HttpsURLConnection

/** Android ships a stripped "BC"; smbj and sshj need the full one (MD4, Ed25519, ChaCha20, ...). */
object Providers {
    @Volatile private var done = false

    fun install() {
        if (done) return
        synchronized(this) {
            if (done) return
            // HTTPS (Google Drive) sets up its default TLS once per process, from the providers there
            // at that moment: if "BC" (its BKS key store) is missing then, every HTTPS call fails until
            // the app restarts. So set it up first, and build the new provider before taking the old
            // one out, leaving no gap while it loads.
            runCatching { HttpsURLConnection.getDefaultSSLSocketFactory() }
            val full = BouncyCastleProvider()
            Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
            Security.insertProviderAt(full, 1)
            done = true
        }
    }
}
