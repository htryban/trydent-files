#!/usr/bin/env python3
"""Make a new platform android.jar readable by Debian's older aapt2 (14~beta1).

API 35+ platform jars store resources.arsc type chunks with FLAG_OFFSET16
(16-bit entry offsets). Older aapt2 reads them as 32-bit offsets and fails
with "RES_TABLE_TYPE_TYPE entry offsets overlap actual entry data".
It also can't read FLAG_COMPACT entries (API 34+). This rewrites every type
chunk in the classic layout: dense 32-bit offset table (sparse and offset16
tables expanded) and compact entries expanded to ResTable_entry + Res_value.
Values, keys and the string pools are unchanged.

usage: patch_arsc.py <in android.jar> <out android.jar>
"""
import struct, sys, zipfile

RES_TABLE = 0x0002
RES_TABLE_PACKAGE = 0x0200
RES_TABLE_TYPE = 0x0201
RES_TABLE_TYPE_SPEC = 0x0202
FLAG_SPARSE = 0x01
FLAG_OFFSET16 = 0x02
ENTRY_FLAG_COMPACT = 0x0008
NO_ENTRY32 = 0xFFFFFFFF

stats = {"offset16": 0, "sparse": 0, "compact": 0}


def chunk_hdr(buf, off):
    return struct.unpack_from("<HHI", buf, off)


def children(buf, start, end):
    off = start
    while off < end:
        t, hs, size = chunk_hdr(buf, off)
        yield off, t, hs, size
        off += size


def rebuild_container(buf, off, rewrite_child):
    t, hs, size = chunk_hdr(buf, off)
    header = bytearray(buf[off:off + hs])
    body = bytearray()
    for coff, ct, chs, csize in children(buf, off + hs, off + size):
        body += rewrite_child(buf, coff, ct, csize)
    struct.pack_into("<I", header, 4, hs + len(body))
    return bytes(header) + bytes(body)


def expand_entry(data, eoff):
    """Return classic bytes for the entry at eoff (relative to data)."""
    size, flags = struct.unpack_from("<HH", data, eoff)
    if flags & ENTRY_FLAG_COMPACT:
        key = size  # compact: first u16 is the key index
        dtype = flags >> 8
        val = struct.unpack_from("<I", data, eoff + 4)[0]
        stats["compact"] += 1
        return struct.pack("<HHI", 8, flags & 0x00F7 & 0xFF, key) + struct.pack("<HBBI", 8, 0, dtype, val)
    # classic entry: header `size` bytes, then a Res_value (simple) or map entries (complex)
    if flags & 0x0001:  # FLAG_COMPLEX: ResTable_map_entry (size 16) + count * ResTable_map(12)
        count = struct.unpack_from("<I", data, eoff + 12)[0]
        total = size + count * 12
    else:
        vsize = struct.unpack_from("<H", data, eoff + size)[0]
        total = size + vsize
    return bytes(data[eoff:eoff + total])


def rewrite_type(buf, off, size, spec_counts):
    """Re-emit a type chunk as dense, 32-bit offsets, classic (non-compact) entries."""
    t, hs, _ = chunk_hdr(buf, off)
    tid, flags, _res, count, estart = struct.unpack_from("<BBHII", buf, off + 8)
    chunk = buf[off:off + size]
    data = chunk[estart:]
    if flags & FLAG_SPARSE:
        dense = [NO_ENTRY32] * spec_counts[tid]
        for i in range(count):
            idx, o4 = struct.unpack_from("<HH", chunk, hs + 4 * i)
            dense[idx] = o4 * 4
        offs = dense
        stats["sparse"] += 1
    elif flags & FLAG_OFFSET16:
        offs = [struct.unpack_from("<H", chunk, hs + 2 * i)[0] for i in range(count)]
        offs = [NO_ENTRY32 if o == 0xFFFF else o * 4 for o in offs]
        stats["offset16"] += 1
    else:
        offs = list(struct.unpack_from("<%dI" % count, chunk, hs))
    new_data = bytearray()
    new_offs = []
    for o in offs:
        if o == NO_ENTRY32:
            new_offs.append(o)
            continue
        new_offs.append(len(new_data))
        new_data += expand_entry(data, o)
    n = len(new_offs)
    header = bytearray(chunk[:hs])
    header[9] = flags & ~(FLAG_OFFSET16 | FLAG_SPARSE) & 0xFF
    struct.pack_into("<I", header, 12, n)
    struct.pack_into("<I", header, 16, hs + 4 * n)
    body = struct.pack("<%dI" % n, *new_offs) + bytes(new_data)
    struct.pack_into("<I", header, 4, hs + len(body))
    return bytes(header) + body


def patch_arsc(buf):
    t, hs, size = chunk_hdr(buf, 0)
    assert t == RES_TABLE, "not a resource table"

    def package(b, poff):
        spec_counts = {}

        def pkg_child(b, coff, ct, csize):
            if ct == RES_TABLE_TYPE_SPEC:
                tid = b[coff + 8]
                spec_counts[tid] = struct.unpack_from("<I", b, coff + 12)[0]
            if ct == RES_TABLE_TYPE:
                return rewrite_type(b, coff, csize, spec_counts)
            return bytes(b[coff:coff + csize])

        return rebuild_container(b, poff, pkg_child)

    def table_child(b, coff, ct, csize):
        if ct == RES_TABLE_PACKAGE:
            return package(b, coff)
        return bytes(b[coff:coff + csize])

    return rebuild_container(buf, 0, table_child)


def main():
    src, dst = sys.argv[1], sys.argv[2]
    with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w") as zout:
        for info in zin.infolist():
            data = zin.read(info.filename)
            if info.filename == "resources.arsc":
                data = patch_arsc(data)
                info.compress_type = zipfile.ZIP_STORED
            zout.writestr(info, data)
    print("patched: %(offset16)d offset16 + %(sparse)d sparse type chunks made dense, %(compact)d compact entries expanded" % stats)


if __name__ == "__main__":
    main()
