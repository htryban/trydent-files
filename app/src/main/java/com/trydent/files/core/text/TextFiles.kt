package com.trydent.files.core.text

import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.trydent.files.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Which files are text, and reading and writing them without changing what the user didn't touch. */
object TextFiles {
    /** Larger files are read in two steps: the start is shown as soon as it's in, then the rest. */
    const val EDIT_LIMIT = 1L shl 20
    /**
     * Above this a file is not put in one text field (laying out the whole text again on every keystroke:
     * ~60 KB types at ~125 ms a key; 150 KB stalled for seconds and dropped typed letters). It is read as a
     * list of lines and edited through a small window of them, so any size up to [VIEW_LIMIT] is editable.
     */
    const val FIELD_EDIT_LIMIT = 64L shl 10
    /**
     * Colored code and logs edit as a window above this: their spans make a whole-file field cost
     * about 200 ms a key at 60 KB on the phone, while the window stays near 25 ms at any size.
     */
    const val CODE_FIELD_EDIT_LIMIT = 8L shl 10

    /** Above this a file is edited through a window. Plain text and Markdown (which previews) keep the field longer. */
    fun fieldEditLimit(prose: Boolean): Long = if (prose) FIELD_EDIT_LIMIT else CODE_FIELD_EDIT_LIMIT
    /** The editing window reaches this many lines before and after the line it is centred on... */
    const val WINDOW_LINES = 30
    /**
     * ...and holds at most this many characters. Every key lays the whole window out again: on the
     * phone a 3.6 KB field took 24 ms a key, a 24 KB window 65-90 ms. 6 KB keeps typing near the floor.
     */
    const val WINDOW_CHARS = 6_000
    /** How much of a big file is decoded and shown before the rest is read. */
    private const val HEAD_BYTES = 256 * 1024
    /** Larger files don't open at all. */
    const val VIEW_LIMIT = 16L shl 20
    /** Files with no known type are read this far to tell text from binary. */
    private const val SNIFF_BYTES = 8192

    /** Opened in the editor on a tap. HTML and SVG are left to a browser or image app ("Open as text" still works). */
    private val extensions = setOf(
        "txt", "text", "md", "markdown", "mdown", "mkd", "rst", "adoc", "org", "tex", "log", "out",
        "sh", "bash", "zsh", "ksh", "fish", "rc", "profile", "bashrc", "zshrc", "env", "bat", "cmd", "ps1",
        "conf", "cfg", "cnf", "ini", "inf", "prop", "properties", "toml", "yml", "yaml", "json", "jsonc", "json5",
        "ndjson", "geojson", "webmanifest", "xml", "plist", "csv", "tsv", "sql", "diff", "patch", "srt", "vtt",
        "ass", "ssa", "lrc", "nfo", "m3u", "m3u8", "pls", "cue", "service", "rules", "desktop", "list", "lst",
        "gitignore", "gitattributes", "gitmodules", "editorconfig", "dockerignore", "npmrc", "lock",
        "kt", "kts", "java", "gradle", "groovy", "scala", "c", "h", "cc", "cpp", "cxx", "hpp", "hh", "m", "mm",
        "cs", "fs", "go", "rs", "swift", "dart", "py", "pyw", "pyi", "rb", "php", "pl", "pm", "lua", "r", "jl",
        "js", "mjs", "cjs", "jsx", "ts", "tsx", "vue", "svelte", "css", "scss", "sass", "less",
        "smali", "aidl", "pro", "cmake", "mk", "make", "ninja", "bzl", "proto", "graphql", "gql",
        "hs", "ex", "exs", "erl", "clj", "lisp", "el", "vim", "nix", "tf", "hcl", "asm", "s", "v", "sv", "vhd",
    )
    private val names = setOf(
        "makefile", "dockerfile", "containerfile", "license", "licence", "readme", "changelog", "authors",
        "contributors", "copying", "notice", "todo", "install", "version", "hosts", "fstab", "resolv.conf",
        "cmakelists.txt", "gemfile", "rakefile", "procfile", "vagrantfile", "jenkinsfile",
        ".bashrc", ".bash_profile", ".bash_aliases", ".profile", ".zshrc", ".zprofile", ".vimrc", ".inputrc",
        ".gitconfig", ".nanorc", ".tmux.conf", ".wgetrc", ".curlrc", ".mkshrc",
    )
    private val textMimes = setOf(
        "application/json", "application/xml", "application/x-sh", "application/x-shellscript",
        "application/javascript", "application/x-javascript", "application/sql", "application/x-yaml",
        "application/yaml", "application/toml", "application/x-subrip",
    )
    /** Never sniffed: known binary formats, whatever their contents begin with. */
    private val binary = setOf(
        "pdf", "zip", "jar", "apk", "apks", "aab", "dex", "so", "o", "a", "bin", "img", "iso", "dat", "db",
        "sqlite", "sqlite3", "realm", "mp3", "mp4", "mkv", "png", "jpg", "jpeg", "gif", "webp", "heic", "ttf",
        "otf", "woff", "woff2", "7z", "rar", "gz", "xz", "bz2", "zst", "tar", "doc", "docx", "xls", "xlsx", "ppt",
        "pptx", "odt", "epub", "class", "exe", "dll", "oat", "odex", "vdex", "art", "ko", "pb", "tflite",
    )

