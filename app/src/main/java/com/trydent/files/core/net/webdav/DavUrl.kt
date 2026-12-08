package com.trydent.files.core.net.webdav

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A WebDAV address split into what a connection stores. */
data class DavAddress(val https: Boolean, val host: String, val port: Int, val basePath: String)

object DavUrl {
    /**
     * Reads what a person types: "nas.local:5006/dav", "https://cloud.example.com/remote.php/dav/files/me",
     * "http://192.168.1.5:8080". Without a scheme it's https://. Null if it isn't an address.
     */
    fun parse(input: String): DavAddress? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val withScheme = if ("://" in text) text else "https://$text"
        val url = withScheme.toHttpUrlOrNull() ?: return null
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        return DavAddress(url.isHttps, url.host, url.port, if (segments.isEmpty()) "" else "/" + segments.joinToString("/"))
    }

    /** The address as it's shown in the sheet: default ports are left out. */
    fun format(https: Boolean, host: String, port: Int, basePath: String): String {
        val shown = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        val default = if (https) 443 else 80
        return (if (https) "https://" else "http://") + shown + (if (port != default) ":$port" else "") + basePath
    }

    /** The server's root URL for a connection's parts; the path segments are percent-encoded. */
    fun base(https: Boolean, host: String, port: Int, basePath: String): HttpUrl {
        val b = HttpUrl.Builder().scheme(if (https) "https" else "http").host(host).port(port)
        basePath.split('/').filter { it.isNotEmpty() }.forEach { b.addPathSegment(it) }
        return b.build()
    }
}
