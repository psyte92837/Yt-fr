/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.io.File

/**
 * The base of "Translations": projects with their sources, videos and the topics of the authors (full-text index), the
 * history of translations and the journal. Every call reads the disk: worker thread.
 */
object TransDb {
    data class Project(val id: Long, val title: String, val note: String, val at: Long, val sources: Int = 0, val videos: Int = 0, val topics: Int = 0)

    /** [state] of a source: what is known about its channel. */
    const val S_NEW = 0
    const val S_FOUND = 1
    /** A channel was found, but its name differs: the person checks it. */
    const val S_UNSURE = 2
    const val S_NONE = 3
    const val S_ERROR = 4

    data class Source(val id: Long, val project: Long, val name: String, val url: String, val topic: String, val lang: String, val note: String,
                      val state: Int, val found: String, val videos: Int, val topics: Int)

    const val V_NEW = 0
    const val V_TOPICS = 1
    const val V_EMPTY = 2
    const val V_ERROR = 3

    data class Vid(val id: Long, val source: Long, val vid: String, val title: String, val channel: String, val durMs: Long, val state: Int, val topics: Int) {
        val url get() = "https://www.youtube.com/watch?v=$vid"
    }

    data class Plist(val id: Long, val source: Long, val title: String, val url: String, val count: Long, val loaded: Int)

    /** A topic of a video. [auto] — chapters of YouTube itself, not a list in the description. */
    data class Hit(val id: Long, val video: Long, val vid: String, val videoTitle: String, val channel: String, val fromMs: Long, val toMs: Long, val title: String, val auto: Boolean) {
        val url get() = "https://www.youtube.com/watch?v=$vid"
    }

    const val W_WAIT = 0
    const val W_RUN = 1
    const val W_DONE = 2
    const val W_ERROR = 3
    const val W_STOPPED = 4

    /** One translation: a file to make, being made or done. */
    data class Work(
        val id: Long, val batch: Long, val url: String, val title: String, val cuts: List<TCut>, val opt: Dub.Opt, val state: Int, val message: String,
        val uri: String, val name: String, val live: Boolean, val bytes: Long, val durMs: Long, val subs: String, val spans: List<TSpan>, val at: Long,
        /** What the quick editor put in the file ("" — the translation made it itself), and its changes not yet made into a file. */
        val made: String = "", val draft: String = ""
    ) {
        /** What is in the file now. */
        val edit: TEdit get() = TEdit.from(made) ?: TEdit.of(id, opt)
        /** Something is drawn into its picture, so it cannot be the start of another one. */
        val drawn: Boolean get() = video && edit.let { (it.subs && subs.length > 2) || it.areas.isNotEmpty() }
        val video get() = opt.video
        val vid get() = YtQuery.videoIdFromUrl(url).orEmpty()
        val head get() = when {
            cuts.isEmpty() -> title.ifBlank { name.ifBlank { url } }
            cuts.size == 1 -> cuts[0].title
            else -> cuts[0].title + t(" и ещё ${cuts.size - 1}", " and ${cuts.size - 1} more")
        }
    }

    data class Line(val at: Long, val work: Long, val bad: Boolean, val text: String)

    private const val LOG_KEEP = 3000

    private const val META = "CREATE TABLE meta(vid TEXT PRIMARY KEY, json TEXT NOT NULL)"
    private const val PROMO = "CREATE TABLE promo(work INTEGER NOT NULL, lang TEXT NOT NULL, json TEXT NOT NULL, PRIMARY KEY(work, lang))"

    private const val JOB = "CREATE TABLE job(id INTEGER PRIMARY KEY AUTOINCREMENT, json TEXT NOT NULL, finding INTEGER NOT NULL DEFAULT 0, message TEXT NOT NULL DEFAULT '', at INTEGER NOT NULL, last INTEGER NOT NULL DEFAULT 0, tries INTEGER NOT NULL DEFAULT 0)"
    /** work: 0 — waits for a choice, -1 — not wanted. */
    private const val JOB_VIDEO = "CREATE TABLE job_video(job INTEGER NOT NULL REFERENCES job(id) ON DELETE CASCADE, vid TEXT NOT NULL, title TEXT NOT NULL, channel TEXT NOT NULL, views INTEGER NOT NULL, sec INTEGER NOT NULL, up INTEGER NOT NULL, speed INTEGER NOT NULL, work INTEGER NOT NULL DEFAULT 0, comments INTEGER NOT NULL DEFAULT -1, PRIMARY KEY(job, vid))"

