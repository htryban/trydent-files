package com.trydent.files.core.modzip

import com.trydent.files.core.root.ModuleFeature
import org.tukaani.xz.LZMA2InputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipFile

/** What a zip says about the module inside it. */
internal class ModuleZipContents(
    val props: Map<String, String>?,
    val features: Set<ModuleFeature>,
    /** Why [props] is null although the zip has a module.prop. */
    val error: String?,
)

/**
 * Reads module.prop from the top of a zip: the file every Magisk, KernelSU and APatch module
 * carries. Some modules (LSPosed) pack entries with XZ (zip method 95); the platform's zip reader
 * won't open such a zip at all, so those are read here from the zip's central directory.
 */
internal object ModuleProp {
    private const val MAX_PROP_BYTES = 64 * 1024
    private const val STORED = 0
    private const val DEFLATED = 8
    private const val XZ = 95

    /** Null when [file] isn't a module zip (no module.prop at its top, or not a zip at all). */
    fun read(file: File): ModuleZipContents? {
        val zip = try { ZipFile(file) } catch (_: Exception) { return readRaw(file) }
        return zip.use {
            val entry = zip.getEntry("module.prop")?.takeIf { !it.isDirectory } ?: return null
            val features = features(zip.entries().asSequence().map { it.name })
            try {
                ModuleZipContents(parse(zip.getInputStream(entry).use(::readBounded)), features, null)
            } catch (e: Exception) {
                ModuleZipContents(null, features, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** module.prop is `key=value` lines, read the way the root managers read it. */
    fun parse(bytes: ByteArray): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        String(bytes, Charsets.UTF_8).removePrefix("﻿").lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@forEach
            val eq = t.indexOf('=')
            if (eq > 0) out.putIfAbsent(t.substring(0, eq).trim(), t.substring(eq + 1).trim())
        }
        return out
    }

    private fun features(entryNames: Sequence<String>): Set<ModuleFeature> {
        val names = HashSet<String>()
        val dirs = HashSet<String>()
        for (raw in entryNames) {
            val n = raw.trimStart('/')
            val slash = n.indexOf('/')
            if (slash < 0) names += n else dirs += n.substring(0, slash + 1)
        }
        return buildSet {
            if ("webroot/" in dirs) add(ModuleFeature.WebUI)
            if ("action.sh" in names) add(ModuleFeature.Action)
            if ("zygisk/" in dirs) add(ModuleFeature.Zygisk)
            if (names.any { it in BOOT_SCRIPTS }) add(ModuleFeature.BootScripts)
            if (dirs.any { it in PARTITIONS }) add(ModuleFeature.SystemFiles)
            if ("sepolicy.rule" in names) add(ModuleFeature.SePolicy)
            if ("system.prop" in names) add(ModuleFeature.Props)
            if ("skip_mount" in names) add(ModuleFeature.SkipMount)
        }
    }

    private fun readBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > MAX_PROP_BYTES) throw IOException("module.prop is too big")
        }
    }

    // ---- zips the platform won't open ----

    private class Entry(val name: String, val method: Int, val compressedSize: Long, val size: Long, val crc: Long, val localOffset: Long)

    private fun readRaw(file: File): ModuleZipContents? = try {
        RandomAccessFile(file, "r").use { raf ->
            val entries = centralDirectory(raf) ?: return null
            val prop = entries.firstOrNull { it.name == "module.prop" } ?: return null
            val features = features(entries.asSequence().map { it.name })
            try {
                ModuleZipContents(parse(unpack(raf, prop)), features, null)
            } catch (e: Exception) {
                ModuleZipContents(null, features, e.message ?: e.javaClass.simpleName)
            }
        }
    } catch (_: Exception) {
        null
    }

    /** The entries listed in the zip's central directory; null if it isn't a zip this can read. */
    private fun centralDirectory(raf: RandomAccessFile): List<Entry>? {
        val len = raf.length()
        if (len < 22) return null
        val tailLen = minOf(len, 22L + 0xffff).toInt()
        val tail = ByteArray(tailLen)
        raf.seek(len - tailLen)
        raf.readFully(tail)
        val eocd = (tailLen - 22 downTo 0).firstOrNull { le32(tail, it) == 0x06054b50L } ?: return null
        val cdSize = le32(tail, eocd + 12)
        val cdOffset = le32(tail, eocd + 16)
        // Zip64 archives (over 4 GB) aren't module zips.
        if (cdOffset == 0xffffffffL || cdSize > 32L * 1024 * 1024 || cdOffset + cdSize > len) return null
        val cd = ByteArray(cdSize.toInt())
        raf.seek(cdOffset)
        raf.readFully(cd)
        val out = ArrayList<Entry>()
        var p = 0
        while (p + 46 <= cd.size && le32(cd, p) == 0x02014b50L) {
            val n = le16(cd, p + 28)
            val m = le16(cd, p + 30)
            val k = le16(cd, p + 32)
            if (p + 46 + n > cd.size) break
            out += Entry(
                name = String(cd, p + 46, n, Charsets.UTF_8),
                method = le16(cd, p + 10),
                compressedSize = le32(cd, p + 20),
                size = le32(cd, p + 24),
                crc = le32(cd, p + 16),
                localOffset = le32(cd, p + 42),
            )
            p += 46 + n + m + k
        }
        return out
    }

    private fun unpack(raf: RandomAccessFile, e: Entry): ByteArray {
        if (e.size > MAX_PROP_BYTES || e.compressedSize > MAX_PROP_BYTES * 4L) throw IOException("module.prop is too big")
        val h = ByteArray(30)
        raf.seek(e.localOffset)
        raf.readFully(h)
        if (le32(h, 0) != 0x04034b50L) throw IOException("Damaged zip entry")
        val data = ByteArray(e.compressedSize.toInt())
        raf.seek(e.localOffset + 30 + le16(h, 26) + le16(h, 28))
        raf.readFully(data)
        val out = when (e.method) {
            STORED -> data
            DEFLATED -> InflaterInputStream(ByteArrayInputStream(data), Inflater(true)).use(::readBounded)
            XZ -> unpackXz(data, e.size.toInt())
            else -> throw IOException("module.prop is packed with a method that can't be read (${e.method})")
        }
        if (out.size.toLong() != e.size) throw IOException("module.prop didn't unpack fully")
        if (CRC32().apply { update(out) }.value != e.crc) throw IOException("module.prop is damaged")
        return out
    }

    /**
     * Decodes an XZ stream's LZMA2 data with a dictionary no bigger than its output: the XZ
     * header may ask for 64 MiB to unpack a few hundred bytes, but LZMA2 can't refer back further
     * than what it has written. The caller checks the result against the zip's CRC-32.
     */
    private fun unpackXz(data: ByteArray, size: Int): ByteArray {
        val stream = ByteArrayInputStream(data)
        // Stream header: magic, flags, CRC32.
        val header = ByteArray(12)
        if (stream.read(header) != 12 || !header.copyOfRange(0, 6).contentEquals(XZ_MAGIC)) throw IOException("Not an XZ stream")
        // Block header: its size, flags, optional sizes, then the filter chain.
        val sizeByte = stream.read()
        if (sizeByte <= 0) throw IOException("Unexpected XZ layout")
        val block = ByteArray((sizeByte + 1) * 4 - 1)
        if (stream.read(block) != block.size) throw IOException("Truncated XZ block")
        val flags = block[0].toInt() and 0xff
        if (flags and 0x03 != 0) throw IOException("XZ filter chain isn't plain LZMA2")
        var p = 1
        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                if (p >= block.size) throw IOException("Bad XZ block header")
                val b = block[p++].toInt() and 0xff
                v = v or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return v
                shift += 7
                if (shift > 63) throw IOException("Bad XZ number")
            }
        }
        if (flags and 0x40 != 0) varint()
        if (flags and 0x80 != 0) varint()
        if (varint() != 0x21L || varint() != 1L) throw IOException("XZ filter isn't LZMA2")
        val dict = maxOf(LZMA2InputStream.DICT_SIZE_MIN, size)
        return LZMA2InputStream(stream, dict).use(::readBounded)
    }

    private fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)
    private fun le32(b: ByteArray, i: Int) = (le16(b, i).toLong()) or (le16(b, i + 2).toLong() shl 16)

    private val XZ_MAGIC = byteArrayOf(0xFD.toByte(), '7'.code.toByte(), 'z'.code.toByte(), 'X'.code.toByte(), 'Z'.code.toByte(), 0)
    private val BOOT_SCRIPTS = setOf("service.sh", "post-fs-data.sh", "post-mount.sh", "boot-completed.sh")
    private val PARTITIONS = setOf("system/", "vendor/", "product/", "system_ext/", "odm/")
}
