package com.trydent.files.core.livelog

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.Writer

/** A saved snapshot: a .log file on shared storage that retention doesn't touch. */
data class SavedLog(
    val id: Long,
    val name: String,
    val path: String,
    val created: Long,
    val from: Long,
    val to: Long,
    val lines: Int,
    val bytes: Long,
)

data class StoreStats(val lines: Long, val bytes: Long, val oldest: Long, val newest: Long)

/**
 * The collected lines in `databases/livelogs.db`: one table of entries (indexed on time, package, level and
 * tag) with an FTS4 index over the message for text search, and a small table of saved snapshots.
 * All calls block; run them off the main thread.
 */
class LiveLogStore(context: Context) : SQLiteOpenHelper(context, "livelogs.db", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) {
        // Only takes effect on a new file: freed pages can then be given back after pruning.
        db.execSQL("PRAGMA auto_vacuum=INCREMENTAL")
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous=NORMAL")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY, t INTEGER NOT NULL, uid INTEGER NOT NULL, pkg TEXT NOT NULL, pid INTEGER NOT NULL, tid INTEGER NOT NULL, lvl INTEGER NOT NULL, tag TEXT NOT NULL, msg TEXT NOT NULL)")
        db.execSQL("CREATE INDEX entries_t ON entries(t)")
        db.execSQL("CREATE INDEX entries_pkg ON entries(pkg, id)")
        db.execSQL("CREATE INDEX entries_lvl ON entries(lvl, id)")
        db.execSQL("CREATE INDEX entries_tag ON entries(tag, id)")
        db.execSQL("CREATE VIRTUAL TABLE entries_fts USING fts4(content=\"entries\", msg)")
        db.execSQL("CREATE TRIGGER entries_ai AFTER INSERT ON entries BEGIN INSERT INTO entries_fts(docid, msg) VALUES(new.id, new.msg); END")
        db.execSQL("CREATE TRIGGER entries_bd BEFORE DELETE ON entries BEGIN DELETE FROM entries_fts WHERE docid=old.id; END")
        db.execSQL("CREATE TABLE saved(id INTEGER PRIMARY KEY, name TEXT NOT NULL, path TEXT NOT NULL, created INTEGER NOT NULL, from_t INTEGER NOT NULL, to_t INTEGER NOT NULL, lines INTEGER NOT NULL, bytes INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    /** Stores [entries] in one transaction; returns them with their ids. */
    fun insert(entries: List<LogEntry>): List<LogEntry> {
        if (entries.isEmpty()) return entries
        val db = writableDatabase
        val out = ArrayList<LogEntry>(entries.size)
        db.beginTransaction()
        try {
            val st = db.compileStatement("INSERT INTO entries(t, uid, pkg, pid, tid, lvl, tag, msg) VALUES(?,?,?,?,?,?,?,?)")
            for (e in entries) {
                st.bindLong(1, e.time); st.bindLong(2, e.uid.toLong()); st.bindString(3, e.pkg)
                st.bindLong(4, e.pid.toLong()); st.bindLong(5, e.tid.toLong()); st.bindLong(6, e.level.toLong())
                st.bindString(7, e.tag); st.bindString(8, e.msg)
                out += e.copy(id = st.executeInsert())
            }
            st.close()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return out
    }

    private class Where(val sql: String, val args: Array<String>)

    private fun where(f: LogFilter, beforeId: Long? = null, afterId: Long? = null): Where {
        val c = mutableListOf<String>()
        val a = mutableListOf<String>()
        if (beforeId != null) { c += "id < ?"; a += beforeId.toString() }
        if (afterId != null) { c += "id > ?"; a += afterId.toString() }
        if (f.since > 0) { c += "t >= ?"; a += f.since.toString() }
        if (f.until != Long.MAX_VALUE) { c += "t <= ?"; a += f.until.toString() }
        if (f.minLevel > LogLevels.V) { c += "lvl >= ?"; a += f.minLevel.toString() }
        if (f.pkgs.isNotEmpty()) { c += "pkg IN (${f.pkgs.joinToString(",") { "?" }})"; a += f.pkgs }
        if (f.tag.isNotEmpty()) {
            c += "tag LIKE ? ESCAPE '\\'"
            a += "%" + f.tag.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        ftsQuery(f.text)?.let { c += "id IN (SELECT docid FROM entries_fts WHERE entries_fts MATCH ?)"; a += it }
        return Where(if (c.isEmpty()) "1" else c.joinToString(" AND "), a.toTypedArray())
    }

    /** Every word of [text] as a prefix match: `foo bar` finds lines with a word starting foo and one starting bar. */
    private fun ftsQuery(text: String): String? {
        val words = text.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        return words.joinToString(" ") { "\"$it*\"" }
    }

    /** Newest first: up to [limit] lines that match, older than [beforeId] when given. */
    fun query(f: LogFilter, beforeId: Long? = null, limit: Int = 300): List<LogEntry> {
        val w = where(f, beforeId = beforeId)
        val out = ArrayList<LogEntry>()
        readableDatabase.rawQuery("SELECT id,t,uid,pkg,pid,tid,lvl,tag,msg FROM entries WHERE ${w.sql} ORDER BY id DESC LIMIT $limit", w.args).use { c ->
            while (c.moveToNext()) out += entry(c)
        }
        return out
    }

    private fun entry(c: android.database.Cursor) = LogEntry(
        c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3), c.getInt(4), c.getInt(5), c.getInt(6), c.getString(7), c.getString(8),
    )

    /** Oldest first, for export: every match is written to [out] with [format]; returns the count. */
    fun export(f: LogFilter, out: Writer, format: (LogEntry) -> String, maxLines: Int = 2_000_000): Int {
        var after = 0L
        var n = 0
        while (n < maxLines) {
            val w = where(f, afterId = after)
            var got = 0
            readableDatabase.rawQuery("SELECT id,t,uid,pkg,pid,tid,lvl,tag,msg FROM entries WHERE ${w.sql} ORDER BY id ASC LIMIT 2000", w.args).use { c ->
                while (c.moveToNext()) { val e = entry(c); out.write(format(e)); out.write("\n"); after = e.id; got++ }
            }
            n += got
            if (got < 2000) break
        }
        return n
    }

    /** First and last time among the lines that match (0 when none). */
    fun span(f: LogFilter): Pair<Long, Long> {
        val w = where(f)
        readableDatabase.rawQuery("SELECT MIN(t), MAX(t) FROM entries WHERE ${w.sql}", w.args).use { c ->
            return if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) to c.getLong(1) else 0L to 0L
        }
    }

    /** Lines are only ever deleted oldest first, so ids run unbroken: the count needs no scan. */
    fun stats(): StoreStats {
        val db = readableDatabase
        var lines = 0L; var oldest = 0L; var newest = 0L
        db.rawQuery("SELECT MIN(id), MAX(id), MIN(t), MAX(t) FROM entries", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) { lines = c.getLong(1) - c.getLong(0) + 1; oldest = c.getLong(2); newest = c.getLong(3) }
        }
        return StoreStats(lines, usedBytes(), oldest, newest)
    }

    fun lastTime(): Long = readableDatabase.rawQuery("SELECT MAX(t) FROM entries", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    private fun usedBytes(): Long {
        val db = readableDatabase
        fun pragma(name: String) = db.rawQuery("PRAGMA $name", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        return (pragma("page_count") - pragma("freelist_count")) * pragma("page_size")
    }

    /** Package names with lines stored, most lines first (for the app filter). */
    fun packages(): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery("SELECT pkg FROM entries WHERE id > (SELECT MAX(id) - 200000 FROM entries) GROUP BY pkg ORDER BY COUNT(*) DESC", null).use { while (it.moveToNext()) out += it.getString(0) }
        return out
    }

    /** Deletes the oldest lines until nothing is older than [maxAgeMs] and the data is under [maxBytes]. */
    fun prune(maxBytes: Long, maxAgeMs: Long): Int {
        val db = writableDatabase
        var removed = 0
        removed += db.delete("entries", "t < ?", arrayOf((System.currentTimeMillis() - maxAgeMs).toString()))
        var rounds = 0
        while (usedBytes() > maxBytes && rounds++ < 20) {
            val s = stats()
            if (s.lines <= 1) break
            // A tenth of what's left, oldest first, then look again (the index's pages go with the rows).
            val cut = db.rawQuery("SELECT MIN(id) + ? FROM entries", arrayOf((s.lines / 10).coerceAtLeast(1).toString())).use { if (it.moveToFirst()) it.getLong(0) else 0L }
            removed += db.delete("entries", "id < ?", arrayOf(cut.toString()))
        }
        if (removed > 0) {
            db.execSQL("INSERT INTO entries_fts(entries_fts) VALUES('optimize')")
            giveBackSpace(db)
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
        return removed
    }

    /** Returns freed pages to the file system. It answers with a row per page, which execSQL refuses; counting them runs it to the end. */
    private fun giveBackSpace(db: SQLiteDatabase) { db.rawQuery("PRAGMA incremental_vacuum", null).use { it.count } }

    fun clear() {
        val db = writableDatabase
        db.delete("entries", null, null)
        db.execSQL("INSERT INTO entries_fts(entries_fts) VALUES('rebuild')")
        giveBackSpace(db)
    }

    // ---- Saved snapshots ----

    fun saved(): List<SavedLog> {
        val out = ArrayList<SavedLog>()
        readableDatabase.rawQuery("SELECT id,name,path,created,from_t,to_t,lines,bytes FROM saved ORDER BY created DESC", null).use { c ->
            while (c.moveToNext()) out += SavedLog(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getLong(5), c.getInt(6), c.getLong(7))
        }
        return out
    }

    fun addSaved(s: SavedLog): Long = writableDatabase.insert("saved", null, ContentValues().apply {
        put("name", s.name); put("path", s.path); put("created", s.created); put("from_t", s.from); put("to_t", s.to)
        put("lines", s.lines); put("bytes", s.bytes)
    })

    fun deleteSaved(id: Long) { writableDatabase.delete("saved", "id = ?", arrayOf(id.toString())) }
}
