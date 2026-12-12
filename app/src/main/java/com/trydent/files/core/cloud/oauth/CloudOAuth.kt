package com.trydent.files.core.cloud.oauth

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.trydent.files.core.vfs.FsException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder

/** The refresh token is dead (revoked, expired or the account removed the app): the user has to sign in again. */
class CloudSignInNeeded(val kind: CloudKind, val accountId: String) :
    FsException("Sign in to ${kind.label} again to open this account")

class TokenResponse(val access: String, val refresh: String?, val expiresInSec: Long)

/** The token endpoint said no. [error] is its code, e.g. "invalid_grant". */
class OAuthException(val error: String, message: String) : FsException(message)

/**
 * OAuth 2 authorization code + PKCE for a public client (no secret). The browser is opened with a
 * plain ACTION_VIEW; the answer comes back either as a private-use scheme link handled by
 * [OAuthRedirectActivity] or, for Dropbox, on a one-shot loopback server.
 */
class CloudOAuth(private val context: Context, private val scope: CoroutineScope, private val keys: CloudKeys) {
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs = context.getSharedPreferences("cloud-oauth", Context.MODE_PRIVATE)
    @Volatile private var waiting: CompletableDeferred<Uri>? = null
    @Volatile private var loopback: ServerSocket? = null

    /** Set by the app: a sign-in finished after the process had died, so nobody was waiting for it. */
    var onOrphan: suspend (CloudKind, TokenResponse) -> Unit = { _, _ -> }