    /** A text file by its name or type: it opens in the editor straight away. */
    fun isText(item: FileItem): Boolean {
        if (item.isDirectory) return false
        val name = item.name.lowercase()
        val mime = item.mimeType
        return item.extension in extensions || name in names ||
            mime != null && (mime in textMimes || mime.startsWith("text/") && mime != "text/html")
    }

    /** Its type says nothing either way; small enough to look inside. */
    fun worthSniffing(item: FileItem): Boolean =
        !item.isDirectory && item.size <= EDIT_LIMIT && item.extension !in binary &&
            (item.mimeType == null || item.mimeType == "application/octet-stream")

    /** Reads the start of a file and says whether it looks like text. */
    suspend fun looksLikeText(fs: FileSystem, path: String): Boolean = withContext(Dispatchers.IO) {
        val head = fs.openInput(path).use { it.readUpTo(SNIFF_BYTES) }
        head.isEmpty() || decode(head, cut = head.size == SNIFF_BYTES) != null
    }

    private fun InputStream.readUpTo(n: Int): ByteArray {
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = read(buf, read, n - read)
            if (r < 0) break
            read += r
        }
        return buf.copyOf(read)
    }

    /** How a file's text was stored, so saving writes it back the same way. */
    /** [lossy]: some bytes weren't valid in [charset] and read as U+FFFD; saving would change them, so it isn't offered. */
    data class Encoding(val charset: Charset, val bom: Boolean, val crlf: Boolean, val lossy: Boolean = false) {
        val label: String
            get() = buildString {
                append(
                    when (charset) {
                        Charsets.UTF_8 -> "UTF-8"
                        Charsets.UTF_16LE -> "UTF-16 LE"
                        Charsets.UTF_16BE -> "UTF-16 BE"
                        Charsets.ISO_8859_1 -> "Latin-1"
                        else -> charset.name()
                    },
                )
                if (bom && charset == Charsets.UTF_8) append(" BOM")
            }
    }

    sealed interface Loaded {
        data class Text(val text: String, val encoding: Encoding, val size: Long, val modified: Long) : Loaded
        /** Not text: NUL bytes or no encoding fits. */
        data object Binary : Loaded
        data class TooLarge(val size: Long) : Loaded
    }

    /** The decoded text with plain "\n" line breaks, or null when the bytes don't read as text. */
    private fun decode(bytes: ByteArray, cut: Boolean = false): Pair<String, Encoding>? {
        fun bom(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
        val (charset, skip) = when {
            bom(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
            bom(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
            bom(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
            else -> null to 0
        }
        var used = charset ?: Charsets.UTF_8
        val raw = if (charset != null) {
            String(bytes, skip, bytes.size - skip, charset)
        } else {
            if (bytes.any { it == 0.toByte() }) return null
            strictUtf8(bytes, cut) ?: run {
                // Not UTF-8: Latin-1 reads any byte and writes it back unchanged, so editing is safe.
                // Mostly control characters means it's binary after all.
                used = Charsets.ISO_8859_1
                val text = String(bytes, Charsets.ISO_8859_1)
                val control = text.count { it < ' ' && it != '\n' && it != '\r' && it != '\t' && it != '\u000c' }
                if (control > text.length / 50 + 2) return null
                text
            }
        }
        val crlf = crlfWins(raw)
        val text = if (crlf) raw.replace("\r\n", "\n") else raw
        return text to Encoding(used, skip > 0, crlf)
    }

    /** Most line breaks are "\r\n" (Windows style). */
    private fun crlfWins(s: String): Boolean {
        var crlf = 0
        var lf = 0
        for (i in s.indices) if (s[i] == '\n') { if (i > 0 && s[i - 1] == '\r') crlf++ else lf++ }
        return crlf > 0 && crlf >= lf
    }

    /** [bytes] as UTF-8, or null if they aren't. [cut]: they end mid-file, maybe mid-character. */
    private fun strictUtf8(bytes: ByteArray, cut: Boolean): String? {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        var end = bytes.size
        if (cut) {
            // Drop a character the cut split in two.
            var i = end - 1
            var back = 0
            while (i >= 0 && back < 4 && (bytes[i].toInt() and 0xC0) == 0x80) { i--; back++ }
            if (i >= 0 && (bytes[i].toInt() and 0xC0) == 0xC0) end = i
        }
        return try {
            decoder.decode(ByteBuffer.wrap(bytes, 0, end)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    /**
     * Reads [item] as text. [force]: show it even if it looks binary (as Latin-1, so every byte shows).
     * [onHead]: for a file over [EDIT_LIMIT], called with its first part (whole lines) once that is decoded,
     * while the rest is still being read.
     */
    suspend fun load(
        fs: FileSystem,
        item: FileItem,
        force: Boolean = false,
        onHead: (suspend (Loaded.Text) -> Unit)? = null,
    ): Loaded = withContext(Dispatchers.IO) {
        if (item.size > VIEW_LIMIT) return@withContext Loaded.TooLarge(item.size)
        if (onHead != null && item.size > EDIT_LIMIT) loadInParts(fs, item, force, onHead) else loadWhole(fs, item, force)
    }

    private suspend fun loadWhole(fs: FileSystem, item: FileItem, force: Boolean): Loaded {
        val t0 = System.nanoTime()
        val out = ByteArrayOutputStream(item.size.coerceIn(0, VIEW_LIMIT).toInt().coerceAtLeast(32))
        fs.openInput(item.path).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                out.write(buf, 0, r)
                if (out.size() > VIEW_LIMIT) return Loaded.TooLarge(out.size().toLong())
            }
        }
        val bytes = out.toByteArray()
        val t1 = System.nanoTime()
        val decoded = decode(bytes)
            ?: if (force) String(bytes, Charsets.ISO_8859_1) to Encoding(Charsets.ISO_8859_1, false, false) else null
        textLoadLog { "read ${bytes.size} bytes ${ms(t0, t1)} ms, decode ${ms(t1, System.nanoTime())} ms" }
        return if (decoded == null) Loaded.Binary
        else Loaded.Text(decoded.first, decoded.second, bytes.size.toLong(), item.lastModified)
    }

    /**
     * A big file: the encoding is decided from its first [HEAD_BYTES], and the whole stream goes through
     * one decoder, so a character split by a read boundary is never broken. Binary is judged by the start only.
     */
    private suspend fun loadInParts(fs: FileSystem, item: FileItem, force: Boolean, onHead: suspend (Loaded.Text) -> Unit): Loaded {
        val t0 = System.nanoTime()
        fs.openInput(item.path).use { input ->
            val head = input.readUpTo(HEAD_BYTES)
            if (head.size < HEAD_BYTES) { // Shorter than its size said: nothing to split.
                val d = decode(head) ?: (if (force) String(head, Charsets.ISO_8859_1) to Encoding(Charsets.ISO_8859_1, false, false) else null)
                    ?: return Loaded.Binary
                return Loaded.Text(d.first, d.second, head.size.toLong(), item.lastModified)
            }
            val enc = decode(head, cut = true)?.second
                ?: if (force) Encoding(Charsets.ISO_8859_1, false, false) else return Loaded.Binary
            val skip = when {
                !enc.bom -> 0
                enc.charset == Charsets.UTF_8 -> 3
                else -> 2
            }
            val pump = Pump(enc.charset)
            pump.feed(head, skip, head.size - skip)
            val t1 = System.nanoTime()
            val cutAt = pump.text.lastIndexOf('\n') + 1
            if (cutAt > 0) {
                val part = pump.text.substring(0, cutAt)
                onHead(Loaded.Text(if (enc.crlf) part.replace("\r\n", "\n") else part, enc, item.size, item.lastModified))
            }
            textLoadLog { "head: read+decode ${HEAD_BYTES / 1024} KB ${ms(t0, t1)} ms, shown after ${ms(t0, System.nanoTime())} ms" }
            val t2 = System.nanoTime()
            var total = head.size.toLong()
            val buf = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val r = input.read(buf)
                if (r < 0) break
                total += r
                if (total > VIEW_LIMIT) return Loaded.TooLarge(total)
                pump.feed(buf, 0, r)
            }
            pump.finish()
            val raw = pump.text.toString()
            val text = if (enc.crlf) raw.replace("\r\n", "\n") else raw
            textLoadLog { "rest: read+decode ${total / 1024} KB total ${ms(t2, System.nanoTime())} ms${if (pump.lossy) ", bad bytes" else ""}" }
            return Loaded.Text(text, if (pump.lossy) enc.copy(lossy = true) else enc, total, item.lastModified)
        }
    }

    /** Bytes in, text out, through one [Charset] decoder (bad bytes become U+FFFD, and set [lossy]). */
    private class Pump(charset: Charset) {
        private val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        private val input = ByteBuffer.allocate(CHUNK)
        private val chars = CharBuffer.allocate(CHUNK)
        val text = StringBuilder()
        var lossy = false
            private set

        fun feed(bytes: ByteArray, offset: Int, length: Int) {
            var at = offset
            var left = length
            while (left > 0) {
                val n = minOf(left, input.remaining())
                input.put(bytes, at, n)
                at += n
                left -= n
                drain(false)
            }
        }

        fun finish() {
            drain(true)
            decoder.flush(chars)
            emit()
        }

        /** Decodes what's buffered; a character cut at the end waits for the next bytes. */
        private fun drain(end: Boolean) {
            input.flip()
            while (true) {
                val r = decoder.decode(input, chars, end)
                emit()
                when {
                    r.isOverflow -> continue
                    r.isError -> {
                        text.append('\uFFFD')
                        input.position(input.position() + r.length())
                        lossy = true
                    }
                    else -> break
                }
            }
            input.compact()
        }

        private fun emit() {
            chars.flip()
            text.append(chars)
            chars.clear()
        }

        private companion object { const val CHUNK = 64 * 1024 + 16 }
    }

    /** The bytes to write for [text]: its line breaks and encoding back the way the file had them. */
    fun encode(text: String, encoding: Encoding): ByteArray {
        val body = if (encoding.crlf) text.replace("\n", "\r\n") else text
        val bytes = body.toByteArray(encoding.charset)
        val bom = when {
            !encoding.bom -> ByteArray(0)
            encoding.charset == Charsets.UTF_8 -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
            encoding.charset == Charsets.UTF_16LE -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            encoding.charset == Charsets.UTF_16BE -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            else -> ByteArray(0)
        }
        return bom + bytes
    }

    /** [text] fits [encoding] (Latin-1 has no room for most of Unicode). */
    fun fits(text: String, encoding: Encoding): Boolean = encoding.charset.newEncoder().canEncode(text)

    /**
     * Writes [bytes] over the file in place, so it keeps its permissions, owner and SELinux label
     * (a script stays executable). Returns the file as it is after the write.
     */
    suspend fun save(fs: FileSystem, path: String, bytes: ByteArray): FileItem = withContext(Dispatchers.IO) {
        try {
            fs.openOutput(path).use { it.write(bytes) }
        } catch (e: FsException) {
            throw e
        } catch (e: Exception) {
            throw FsException(e.message ?: "Couldn't write the file", e)
        }
        fs.stat(path)
    }
}

private fun ms(from: Long, to: Long) = (to - from) / 1_000_000

/** Debug builds only: how long each phase of opening a text file took (`adb logcat -s TextLoad`). */
fun textLoadLog(message: () -> String) {
    if (BuildConfig.DEBUG) android.util.Log.d("TextLoad", message())
}
