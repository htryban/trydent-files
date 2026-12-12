package com.trydent.files.core.net.smb

/**
 * Names Windows can't store (control characters, `" * : < > ? \ |`, a trailing space or period) are sent with
 * stand-in characters from Unicode's private-use area, the mapping macOS and Samba's catia/fruit modules use
 * ("Services for Mac"). A server that keeps names as given then holds them unchanged, and listings turn them
 * back into the real names. Without this a name like "Applications " came back from the server as something
 * else ("Applications", or a mangled 8.3 name), so a backup couldn't match it and a mirror removed it.
 */
internal object SmbNames {
    private const val SPECIAL = "\"*:<>?\\|"
    private const val TRAILING_SPACE = '\uF028'
    private const val TRAILING_DOT = '\uF029'

    /** One path component, as the server should store it. */
    fun encode(name: String): String {
        if (name.isEmpty() || name == "." || name == "..") return name
        val sb = StringBuilder(name.length)
        for (c in name) {
            sb.append(
                when {
                    c.code in 1..0x1F -> (0xF000 + c.code).toChar()
                    else -> SPECIAL.indexOf(c).let { if (it >= 0) (0xF020 + it).toChar() else c }
                }
            )
        }
        when (sb[sb.length - 1]) {
            ' ' -> sb.setCharAt(sb.length - 1, TRAILING_SPACE)
            '.' -> sb.setCharAt(sb.length - 1, TRAILING_DOT)
        }
        return sb.toString()
    }

    /** A name from the server, as it was meant. Leaves alone what [encode] would not have produced. */
    fun decode(name: String): String {
        if (name.none { it.code in 0xF001..0xF029 }) return name
        val sb = StringBuilder(name.length)
        name.forEachIndexed { i, c ->
            val last = i == name.length - 1
            sb.append(
                when (c.code) {
                    in 0xF001..0xF01F -> (c.code - 0xF000).toChar()
                    in 0xF020..0xF027 -> SPECIAL[c.code - 0xF020]
                    0xF028 -> if (last) ' ' else c
                    0xF029 -> if (last) '.' else c
                    else -> c
                }
            )
        }
        val out = sb.toString()
        // Only names that round-trip are decoded (a stray private-use character elsewhere stays as it is).
        return if (encode(out) == name) out else name
    }

    /** A share-relative path ('/'-separated) with each component encoded and '\\' between them. */
    fun encodePath(rel: String): String =
        if (rel.isEmpty()) rel else rel.split('/').joinToString("\\") { encode(it) }
}
