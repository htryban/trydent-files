package com.trydent.files.core.cloud.oauth

import com.trydent.files.core.cloud.drive.TokenSource
import com.trydent.files.core.vfs.FsException
import kotlinx.coroutines.delay
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** The service answered with an error. [reason] is its own code or summary, when it gave one. */
class CloudHttpException(val code: Int, val reason: String?, message: String) : FsException(message)

/**
 * Authorised HTTP for a cloud API over HttpURLConnection. Renews the token once after a 401 and
 * waits out 429 / 5xx answers (honouring Retry-After). [describe] turns an error answer into the
 * exception to throw.
 */
class CloudHttp(
    private val provider: String,
    private val tokens: TokenSource,
    private val describe: (code: Int, body: String?) -> CloudHttpException,
) {
    /**
     * Opens a connection and returns it once it has a 2xx answer (or one of [accept]); throws
     * otherwise. [body] is sent as is.
     *
     * After a network error only a request that's safe to send twice is sent again: GET and HEAD,
     * or one the caller marks [idempotent] (Dropbox reads are POSTs). A write may have been carried
     * out before the answer was lost, so it's resent only when it never reached the server.
     */
    suspend fun connect(
        method: String,
        url: String,
        body: ByteArray? = null,
        contentType: String? = null,
        headers: Map<String, String> = emptyMap(),
        auth: Boolean = true,
        follow: Boolean = true,
        accept: Set<Int> = emptySet(),
        idempotent: Boolean = method == "GET" || method == "HEAD",
    ): HttpURLConnection {
        var attempt = 0
        var renewed = false
        while (true) {
            val token = if (auth) tokens.token() else null
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = follow
                requestMethod = method
                if (token != null) setRequestProperty("Authorization", "Bearer $token")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                if (body != null) {
                    conn.doOutput = true
                    contentType?.let { conn.setRequestProperty("Content-Type", it) }
                    conn.setFixedLengthStreamingMode(body.size)
                    conn.outputStream.use { it.write(body) }
                } else if (method == "POST" || method == "PUT") {
                    conn.doOutput = true
                    contentType?.let { conn.setRequestProperty("Content-Type", it) }
                    conn.setFixedLengthStreamingMode(0)
                    conn.outputStream.close()
                }
                val code = conn.responseCode
                if (code in 200..299 || code in accept) return conn
                val text = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                val wait = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                conn.disconnect()
                val err = describe(code, text)
                when {
                    code == 401 && auth && !renewed -> { renewed = true; token?.let { tokens.invalidate(it) } }
                    (code == 429 || code == 503 || code == 502 || code == 504 || code == 500) && attempt < 5 ->
                        delay(((wait ?: (1L shl attempt)).coerceIn(1, 60)) * 1000 + (0..300).random()).also { attempt++ }
                    else -> throw err
                }
            } catch (e: IOException) {
                conn.disconnect()
                val unsent = e is UnknownHostException || e is ConnectException || e is NoRouteToHostException
                if (!(idempotent || unsent) || attempt >= 2) throw FsException(offline(e), e)
                delay(1000L shl attempt++)
            }
        }
    }

    /** One request whose answer is text. */
    suspend fun text(
        method: String, url: String, body: ByteArray? = null, contentType: String? = null,
        headers: Map<String, String> = emptyMap(), accept: Set<Int> = emptySet(),
        idempotent: Boolean = method == "GET" || method == "HEAD",
    ): String {
        val conn = connect(method, url, body, contentType, headers, accept = accept, idempotent = idempotent)
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun offline(e: IOException) = when (e) {
        is UnknownHostException -> "No internet connection"
        is SocketTimeoutException -> "$provider took too long to answer"
        else -> "Connection to $provider failed: ${e.message ?: e.javaClass.simpleName}"
    }
}

/** Disconnects when closed. */
class ClosingInput(private val conn: HttpURLConnection, private val input: java.io.InputStream) : java.io.InputStream() {
    override fun read() = input.read()
    override fun read(b: ByteArray, off: Int, len: Int) = input.read(b, off, len)
    override fun available() = input.available()
    override fun close() { runCatching { input.close() }; conn.disconnect() }
}