    /** Opens the browser and waits for the user to sign in; returns the tokens. */
    suspend fun signIn(kind: CloudKind): TokenResponse {
        val clientId = keys.clientId(kind)
        if (clientId.isBlank()) throw FsException("${kind.label} needs its ${kind.keyName} first")
        val verifier = Pkce.random(48)
        val state = Pkce.random(16)
        // Kept across the browser round trip: the process may be gone by the time the link comes back.
        prefs.edit().putString("kind", kind.key).putString("verifier", verifier).putString("state", state)
            .putString("client", clientId).putLong("at", System.currentTimeMillis()).apply()
        val url = Uri.parse(kind.authorizeUrl).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", kind.redirectUri)
            .appendQueryParameter("code_challenge", Pkce.challenge(verifier))
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .apply {
                if (kind.scopes.isNotEmpty()) appendQueryParameter("scope", kind.scopes)
                kind.extraAuthParams.forEach { (k, v) -> appendQueryParameter(k, v) }
            }.build()

        // A sign-in started again before the last one finished replaces it. The old one's cleanup
        // below then leaves alone what belongs to this one: its loopback server and its saved request.
        waiting?.cancel()
        closeLoopback()
        val wait = CompletableDeferred<Uri>()
        waiting = wait
        val server = kind.loopbackPort?.let { startLoopback(it, wait) }
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            if (waiting === wait) waiting = null
            server?.let { closeLoopback(it) }
            throw FsException("No browser to sign in with", e)
        }
        val answer = try {
            withTimeout(10 * 60_000L) { wait.await() }
        } finally {
            server?.let { closeLoopback(it) }
            if (waiting === wait) {
                waiting = null
                prefs.edit().clear().apply()
            }
        }
        answer.getQueryParameter("error")?.let { e ->
            throw FsException(
                if (e == "access_denied") "Sign-in cancelled" else answer.getQueryParameter("error_description") ?: "${kind.label} refused the sign-in ($e)",
            )
        }
        if (answer.getQueryParameter("state") != state) throw FsException("The sign-in answer didn't match this request")
        val code = answer.getQueryParameter("code") ?: throw FsException("${kind.label} didn't send back a code")
        return exchange(kind, clientId, code, verifier)
    }

    /** The redirect link arrived (from [OAuthRedirectActivity]). */
    fun deliver(uri: Uri) {
        val wait = waiting
        if (wait != null && wait.isActive) { wait.complete(uri); return }
        // Nobody is waiting: the app was restarted while the user was in the browser. Finish from what was saved.
        val kind = CloudKind.of(prefs.getString("kind", null) ?: return) ?: return
        val verifier = prefs.getString("verifier", null) ?: return
        val client = prefs.getString("client", null) ?: return
        if (uri.getQueryParameter("state") != prefs.getString("state", null)) return
        if (System.currentTimeMillis() - prefs.getLong("at", 0) > 15 * 60_000L) return
        val code = uri.getQueryParameter("code") ?: return
        prefs.edit().clear().apply()
        scope.launch { runCatching { onOrphan(kind, exchange(kind, client, code, verifier)) } }
    }

    suspend fun exchange(kind: CloudKind, clientId: String, code: String, verifier: String): TokenResponse =
        tokenCall(kind, mapOf(
            "grant_type" to "authorization_code", "code" to code, "client_id" to clientId,
            "redirect_uri" to kind.redirectUri, "code_verifier" to verifier,
        ))

    /** A new access token from [refreshToken]; Microsoft also hands back a new refresh token. */
    suspend fun refresh(kind: CloudKind, refreshToken: String): TokenResponse =
        tokenCall(kind, buildMap {
            put("grant_type", "refresh_token"); put("refresh_token", refreshToken); put("client_id", this@CloudOAuth.keys.clientId(kind))
            if (kind.scopes.isNotEmpty()) put("scope", kind.scopes)
        })

    private suspend fun tokenCall(kind: CloudKind, form: Map<String, String>): TokenResponse = withContext(Dispatchers.IO) {
        val body = form.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }.toByteArray()
        var attempt = 0
        while (true) {
            val conn = (URL(kind.tokenUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true
                connectTimeout = 20_000; readTimeout = 30_000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setFixedLengthStreamingMode(body.size)
            }
            try {
                conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                if (code in 200..299) {
                    val access = obj["access_token"]?.jsonPrimitive?.contentOrNull ?: throw FsException("${kind.label} sent no access token")
                    return@withContext TokenResponse(access, obj["refresh_token"]?.jsonPrimitive?.contentOrNull, obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L)
                }
                if ((code == 429 || code >= 500) && attempt < 3) { Thread.sleep(1000L shl attempt++); continue }
                val err = obj["error"]?.jsonPrimitive?.contentOrNull ?: "http_$code"
                val desc = obj["error_description"]?.jsonPrimitive?.contentOrNull
                throw OAuthException(err, if (err == "invalid_client" || err == "unauthorized_client") "${kind.label} doesn't accept this ${kind.keyName}: check it and its redirect URI" else desc ?: "${kind.label} sign-in failed ($err)")
            } catch (e: java.io.IOException) {
                if (attempt++ >= 2) throw FsException("Couldn't reach ${kind.label}: ${e.message ?: e.javaClass.simpleName}", e)
            } finally {
                conn.disconnect()
            }
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    // ---- Dropbox: loopback redirect ----

    /** Answers the browser's one request to http://localhost:[port]/ with a small page, and hands the URL to [wait]. */
    private fun startLoopback(port: Int, wait: CompletableDeferred<Uri>): ServerSocket {
        val server = try {
            ServerSocket(port, 4, InetAddress.getByName("127.0.0.1"))
        } catch (e: Exception) {
            if (waiting === wait) waiting = null
            throw FsException("Port $port is busy, so Dropbox can't send the sign-in back. Try again in a minute.", e)
        }
        loopback = server
        scope.launch(Dispatchers.IO) {
            try {
                while (!wait.isCompleted) {
                    val sock = server.accept()
                    // One bad connection (a browser preconnect that never sends a request times out here)
                    // must not stop the server, or the real redirect would find nobody listening.
                    runCatching { sock.use { s ->
                        s.soTimeout = 5000
                        val line = s.getInputStream().bufferedReader().readLine().orEmpty()
                        val target = line.split(' ').getOrNull(1).orEmpty()
                        val uri = Uri.parse("http://localhost:$port$target")
                        val ours = uri.getQueryParameter("code") != null || uri.getQueryParameter("error") != null
                        val page = if (ours) DONE_PAGE else ""
                        val bytes = page.toByteArray()
                        s.getOutputStream().apply {
                            write("HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(bytes); flush()
                        }
                        if (ours) wait.complete(uri)
                    } }
                }
            } catch (_: Exception) {
                // closed, or the browser connected and left
            }
        }
        return server
    }

    /** Closes the loopback server, whichever sign-in it belongs to. */
    private fun closeLoopback() {
        loopback?.let { runCatching { it.close() } }
        loopback = null
    }

    /** Closes [server] only: a newer sign-in may already be listening on its own. */
    private fun closeLoopback(server: ServerSocket) {
        runCatching { server.close() }
        if (loopback === server) loopback = null
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        /** After this page loads the link takes the user back to the app (the browser may block the automatic jump). */
        const val DONE_PAGE = "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
            "<title>Signed in</title></head><body style='font-family:sans-serif;text-align:center;padding:48px 24px'>" +
            "<h2>Signed in</h2><p>You can go back to Trydent Files.</p>" +
            "<p><a href='trydentfiles://oauth/done' style='font-size:1.2em'>Open Trydent Files</a></p>" +
            "<script>setTimeout(function(){location.href='trydentfiles://oauth/done'},400)</script></body></html>"
    }
}
