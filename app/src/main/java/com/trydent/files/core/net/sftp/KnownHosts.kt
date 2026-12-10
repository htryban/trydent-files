package com.trydent.files.core.net.sftp

import android.util.Base64
import com.trydent.files.core.net.HostKeyProblem
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.io.File
import java.security.MessageDigest
import java.security.PublicKey

/** SSH host keys the user trusted, one per line: "host:port key-type base64". Trust on first use. */
class KnownHosts(private val file: File) {
    private val lock = Any()
    private val entries: MutableList<Triple<String, String, String>> = read()

    private fun read() = runCatching {
        file.readLines().mapNotNull { l ->
            val p = l.trim().split(' ')
            if (p.size == 3) Triple(p[0], p[1], p[2]) else null
        }.toMutableList()
    }.getOrDefault(mutableListOf())

    fun isKnown(host: String, port: Int): Boolean = synchronized(lock) { entries.any { it.first == tag(host, port) } }

    /** Trusts the key, replacing any other key of the same type for this server. */
    fun trust(p: HostKeyProblem) = synchronized(lock) {
        val tag = tag(p.host, p.port)
        entries.removeAll { it.first == tag }
        entries += Triple(tag, p.keyType, p.keyBase64)
        file.writeText(entries.joinToString("\n") { "${it.first} ${it.second} ${it.third}" } + "\n")
    }

    fun forget(host: String, port: Int) = synchronized(lock) {
        if (entries.removeAll { it.first == tag(host, port) }) {
            file.writeText(entries.joinToString("\n") { "${it.first} ${it.second} ${it.third}" } + "\n")
        }
    }

    /** Checks keys against the trusted ones; a mismatch is kept in [problem] for the caller to throw. */
    inner class Verifier(private val connId: String, private val primaryHost: String? = null) : HostKeyVerifier {
        @Volatile var problem: HostKeyProblem? = null

        // Over a second address (Tailscale) the key is checked against the one stored for the main address:
        // it is the same server, so the user isn't asked to trust it again.
        override fun verify(host: String, port: Int, key: PublicKey): Boolean {
            val hostname = primaryHost ?: host
            val type = KeyType.fromKey(key).toString()
            val blob = Buffer.PlainBuffer().putPublicKey(key).compactData
            val b64 = Base64.encodeToString(blob, Base64.NO_WRAP)
            val known = synchronized(lock) { entries.filter { it.first == tag(hostname, port) } }
            if (known.any { it.second == type && it.third == b64 }) return true
            val print = "SHA256:" + Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(blob), Base64.NO_WRAP or Base64.NO_PADDING)
            problem = HostKeyProblem(connId, hostname, port, type, print, b64, changed = known.isNotEmpty())
            return false
        }

        override fun findExistingAlgorithms(host: String, port: Int): List<String> =
            synchronized(lock) { entries.filter { it.first == tag(primaryHost ?: host, port) }.map { it.second } }
    }

    private fun tag(host: String, port: Int) = "${host.lowercase()}:$port"
}