    /** Every video ever voiced over, by the language: stays when the file and the history are deleted. [gone] — the person lets it be made again. */
    private const val VOICED = "CREATE TABLE voiced(vid TEXT NOT NULL, lang TEXT NOT NULL, title TEXT NOT NULL, channel TEXT NOT NULL, sec INTEGER NOT NULL, at INTEGER NOT NULL, gone INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(vid, lang))"

    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx, File(Store.root, Store.DB_FILE).absolutePath, null, 6) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.setForeignKeyConstraintsEnabled(true)
        }

        override fun onCreate(db: SQLiteDatabase) {
            listOf(
                "CREATE TABLE project(id INTEGER PRIMARY KEY, title TEXT NOT NULL, note TEXT NOT NULL, at INTEGER NOT NULL)",
                "CREATE TABLE source(id INTEGER PRIMARY KEY, project INTEGER NOT NULL REFERENCES project(id) ON DELETE CASCADE, name TEXT NOT NULL, url TEXT NOT NULL, topic TEXT NOT NULL, lang TEXT NOT NULL, guests INTEGER NOT NULL, note TEXT NOT NULL, state INTEGER NOT NULL DEFAULT 0, found TEXT NOT NULL DEFAULT '')",
                "CREATE INDEX source_project ON source(project)",
                "CREATE TABLE plist(id INTEGER PRIMARY KEY, source INTEGER NOT NULL REFERENCES source(id) ON DELETE CASCADE, title TEXT NOT NULL, url TEXT NOT NULL, n INTEGER NOT NULL, UNIQUE(source, url))",
                "CREATE TABLE video(id INTEGER PRIMARY KEY, project INTEGER NOT NULL REFERENCES project(id) ON DELETE CASCADE, source INTEGER NOT NULL REFERENCES source(id) ON DELETE CASCADE, vid TEXT NOT NULL, title TEXT NOT NULL, channel TEXT NOT NULL, dur INTEGER NOT NULL, state INTEGER NOT NULL DEFAULT 0, UNIQUE(project, vid))",
                "CREATE INDEX video_source ON video(source)",
                "CREATE TABLE plist_video(plist INTEGER NOT NULL REFERENCES plist(id) ON DELETE CASCADE, video INTEGER NOT NULL REFERENCES video(id) ON DELETE CASCADE, PRIMARY KEY(plist, video))",
                "CREATE TABLE topic(id INTEGER PRIMARY KEY, video INTEGER NOT NULL REFERENCES video(id) ON DELETE CASCADE, a INTEGER NOT NULL, b INTEGER NOT NULL, title TEXT NOT NULL, auto INTEGER NOT NULL)",
                "CREATE INDEX topic_video ON topic(video)",
                "CREATE VIRTUAL TABLE topic_fts USING fts4(title, tokenize=unicode61)",
                "CREATE TRIGGER topic_gone BEFORE DELETE ON topic BEGIN DELETE FROM topic_fts WHERE docid = old.id; END",
                "CREATE TABLE work(id INTEGER PRIMARY KEY, batch INTEGER NOT NULL, url TEXT NOT NULL, title TEXT NOT NULL, cuts TEXT NOT NULL, opt TEXT NOT NULL, state INTEGER NOT NULL, message TEXT NOT NULL DEFAULT '', uri TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '', live INTEGER NOT NULL DEFAULT 0, bytes INTEGER NOT NULL DEFAULT 0, dur INTEGER NOT NULL DEFAULT 0, subs TEXT NOT NULL DEFAULT '', spans TEXT NOT NULL DEFAULT '', at INTEGER NOT NULL, made TEXT NOT NULL DEFAULT '', draft TEXT NOT NULL DEFAULT '')",
                META,
                PROMO,
                JOB,
                JOB_VIDEO,
                VOICED,
                "CREATE TABLE log(id INTEGER PRIMARY KEY, at INTEGER NOT NULL, work INTEGER NOT NULL, bad INTEGER NOT NULL, text TEXT NOT NULL)"
            ).forEach(db::execSQL)
        }

        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
            if (old < 4) {
                db.execSQL(JOB)
                db.execSQL(JOB_VIDEO)
            }
            if (old < 6) db.execSQL(VOICED)
            if (old == 4) db.execSQL("ALTER TABLE job_video ADD COLUMN comments INTEGER NOT NULL DEFAULT -1")
            if (old < 3) {
                db.execSQL(META)
                db.execSQL(PROMO)
            }
            if (old < 2) {
                db.execSQL("ALTER TABLE work ADD COLUMN made TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE work ADD COLUMN draft TEXT NOT NULL DEFAULT ''")
                // the first version of the editor did not write down that it had drawn the subtitles in
                db.execSQL("UPDATE work SET opt = replace(opt, '\"burn\":false', '\"burn\":true') WHERE batch = 0 AND state = $W_DONE AND name LIKE '%\\_sub%' ESCAPE '\\'")
            }
        }
    }

    @Volatile private var open: SQLiteDatabase? = null
    private val gate = Any()

    /** The base; on the first use in a process takes over the old list of files and marks what a killed app left unfinished. */
    private val db: SQLiteDatabase get() = open ?: synchronized(gate) { open ?: start().also { open = it } }

    /** A copy of the data of Lumen must not catch the base in the middle of a change, and a restored one replaces a closed file. */
    private fun guard(close: Boolean, f: () -> Unit) = synchronized(gate) {
        val d = open
        if (!close && d != null) d.tx { f() } else {
            d?.close()
            open = null
            f()
        }
    }

    private fun start(): SQLiteDatabase {
        Store.dbGuard = ::guard
        return Helper(Lumen.app).writableDatabase.also { d ->
            d.disableWriteAheadLogging()
            // after a restore the base is opened again while translations may be going on
            if (DubJob.running().isEmpty()) {
                // what the closed app was at goes on by itself; the one it was closed at three times is the reason itself
                d.execSQL("UPDATE work SET state = $W_ERROR, message = ? WHERE state = $W_RUN AND message LIKE '↻↻%'", arrayOf(t("Прервано: приложение закрывалось на этом видео", "Interrupted: the app was closed at this video")))
                d.execSQL("UPDATE work SET state = $W_WAIT, message = CASE WHEN message LIKE '↻%' THEN message ELSE '' END || '↻' WHERE state = $W_RUN")
                Lumen.ui { TransJobs.resume(Lumen.app) }
            }
            runCatching { takeOld(d) }.onFailure { L.w("trans", "old list: ${it.message}") }
            runCatching { fillVoiced(d) }.onFailure { L.w("trans", "voiced: ${it.message}") }
        }
    }

    /** What was made before the table of the voiced, or by another section, is taken in; what is there already stays as it is. */
    private fun fillVoiced(d: SQLiteDatabase) = d.tx {
        rawQuery("SELECT url, opt, title, dur, at FROM work WHERE state = $W_DONE ORDER BY id", null).use { c ->
            while (c.moveToNext()) voiced(YtQuery.videoIdFromUrl(c.getString(0)) ?: continue, Dub.optOf(c.getString(1)).target, c.getString(2), c.getLong(3) / 1000, c.getLong(4), SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    private fun SQLiteDatabase.voiced(vid: String, lang: String, title: String, sec: Long, at: Long, conflict: Int) {
        val channel = rawQuery("SELECT json FROM meta WHERE vid = ?", arrayOf(vid)).use { if (it.moveToFirst()) TMeta.from(it.getString(0))?.channel else null }.orEmpty()
        insertWithOnConflict("voiced", null, values("vid" to vid, "lang" to lang, "title" to title, "channel" to channel, "sec" to sec, "at" to at), conflict)
    }

    private fun takeOld(d: SQLiteDatabase) {
        val f = File(File(Store.root, "dub"), "done.json")
        if (!f.exists()) return
        val a = org.json.JSONObject(f.readText()).optJSONArray("items") ?: JSONArray()
        d.tx {
            for (i in a.length() - 1 downTo 0) {
                val o = a.optJSONObject(i) ?: continue
                if (o.optString("uri").isEmpty()) continue
                insert("work", null, values("batch" to 0L, "url" to o.optString("url"), "title" to o.optString("title"), "cuts" to "[]",
                    "opt" to Dub.optJson(Dub.Opt(target = o.optString("target", "ru"), video = o.optBoolean("video", true))), "state" to W_DONE, "uri" to o.optString("uri"),
                    "name" to o.optString("name"), "live" to o.optBoolean("live"), "bytes" to o.optLong("bytes"), "at" to o.optLong("at")))
            }
        }
        f.renameTo(File(f.parentFile, "done.old.json"))
    }

    // ---------- small helpers ----------

    private fun values(vararg p: Pair<String, Any>) = ContentValues().apply {
        for ((k, v) in p) when (v) {
            is Int -> put(k, v)
            is Long -> put(k, v)
            is Boolean -> put(k, if (v) 1 else 0)
            else -> put(k, v.toString())
        }
    }

    private fun <T> SQLiteDatabase.tx(f: SQLiteDatabase.() -> T): T {
        beginTransactionNonExclusive()
        try {
            return f().also { setTransactionSuccessful() }
        } finally {
            endTransaction()
        }
    }

    private fun <T> all(sql: String, args: List<Any> = emptyList(), row: (Cursor) -> T): List<T> =
        db.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c -> ArrayList<T>(c.count.coerceAtLeast(0)).apply { while (c.moveToNext()) add(row(c)) } }

    /** [f] for the ids in portions SQLite takes. */
    private fun chunks(ids: Collection<Long>, f: (String) -> Unit) = ids.chunked(500).forEach { f(it.joinToString(",")) }

    // ---------- projects ----------

    fun projects(): List<Project> = all("SELECT p.id, p.title, p.note, p.at, (SELECT count(*) FROM source WHERE project = p.id), (SELECT count(*) FROM video WHERE project = p.id), " +
        "(SELECT count(*) FROM topic t JOIN video v ON v.id = t.video WHERE v.project = p.id) FROM project p ORDER BY p.at DESC") {
        Project(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4), it.getInt(5), it.getInt(6))
    }

    fun project(id: Long): Project? = projects().firstOrNull { it.id == id }

    fun addProject(title: String, p: TPack): Long = db.tx {
        val id = insertOrThrow("project", null, values("title" to title, "note" to p.note, "at" to System.currentTimeMillis()))
        put(id, p.items)
        id
    }

    /** Adds the sources that are not in the project yet; returns how many. */
    fun addSources(project: Long, l: List<TSource>): Int = db.tx {
        val have = sources(project).flatMap { listOf(it.url, it.name.lowercase()) }.toSet()
        val fresh = l.filter { if (it.url.isNotEmpty()) it.url !in have else it.name.lowercase() !in have }
        put(project, fresh)
        fresh.size
    }

    private fun SQLiteDatabase.put(project: Long, l: List<TSource>) = l.forEach {
        insertOrThrow("source", null, values("project" to project, "name" to it.name, "url" to it.url, "topic" to it.topic, "lang" to it.lang, "guests" to it.guests, "note" to it.note,
            "state" to if (it.url.isEmpty()) S_NEW else S_FOUND))
    }

    fun rename(project: Long, title: String) { db.update("project", values("title" to title), "id = $project", null) }
    fun deleteProject(id: Long) { db.tx { execSQL("DELETE FROM topic WHERE video IN (SELECT id FROM video WHERE project = $id)"); delete("project", "id = $id", null) } }

    fun pack(project: Long): TPack {
        val p = project(project)
        return TPack(p?.title.orEmpty(), p?.note.orEmpty(), all("SELECT name, url, topic, lang, guests, note FROM source WHERE project = $project ORDER BY id") {
            TSource(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4) != 0, it.getString(5))
        })
    }

    // ---------- sources ----------

    fun sources(project: Long): List<Source> = all("SELECT s.id, s.project, s.name, s.url, s.topic, s.lang, s.note, s.state, s.found, (SELECT count(*) FROM video WHERE source = s.id), " +
        "(SELECT count(*) FROM topic t JOIN video v ON v.id = t.video WHERE v.source = s.id) FROM source s WHERE s.project = $project ORDER BY s.id") {
        Source(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getString(6), it.getInt(7), it.getString(8), it.getInt(9), it.getInt(10))
    }

    fun setSource(id: Long, url: String, state: Int, found: String) { db.update("source", values("url" to url, "state" to state, "found" to found), "id = $id", null) }

    /** The person gave another link: what was collected from the old one goes. */
    fun relink(id: Long, url: String) {
        db.tx {
            dropVideos("source = $id")
            delete("plist", "source = $id", null)
            update("source", values("url" to url, "state" to S_FOUND, "found" to ""), "id = $id", null)
        }
    }

    fun deleteSources(ids: Collection<Long>) = db.tx { chunks(ids) { dropVideos("source IN ($it)"); delete("source", "id IN ($it)", null) } }

    /** Topics go by themselves first: a cascade does not run their trigger on every version of SQLite. */
    private fun SQLiteDatabase.dropVideos(where: String) {
        execSQL("DELETE FROM topic WHERE video IN (SELECT id FROM video WHERE $where)")
        delete("video", where, null)
    }

    // ---------- playlists and videos ----------

    fun plists(source: Long): List<Plist> = all("SELECT p.id, p.source, p.title, p.url, p.n, (SELECT count(*) FROM plist_video WHERE plist = p.id) FROM plist p WHERE source = $source ORDER BY p.id") {
        Plist(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getLong(4), it.getInt(5))
    }

    fun addPlists(source: Long, l: List<PlaylistRef>) = db.tx {
        l.forEach { insertWithOnConflict("plist", null, values("source" to source, "title" to it.name, "url" to it.url, "n" to it.count), SQLiteDatabase.CONFLICT_IGNORE) }
    }

    /** Adds videos to the project ([plist] — found in this playlist); a known video stays as it is. Returns how many are new. */
    fun addVideos(project: Long, source: Long, l: List<Video>, plist: Long = 0): Int = db.tx {
        var n = 0
        for (v in l) {
            var id = insertWithOnConflict("video", null, values("project" to project, "source" to source, "vid" to v.id, "title" to v.title, "channel" to v.channel, "dur" to maxOf(0L, v.duration) * 1000),
                SQLiteDatabase.CONFLICT_IGNORE)
            if (id > 0) n++ else id = compileStatement("SELECT id FROM video WHERE project = ? AND vid = ?").use { s -> s.bindLong(1, project); s.bindString(2, v.id); s.simpleQueryForLong() }
            if (plist > 0) insertWithOnConflict("plist_video", null, values("plist" to plist, "video" to id), SQLiteDatabase.CONFLICT_IGNORE)
        }
        n
    }

    private const val VID = "v.id, v.source, v.vid, v.title, v.channel, v.dur, v.state, (SELECT count(*) FROM topic WHERE video = v.id)"
    private fun vid(c: Cursor) = Vid(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getInt(6), c.getInt(7))

    /** Videos of a project, of one [source] or one [plist] (0 = any). */
    fun videos(project: Long, source: Long = 0, plist: Long = 0): List<Vid> = all("SELECT $VID FROM video v WHERE v.project = $project" +
        (if (source > 0) " AND v.source = $source" else "") + (if (plist > 0) " AND v.id IN (SELECT video FROM plist_video WHERE plist = $plist)" else "") + " ORDER BY v.id", row = ::vid)

    fun deleteVideos(ids: Collection<Long>) = db.tx { chunks(ids) { dropVideos("id IN ($it)") } }

    /** Stores the topics of a video; [durMs] and [channel] as the video itself says. */
    fun setTopics(video: Long, l: List<TTopic>, auto: Boolean, durMs: Long, channel: String) = db.tx {
        delete("topic", "video = $video", null)
        for (x in l) {
            val id = insertOrThrow("topic", null, values("video" to video, "a" to x.fromMs, "b" to x.toMs, "title" to x.title, "auto" to auto))
            insertOrThrow("topic_fts", null, values("docid" to id, "title" to x.title))
        }
        update("video", values("state" to if (l.isEmpty()) V_EMPTY else V_TOPICS, "dur" to durMs, "channel" to channel), "id = $video", null)
    }

    fun videoFailed(video: Long) { db.update("video", values("state" to V_ERROR), "id = $video", null) }

    // ---------- search ----------

    /** Topics whose words begin with the words of [query] (all topics when empty), in [topic] / [lang] of the sources ("" = any). */
    fun search(project: Long, query: String, topic: String = "", lang: String = "", video: Long = 0, limit: Int = 300): List<Hit> {
        val fts = Timecodes.ftsQuery(query)
        if (fts.isEmpty() && query.isNotBlank()) return emptyList()
        val args = ArrayList<Any>()
        val sql = StringBuilder("SELECT t.id, v.id, v.vid, v.title, v.channel, t.a, t.b, t.title, t.auto FROM topic t JOIN video v ON v.id = t.video JOIN source s ON s.id = v.source WHERE v.project = $project")
        if (fts.isNotEmpty()) { sql.append(" AND t.id IN (SELECT docid FROM topic_fts WHERE topic_fts MATCH ?)"); args += fts }
        if (topic.isNotEmpty()) { sql.append(" AND s.topic = ?"); args += topic }
        if (lang.isNotEmpty()) { sql.append(" AND s.lang = ?"); args += lang }
        if (video > 0) sql.append(" AND v.id = $video")
        sql.append(" ORDER BY v.id, t.a LIMIT $limit")
        return all(sql.toString(), args) { Hit(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5), it.getLong(6), it.getString(7), it.getInt(8) != 0) }
    }

    // ---------- translations ----------

    private const val WORK = "id, batch, url, title, cuts, opt, state, message, uri, name, live, bytes, dur, subs, spans, at, made, draft"
    private fun work(c: Cursor) = Work(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), TransCuts.from(c.getString(4)), Dub.optOf(c.getString(5)), c.getInt(6), c.getString(7),
        c.getString(8), c.getString(9), c.getInt(10) != 0, c.getLong(11), c.getLong(12), c.getString(13), TransSpans.from(c.getString(14)), c.getLong(15), c.getString(16), c.getString(17))

    /** For lists: the newest first, without the subtitles themselves ("1" in their place when there are some). */
    fun works(limit: Int = 500): List<Work> = all("SELECT " + WORK.replace("subs,", "CASE WHEN length(subs) > 2 THEN '1' ELSE '' END,") + " FROM work ORDER BY at DESC, id DESC LIMIT $limit", row = ::work)
    fun work(id: Long): Work? = all("SELECT $WORK FROM work WHERE id = $id", row = ::work).firstOrNull()

    /** The next batch waiting for its turn (what was asked for by hand goes before the jobs), taken to work; empty when there is none. */
    fun takeBatch(): List<Work> = db.tx {
        val b = all("SELECT batch FROM work WHERE state = $W_WAIT ORDER BY id IN (SELECT work FROM job_video), id LIMIT 1") { it.getLong(0) }.firstOrNull() ?: return@tx emptyList()
        update("work", values("state" to W_RUN), "batch = $b AND state = $W_WAIT", null)
        all("SELECT $WORK FROM work WHERE batch = $b AND state = $W_RUN ORDER BY id", row = ::work)
    }

    /** One batch: files of one video, one for every list of pieces (an empty list — the whole video). */
    fun addBatch(url: String, title: String, files: List<List<TCut>>, o: Dub.Opt): Long = db.tx {
        val now = System.currentTimeMillis()
        var batch = 0L
        for (cuts in files) {
            val id = insertOrThrow("work", null, values("batch" to batch, "url" to url, "title" to title, "cuts" to TransCuts.json(cuts), "opt" to Dub.optJson(o), "state" to W_WAIT, "at" to now))
            forget(id)
            if (batch == 0L) { batch = id; update("work", values("batch" to id), "id = $id", null) }
        }
        batch
    }

    fun again(w: Work) { db.update("work", values("batch" to w.id, "state" to W_WAIT, "message" to "", "made" to "", "draft" to "", "at" to System.currentTimeMillis()), "id = ${w.id}", null) }

    fun workDone(id: Long, title: String, uri: String, name: String, live: Boolean, bytes: Long, durMs: Long, subs: String, spans: List<TSpan>, message: String) {
        db.update("work", values("state" to W_DONE, "title" to title, "uri" to uri, "name" to name, "live" to live, "bytes" to bytes, "dur" to durMs, "subs" to subs, "spans" to TransSpans.json(spans),
            "message" to message, "at" to System.currentTimeMillis()), "id = $id", null)
        runCatching {
            val w = work(id) ?: return
            // the length of the source, not of the pieces cut out of it
            val sec = YtQuery.videoIdFromUrl(w.url)?.let { meta(it) }?.durMs ?: durMs
            db.voiced(YtQuery.videoIdFromUrl(w.url) ?: return, w.opt.target, title, sec / 1000, System.currentTimeMillis(), SQLiteDatabase.CONFLICT_REPLACE)
        }.onFailure { L.w("trans", "voiced: ${it.message}") }
    }

    /** A new done file made from [w] by the quick editor with [e]. */
    fun addDone(w: Work, uri: String, name: String, bytes: Long, subs: String, e: TEdit): Long = db.insertOrThrow("work", null, values("batch" to 0L, "url" to w.url, "title" to w.title, "cuts" to TransCuts.json(w.cuts),
        "opt" to Dub.optJson(w.opt), "state" to W_DONE, "uri" to uri, "name" to name, "live" to w.live, "bytes" to bytes, "dur" to w.durMs, "subs" to subs, "spans" to TransSpans.json(w.spans),
        "message" to t("Из редактора", "From the editor"), "at" to System.currentTimeMillis(), "made" to e.json().toString())).also { db.forget(it) }

    /** SQLite gives the number of a deleted row again: what belonged to the old one must not go to the new one. */
    private fun SQLiteDatabase.forget(id: Long) {
        delete("promo", "work = $id", null)
        execSQL("UPDATE job_video SET work = -1 WHERE work = $id")
    }

    // ---------- jobs ----------

    class Job(val id: Long, val j: TJob, val finding: Boolean, val message: String, val last: Long, val tries: Int, val total: Int, val done: Int, val waiting: Int, val running: Int, val bad: Int, val free: Int, val stopped: Int)
    /** [state] and [message] — of the translation, -1 when it is not in the history. */
    class JobRow(val v: JobVideo, val work: Long, val state: Int, val message: String)

    private fun jobs(where: String): List<Job> = all("SELECT j.id, j.json, j.finding, j.message, j.last, j.tries, count(CASE WHEN v.work = 0 OR w.id IS NOT NULL THEN 1 END), sum(w.state = $W_DONE), sum(w.state = $W_WAIT), sum(w.state = $W_RUN), " +
        "sum(w.state = $W_ERROR), sum(v.work = 0), sum(w.state = $W_STOPPED) FROM job j LEFT JOIN job_video v ON v.job = j.id LEFT JOIN work w ON w.id = v.work $where GROUP BY j.id ORDER BY j.at DESC") {
        Job(it.getLong(0), TJob.from(it.getString(1)), it.getInt(2) != 0, it.getString(3), it.getLong(4), it.getInt(5), it.getInt(6), it.getInt(7), it.getInt(8), it.getInt(9), it.getInt(10), it.getInt(11), it.getInt(12))
    }
    fun jobs(): List<Job> = jobs("")
    fun job(id: Long): Job? = jobs("WHERE j.id = $id").firstOrNull()

    /** Stores the conditions of a job ([id] 0 — a new one); returns its id. */
    fun saveJob(id: Long, j: TJob): Long = if (id == 0L) db.insertOrThrow("job", null, values("json" to j.json(), "at" to System.currentTimeMillis())) else id.also { db.update("job", values("json" to j.json()), "id = $id", null) }
    fun jobState(id: Long, finding: Boolean, message: String, tries: Int, last: Long = -1) {
        db.update("job", values("finding" to finding, "message" to message, "tries" to tries).apply { if (last >= 0) put("last", last) }, "id = $id", null)
    }
    fun deleteJob(id: Long) { db.delete("job", "id = $id", null) }

    fun jobRows(id: Long): List<JobRow> = all("SELECT v.vid, v.title, v.channel, v.views, v.sec, v.up, v.work, w.state, w.message, v.speed, v.comments FROM job_video v LEFT JOIN work w ON w.id = v.work WHERE v.job = $id AND v.work >= 0 ORDER BY v.rowid") {
        JobRow(JobVideo(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.getLong(4), it.getLong(5), speed = it.getLong(9), comments = it.getLong(10)), it.getLong(6), if (it.isNull(7)) -1 else it.getInt(7), it.getString(8).orEmpty())
    }
    /** All videos the job has ever offered. */
    fun jobVids(id: Long): Set<String> = all("SELECT vid FROM job_video WHERE job = $id") { it.getString(0) }.toSet()
    /** Videos translated or about to be. */
    fun knownVids(lang: String): Set<String> = voiced(lang).map { it.vid }.toSet() +
        all("SELECT url, opt FROM work WHERE state IN ($W_WAIT, $W_RUN)") { it.getString(0) to Dub.optOf(it.getString(1)).target }.filter { it.second == lang }.mapNotNull { YtQuery.videoIdFromUrl(it.first) }

    // ---------- the base of the voiced ----------

    data class Voiced(val vid: String, val lang: String, val title: String, val channel: String, val sec: Long, val at: Long)

    /** Videos already voiced over, the last ones first; into [lang], "" — into any. */
    fun voiced(lang: String = ""): List<Voiced> {
        fromGemini()
        return all("SELECT vid, lang, title, channel, sec, at FROM voiced WHERE gone = 0" + (if (lang.isEmpty()) "" else " AND lang = ?") + " ORDER BY at DESC", if (lang.isEmpty()) emptyList() else listOf(lang)) {
            Voiced(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4), it.getLong(5))
        }
    }

    /** When [vid] was voiced over into [lang], 0 — never. */
    fun voicedAt(vid: String, lang: String): Long = voiced(lang).firstOrNull { it.vid == vid }?.at ?: 0

    /** Translations made with Gemini in "Video from a video". */
    private fun fromGemini() = runCatching {
        val l = RemakeJob.list().filter { it.state == "done" && it.opt.mode == Remake.BY_DUB }
        if (l.isNotEmpty()) db.tx { for (i in l) voiced(YtQuery.videoIdFromUrl(i.url) ?: continue, i.opt.lang.ifEmpty { "ru" }, i.srcTitle, i.durMs / 1000, i.at, SQLiteDatabase.CONFLICT_IGNORE) }
    }.onFailure { L.w("trans", "voiced by Gemini: ${it.message}") }

    /** The video may be found and voiced over again. */
    fun forgetVoiced(vid: String, lang: String) { db.update("voiced", values("gone" to 1), "vid = ? AND lang = ?", arrayOf(vid, lang)) }

    /** Marks videos voiced over elsewhere; returns how many are new. */
    fun addVoiced(vids: List<String>, lang: String): Int = voiced(lang).map { it.vid }.toSet().let { have ->
        val l = vids.filter { it !in have }
        db.tx { for (v in l) voiced(v, lang, "", 0, System.currentTimeMillis(), SQLiteDatabase.CONFLICT_REPLACE) }
        l.size
    }

    /** Adds the found videos; with [TJob.auto] they go to the queue at once. */
    fun addJobVideos(id: Long, l: List<JobVideo>, j: TJob) = db.tx {
        for (v in l) insertWithOnConflict("job_video", null, values("job" to id, "vid" to v.vid, "title" to v.title, "channel" to v.channel, "views" to v.views, "sec" to v.sec, "up" to v.upMs, "speed" to v.speed, "comments" to v.comments), SQLiteDatabase.CONFLICT_IGNORE)
        if (j.auto) order(id, l.map { it.vid }, j)
    }

    /** The person chose [yes] of what waits and does not want [no]. */
    fun startJobVideos(id: Long, yes: List<String>, no: List<String>) {
        val j = job(id)?.j ?: return
        db.tx {
            no.forEach { execSQL("UPDATE job_video SET work = -1 WHERE job = $id AND vid = ? AND work = 0", arrayOf(it)) }
            order(id, yes, j)
        }
    }

    private fun SQLiteDatabase.order(id: Long, vids: List<String>, j: TJob) {
        for (r in jobRows(id).filter { it.work == 0L && it.v.vid in vids }) {
            val w = addBatch("https://www.youtube.com/watch?v=" + r.v.vid, r.v.title, listOf(emptyList()), j.opt)
            execSQL("UPDATE job_video SET work = $w WHERE job = $id AND vid = ?", arrayOf(r.v.vid))
        }
    }

    /** The job the translation [work] belongs to, 0 — none. */
    fun jobOf(work: Long): Long = all("SELECT job FROM job_video WHERE work = $work") { it.getLong(0) }.firstOrNull() ?: 0L

    /** Takes what has not begun off the queue; returns what is being translated now. */
    fun stopJob(id: Long): List<Long> {
        val mine = "id IN (SELECT work FROM job_video WHERE job = $id AND work > 0)"
        db.update("work", values("state" to W_STOPPED, "message" to t("Снято с очереди", "Taken off the queue")), "state = $W_WAIT AND $mine", null)
        return all("SELECT id FROM work WHERE state = $W_RUN AND $mine") { it.getLong(0) }
    }
    /** Puts the videos of the job that ended in [state] back in the queue. */
    fun retryJob(id: Long, state: Int) = db.execSQL("UPDATE work SET batch = id, state = $W_WAIT, message = '', made = '', draft = '' WHERE state = $state AND id IN (SELECT work FROM job_video WHERE job = $id AND work > 0)")

    /** How many videos of others go before the first waiting one of the job. */
    fun ahead(job: Long): Int = all("SELECT count(*) FROM work WHERE state = $W_WAIT AND (id NOT IN (SELECT work FROM job_video) OR " +
        "id < (SELECT min(w.id) FROM work w JOIN job_video v ON v.work = w.id WHERE v.job = $job AND w.state = $W_WAIT)) AND id NOT IN (SELECT work FROM job_video WHERE job = $job)") { it.getInt(0) }.first()

    fun pending(): Int = all("SELECT count(*) FROM work WHERE state IN ($W_WAIT, $W_RUN)") { it.getInt(0) }.first()

    /** What is known about the source video [vid]. */
    fun meta(vid: String): TMeta? = all("SELECT json FROM meta WHERE vid = ?", listOf(vid)) { it.getString(0) }.firstOrNull()?.let { TMeta.from(it) }
    fun setMeta(vid: String, m: TMeta) { db.insertWithOnConflict("meta", null, values("vid" to vid, "json" to m.json()), SQLiteDatabase.CONFLICT_REPLACE) }

    /** Texts for publishing the translation [work] in [lang]. */
    fun promo(work: Long, lang: String): TPromo? = all("SELECT json FROM promo WHERE work = $work AND lang = ?", listOf(lang)) { it.getString(0) }.firstOrNull()?.let { TPromo.from(it) }
    fun setPromo(work: Long, lang: String, p: TPromo) { db.insertWithOnConflict("promo", null, values("work" to work, "lang" to lang, "json" to p.json()), SQLiteDatabase.CONFLICT_REPLACE) }

    fun setDraft(id: Long, subs: String, draft: String) { db.update("work", values("subs" to subs, "draft" to draft), "id = $id", null) }

    /** Translations whose separate sounds and picture may still be needed. */
    fun bases(): Set<Long> = all("SELECT id, made FROM work") { TEdit.from(it.getString(1))?.base ?: it.getLong(0) }.toSet()

    fun setSubs(id: Long, subs: String) { db.update("work", values("subs" to subs), "id = $id", null) }

    /** Ends what is not done yet in [batch]. */
    fun endBatch(batch: Long, state: Int, message: String) { db.update("work", values("state" to state, "message" to message), "batch = $batch AND state IN ($W_WAIT, $W_RUN)", null) }

    /** Takes what has not begun off the queue. */
    fun clearQueue() { db.update("work", values("state" to W_STOPPED, "message" to t("Снято с очереди", "Taken off the queue")), "state = $W_WAIT", null) }

    fun deleteWork(id: Long) { db.delete("work", "id = $id", null) }

    /** Puts a removed row back (undo). */
    fun restoreWork(w: Work) {
        db.insertWithOnConflict("work", null, values("id" to w.id, "batch" to w.batch, "url" to w.url, "title" to w.title, "cuts" to TransCuts.json(w.cuts), "opt" to Dub.optJson(w.opt), "state" to w.state,
            "message" to w.message, "uri" to w.uri, "name" to w.name, "live" to w.live, "bytes" to w.bytes, "dur" to w.durMs, "subs" to w.subs, "spans" to TransSpans.json(w.spans), "at" to w.at, "made" to w.made, "draft" to w.draft), SQLiteDatabase.CONFLICT_IGNORE)
    }

    // ---------- journal ----------

    fun log(text: String, work: Long = 0, bad: Boolean = false) {
        runCatching {
            val id = db.insert("log", null, values("at" to System.currentTimeMillis(), "work" to work, "bad" to bad, "text" to L.redact(text).take(1000)))
            if (id % 200 == 0L) db.delete("log", "id <= ${id - LOG_KEEP}", null)
        }.onFailure { L.w("trans", "log: ${it.message}") }
    }

    fun lines(onlyBad: Boolean = false, work: Long = 0, limit: Int = 500): List<Line> = all("SELECT at, work, bad, text FROM log WHERE 1" + (if (onlyBad) " AND bad = 1" else "") + (if (work > 0) " AND work = $work" else "") +
        " ORDER BY id DESC LIMIT $limit") { Line(it.getLong(0), it.getLong(1), it.getInt(2) != 0, it.getString(3)) }

    fun clearLog() { db.delete("log", null, null) }
}
