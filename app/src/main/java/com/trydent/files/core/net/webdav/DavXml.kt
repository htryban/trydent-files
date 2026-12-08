package com.trydent.files.core.net.webdav

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** One item of a PROPFIND answer. [href] is as the server sent it. */
internal class DavEntry(var href: String = "") {
    var name: String? = null
    var size: Long = -1
    var modified: Long = 0
    var collection = false
    var type: String? = null
    var etag: String? = null
    var quotaFree: Long? = null
    var quotaUsed: Long? = null
    /** The server said the item isn't there (a 404 for the whole response). */
    var missing = false
}

/**
 * Reads a 207 Multi-Status body. Only properties in a propstat with a 2xx status count: Nextcloud and
 * ownCloud answer 404 for the ones they don't have, in a propstat of their own.
 */
internal object DavXml {
    fun parse(input: InputStream): List<DavEntry> {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(input, null)
        val out = ArrayList<DavEntry>()
        var cur: DavEntry? = null
        var stat: DavEntry? = null
        var inProp = false
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (p.name) {
                    "response" -> cur = DavEntry()
                    "propstat" -> stat = DavEntry()
                    "prop" -> inProp = true
                    "href" -> if (!inProp) { val t = text(p); if (cur != null && cur.href.isEmpty()) cur.href = t.trim() }
                    "status" -> {
                        val code = STATUS.find(text(p))?.groupValues?.get(1)?.toIntOrNull() ?: 200
                        val s = stat
                        if (s != null) { if (code !in 200..299) s.missing = true } else if (code == 404 || code == 410) cur?.missing = true
                    }
                    else -> if (inProp && stat != null) prop(p, stat)
                }
            } else if (event == XmlPullParser.END_TAG) {
                when (p.name) {
                    "prop" -> inProp = false
                    "propstat" -> {
                        val s = stat
                        if (s != null && !s.missing && cur != null) merge(cur, s)
                        stat = null
                    }
                    "response" -> { cur?.let { out += it }; cur = null }
                }
            }
            event = p.next()
        }
        return out
    }

    /** Reads a property whose start tag was just seen, through its end tag. */
    private fun prop(p: XmlPullParser, into: DavEntry) {
        when (p.name) {
            "displayname" -> into.name = text(p).trim().ifEmpty { null }
            "getcontentlength" -> into.size = text(p).trim().toLongOrNull() ?: -1
            "getlastmodified" -> into.modified = date(text(p).trim())
            "creationdate" -> if (into.modified == 0L) into.modified = date(text(p).trim())
            "getcontenttype" -> into.type = text(p).trim().substringBefore(';').ifEmpty { null }
            "getetag" -> into.etag = text(p).trim().trim('"').removePrefix("W/\"").ifEmpty { null }
            "quota-available-bytes" -> into.quotaFree = text(p).trim().toLongOrNull()
            "quota-used-bytes" -> into.quotaUsed = text(p).trim().toLongOrNull()
            "resourcetype" -> {
                var depth = 1
                while (depth > 0) {
                    when (p.next()) {
                        XmlPullParser.START_TAG -> { depth++; if (p.name == "collection") into.collection = true }
                        XmlPullParser.END_TAG -> depth--
                        XmlPullParser.END_DOCUMENT -> return
                    }
                }
            }
        }
    }

    private fun merge(to: DavEntry, from: DavEntry) {
        from.name?.let { to.name = it }
        if (from.size >= 0) to.size = from.size
        if (from.modified != 0L) to.modified = from.modified
        if (from.collection) to.collection = true
        from.type?.let { to.type = it }
        from.etag?.let { to.etag = it }
        from.quotaFree?.let { to.quotaFree = it }
        from.quotaUsed?.let { to.quotaUsed = it }
    }

    /** The text of the element whose start tag was just read, without nested elements; ends at its end tag. */
    private fun text(p: XmlPullParser): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (p.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (depth == 1) sb.append(p.text)
                XmlPullParser.END_DOCUMENT -> return sb.toString()
            }
        }
        return sb.toString()
    }

    /** HTTP dates ("Tue, 08 Dec 2026 07:38:33 GMT") and ISO 8601; 0 when unreadable. */
    private fun date(s: String): Long {
        if (s.isEmpty()) return 0
        return runCatching { ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }
            .getOrDefault(0)
    }

    private val STATUS = Regex("""\s(\d{3})(\s|$)""")
}
