/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.PersistableBundle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** A theme whose new videos are gathered every morning, with the choices of the videos made from it. */
data class RTopic(
    val id: String, val name: String = "", val request: String = "",
    val count: Int = 100, val maxSec: Int = 60,
    /** Freshness as in [SearchFilters.period]. */
    val period: String = "month",
    /** Favourite channels: links, @names or names, one per line. */
    val channels: String = "",
    /** Words a title or a channel must not have, by commas or lines. */
    val stop: String = "",
    /** Texts on the picture: 0 — none at all, 1 — small marks are fine, 2 — not checked. */
    val strict: Int = 1,
    /** Searched every morning. */
    val on: Boolean = true,
    val prompt: String = "", val opt: ROptions = ROptions(),
    val queries: List<String> = emptyList(), val queriesAt: Long = 0, val queriesFor: String = "",
    /** The morning (yyyy-mm-dd) it was last searched for. */
    val lastDay: String = "",
    /** Shortest video, seconds. */
    val minSec: Int = 0,
    /** "v" — vertical, "h" — horizontal, "" — both. */
    val shape: String = "v",
    /** [VideoLang.ONLY] / [VideoLang.NOT] of [langs]. */
    val langMode: String = VideoLang.ANY, val langs: List<String> = emptyList(),
    /** The walk by recommendations: is it on, how deep, how many pages it opens at most. */
    val graph: Boolean = false, val depth: Int = TopicLogic.DEPTH, val pages: Int = 60
)

/** What became of a found video: nothing yet, voiced before, in work now, started but not finished. */
enum class RMark { NEW, USED, WORK, FAILED }

/** A video the search has offered before, as it is kept: a line of text. */
data class SeenVideo(val id: String, val title: String = "", val url: String = "") {
    val link: String get() = url.ifBlank { "https://www.youtube.com/watch?v=$id" }
}

/** Themes, pure part. */
object TopicLogic {
    val COUNTS = listOf(10, 20, 30, 50, 100, 150, 200, 300)
    const val MAX_COUNT = 500
    const val DEPTH = 3
    val DEPTHS = listOf(1, 2, 3, 4, 5)
    val MAX_SECS = listOf(30, 60, 90, 180, 300, 600)
    val MIN_SECS = listOf(0, 10, 20, 30, 60, 180)
    /** YouTube counts vertical videos up to three minutes as Shorts. */
    const val SHORTS_SEC = 180

    fun shorts(t: RTopic): Boolean = t.shape == "v" && t.maxSec <= SHORTS_SEC

    /** What the queries are made for: other languages need other queries. */
    fun queryKey(t: RTopic): String = t.request.ifBlank { t.name }.trim() + if (t.langs.isEmpty() || t.langMode == VideoLang.ANY) "" else " |${t.langMode}:${t.langs.sorted().joinToString(",")}"

    fun lengthWords(t: RTopic): String = (when (t.shape) { "v" -> if (shorts(t)) "вертикальные шортсы" else "вертикальные видео"; "h" -> "горизонтальные видео"; else -> "видео" }) +
        " до " + if (t.maxSec % 60 == 0) "${t.maxSec / 60} мин" else "${t.maxSec} с"

    fun shapeOk(want: String, shape: Int): Boolean = want.isEmpty() || shape == (if (want == "v") Shape.TALL else Shape.WIDE)

    val PERIODS = listOf("today", "week", "month", "year", "any")
    /** Videos checked for texts between two looks at the count. */
    const val PART = 20
    /** At most this many of one channel in a list (favourite channels are free of it). */
    const val PER_CHANNEL = 5
    const val QUERIES_MS = 3 * 86_400_000L
    /** Longest list kept for a theme. */
    const val KEEP = 600

    fun topicJson(t: RTopic): JSONObject = JSONObject().put("id", t.id).put("name", t.name).put("request", t.request).put("count", t.count).put("maxSec", t.maxSec)
        .put("period", t.period).put("channels", t.channels).put("stop", t.stop).put("strict", t.strict).put("on", t.on)
        .put("make", Remake.itemJson(RItem("x", "", 0, t.prompt, t.opt)))
        .put("queries", JSONArray(t.queries)).put("queriesAt", t.queriesAt).put("queriesFor", t.queriesFor).put("lastDay", t.lastDay)
        .put("minSec", t.minSec).put("shape", t.shape).put("langMode", t.langMode).put("langs", JSONArray(t.langs)).put("graph", t.graph).put("depth", t.depth).put("pages", t.pages)

    fun topicFrom(o: JSONObject): RTopic? {
        val id = o.optString("id").takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() } } ?: return null
        val make = o.optJSONObject("make")?.let { Remake.itemFrom(it) }
        return RTopic(id, o.optString("name"), o.optString("request"), o.optInt("count", 100).coerceIn(1, MAX_COUNT), o.optInt("maxSec", 60), o.optString("period", "month"),
            o.optString("channels"), o.optString("stop"), o.optInt("strict", 1).coerceIn(0, 2), o.optBoolean("on", true), make?.prompt.orEmpty(), make?.opt ?: ROptions(),
            o.optJSONArray("queries")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(), o.optLong("queriesAt"), o.optString("queriesFor"), o.optString("lastDay"),
            // a theme of an earlier build gathered Shorts unless long videos were allowed
            o.optInt("minSec"), if (o.has("shape")) o.optString("shape") else if (o.optInt("maxSec", 60) <= SHORTS_SEC) "v" else "",
            o.optString("langMode"), o.optJSONArray("langs")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
            o.optBoolean("graph"), o.optInt("depth", DEPTH).coerceIn(1, 5), o.optInt("pages", 60).coerceIn(10, 300))
    }

    fun toJson(l: List<RTopic>): String = JSONArray().apply { l.forEach { put(topicJson(it)) } }.toString()
    fun fromJson(s: String): List<RTopic> = runCatching { JSONArray(s).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { topicFrom(it) } } }.getOrDefault(emptyList())

    /** The next [hour]:[min] by the clock of [zone], later than [now]. */
    fun nextAt(now: Long, hour: Int, min: Int, zone: ZoneId): Long {
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val at = { d: java.time.LocalDate -> d.atTime(LocalTime.of(hour, min)).atZone(zone).toInstant().toEpochMilli() }
        return at(day).takeIf { it > now } ?: at(day.plusDays(1))
    }

    fun dayOf(at: Long, zone: ZoneId): String = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString()

    fun words(s: String): List<String> = s.split(',', '\n', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun stopped(f: RFound, stop: List<String>): Boolean = (f.title + " " + f.channel).lowercase().let { s -> stop.any { it in s } }

    /** Favourite channels: (links to open, names to search for). */
    fun channels(s: String): Pair<List<String>, List<String>> {
        val links = ArrayList<String>()
        val names = ArrayList<String>()
        for (x in s.lines().map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }) when {
            x.startsWith("@") && ' ' !in x -> links += "https://www.youtube.com/$x"
            "youtube.com/" in x && PlaylistText.playlistOf(if (x.startsWith("http")) x else "https://$x") != null -> links += PlaylistText.playlistOf(if (x.startsWith("http")) x else "https://$x")!!
            "youtube.com/" in x -> links += (if (x.startsWith("http")) x else "https://$x").substringBefore('?').removeSuffix("/shorts").removeSuffix("/videos").removeSuffix("/featured")
            else -> names += x
        }
        return links.distinct() to names.distinct()
    }

    /** One from every query in turn, at most [per] of a channel: a list of different videos, not one query to its end. */
    fun mix(found: List<Pair<String, RFound>>, per: Int = PER_CHANNEL): List<RFound> {
        val groups = found.groupBy({ it.first }, { it.second }).values.map { ArrayDeque(it) }
        val out = LinkedHashMap<String, RFound>()
        val of = HashMap<String, Int>()
        while (groups.any { it.isNotEmpty() }) for (g in groups) {
            val f = g.removeFirstOrNull() ?: continue
            val ch = f.channel.lowercase()
            if (f.id in out || (ch.isNotEmpty() && (of[ch] ?: 0) >= per)) continue
            out[f.id] = f
            of[ch] = (of[ch] ?: 0) + 1
        }
        return out.values.toList()
    }

    /** Videos remembered as text (about 100 bytes each). */
    const val KEEP_SEEN = 50_000

    fun seenText(l: Collection<SeenVideo>): String = l.joinToString("\n") { v -> listOf(v.id, v.title.replace(Regex("\\s+"), " ").take(200), v.link).joinToString("\t") }

    /** Earlier builds wrote only the id in a line. */
    fun seenFrom(s: String): LinkedHashMap<String, SeenVideo> = LinkedHashMap<String, SeenVideo>().also { m ->
        for (l in s.lineSequence()) l.split('\t').let { p -> if (p[0].isNotBlank()) m[p[0]] = SeenVideo(p[0], p.getOrElse(1) { "" }, p.getOrElse(2) { "" }) }
    }

    /** [old] with [l] at the end; a name known before is not lost. */
    fun remember(old: Map<String, SeenVideo>, l: Collection<SeenVideo>): LinkedHashMap<String, SeenVideo> {
        val m = LinkedHashMap(old)
        for (v in l) {
            val was = m.remove(v.id)
            m[v.id] = v.copy(title = v.title.ifBlank { was?.title.orEmpty() }, url = v.url.ifBlank { was?.url.orEmpty() })
        }
        if (m.size > KEEP_SEEN) m.keys.take(m.size - KEEP_SEEN).forEach { m.remove(it) }
        return m
    }

    /** Longest history of dropped videos kept for a theme. */
    const val KEEP_OUT = 2000

    /**
     * Checked videos as (shown, dropped): with texts, and those that could not be checked — but when nothing at all could be,
     * they are shown with a mark, or a broken check would leave an empty morning.
     */
    fun split(l: List<RFound>, strict: Int): Pair<List<RFound>, List<RFound>> {
        val blind = l.none { it.text >= 0 }
        return l.partition { textOk(it.text, strict) && (strict >= 2 || blind || it.text >= 0) }
    }

    /** History of the dropped ones: the latest first. */
    fun addOut(old: List<RFound>, fresh: List<RFound>): List<RFound> = (fresh + old).distinctBy { it.id }.take(KEEP_OUT)

    /** The dropped video [id] goes to the list of the theme, ticked: (list, history of the dropped). */
    fun restore(s: RSearch, out: List<RFound>, id: String): Pair<RSearch, List<RFound>> {
        val f = out.firstOrNull { it.id == id } ?: return s to out
        return s.copy(found = listOf(f) + s.found.filter { it.id != id }, picked = s.picked + id) to out.filter { it.id != id }
    }

    /** Is a video with [text] on it (−1 unknown, 0 none, 1 small, 2 large) good for [strict]? An unknown one stays, marked. */
    fun textOk(text: Int, strict: Int): Boolean = strict >= 2 || text <= strict

    val QUERY_SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"queries":{"type":"ARRAY","items":{"type":"STRING"}}},"required":["queries"]}""")

    /** The new list of a theme: fresh videos first, then those of before that are ticked or were never looked at. */
    fun merge(old: RSearch, fresh: List<RFound>, used: Set<String>, now: Long): RSearch {
        val unseen = old.viewedAt < old.at
        val have = fresh.map { it.id }.toSet()
        val keep = old.found.filter { it.id !in have && it.id !in used && (unseen || it.id in old.picked) }
        val all = (fresh + keep).take(KEEP)
        return old.copy(found = all, picked = old.picked.filter { p -> keep.any { it.id == p } }.toSet(), at = now)
    }

    /** What became of the video [id]; [items] — the history by YouTube id. */
    fun mark(id: String, items: Map<String, List<RItem>>, used: Map<String, Long>, busy: (String) -> Boolean): RMark {
        val mine = items[id].orEmpty()
        return when {
            mine.any { busy(it.id) } -> RMark.WORK
            id in used || mine.any { it.done } -> RMark.USED
            mine.isNotEmpty() -> RMark.FAILED
            else -> RMark.NEW
        }
    }
}

/** Source videos that already became the author's: kept apart from the history, so deleting a video does not forget them. */
object RemakeUsed {
    private val file get() = File(RemakeJob.root, "used.json")
    private val lock = Any()

    fun all(): Map<String, Long> = synchronized(lock) {
        runCatching { JSONObject(file.readText()).let { o -> o.keys().asSequence().associateWith { o.optLong(it) } } }.getOrDefault(emptyMap())
    }

    fun set(id: String, on: Boolean) = synchronized(lock) {
        val m = all().toMutableMap()
        if (on) m[id] = System.currentTimeMillis() else m.remove(id)
        file.writeText(JSONObject(m as Map<*, *>).toString())
    }

    /** Marks of the videos of a list, read once for the whole screen. */
    class Marks(private val used: Map<String, Long>, private val items: Map<String, List<RItem>>, private val queue: Set<String>) {
        fun of(id: String): RMark = TopicLogic.mark(id, items, used) { it in queue || RemakeJob.task(it) != null }
        fun at(id: String): Long = used[id] ?: items[id].orEmpty().firstOrNull { it.done }?.at ?: 0
        fun item(id: String): RItem? = items[id].orEmpty().let { l -> l.firstOrNull { it.done } ?: l.firstOrNull() }
        val ids: Set<String> get() = used.keys + items.keys
    }

    fun marks(): Marks = Marks(all(), RemakeJob.list().filter { YtQuery.videoIdFromUrl(it.url) != null }.groupBy { YtQuery.videoIdFromUrl(it.url)!! }, RemakeBatch.queue.toSet())
}

/** Themes: storage, the search of new videos without repeats, the check for texts on the picture, the morning run. */
object RemakeTopics {
    const val TASK = "topics"
    private const val JOB_FIND = 49_201
    private const val JOB_NOTE = 49_202
    private const val NOTE_ID = 8_871
    /** The search starts this long before the chosen time: Android moves background work as it likes. */
    private const val LEAD_MS = 90 * 60_000L
    private val p get() = Lumen.prefs
    private val lock = Any()
    private val dir get() = File(RemakeJob.root, "topics").also { it.mkdirs() }
    private val file get() = File(dir, "topics.json")
    private val seenFile get() = File(dir, "seen.txt")

    fun list(): List<RTopic> = synchronized(lock) { if (file.exists()) TopicLogic.fromJson(file.readText()) else emptyList() }
    fun get(id: String): RTopic? = list().firstOrNull { it.id == id }

    fun put(t: RTopic) = synchronized(lock) {
        val l = list().toMutableList()
        val k = l.indexOfFirst { it.id == t.id }
        if (k >= 0) l[k] = t else l += t
        write(l)
    }

    private fun write(l: List<RTopic>) {
        val tmp = File(dir, "topics.tmp")
        tmp.writeText(TopicLogic.toJson(l))
        if (!tmp.renameTo(file)) tmp.copyTo(file, overwrite = true)
    }

    private fun edit(id: String, f: (RTopic) -> RTopic) = synchronized(lock) { get(id)?.let { put(f(it)) } }

    fun remove(id: String) = synchronized(lock) {
        write(list().filter { it.id != id })
        File(dir, "$id.json").delete()
        File(dir, "$id-out.json").delete()
    }

    fun found(id: String): RSearch = synchronized(lock) { File(dir, "$id.json").let { if (it.exists()) RemakeFind.searchFrom(it.readText()) else RSearch() } }
    fun setFound(id: String, s: RSearch) = synchronized(lock) { File(dir, "$id.json").writeText(RemakeFind.searchJson(s)) }

    /** Videos dropped for their texts: kept to be looked at and taken back. */
    fun dropped(id: String): List<RFound> = synchronized(lock) { File(dir, "$id-out.json").let { if (it.exists()) RemakeFind.searchFrom(it.readText()).found else emptyList() } }
    private fun setDropped(id: String, l: List<RFound>) = synchronized(lock) { File(dir, "$id-out.json").writeText(RemakeFind.searchJson(RSearch(found = l))) }
    fun restore(topic: String, id: String) = synchronized(lock) {
        val (s, out) = TopicLogic.restore(found(topic), dropped(topic), id)
        setFound(topic, s)
        setDropped(topic, out)
    }

    // Videos offered before: only a line of text each, so the lists can be cleaned and the search still passes them over.
    private var seenMap: LinkedHashMap<String, SeenVideo>? = null

    private fun seen(): LinkedHashMap<String, SeenVideo> = synchronized(lock) {
        seenMap ?: TopicLogic.seenFrom(if (seenFile.exists()) seenFile.readText() else "").also { seenMap = it }
    }

    private fun writeSeen(m: LinkedHashMap<String, SeenVideo>) {
        val tmp = File(dir, "seen.tmp")
        tmp.writeText(TopicLogic.seenText(m.values))
        if (!tmp.renameTo(seenFile)) tmp.copyTo(seenFile, overwrite = true)
        seenMap = m
    }

    /** The search will not offer these again. */
    fun remember(l: Collection<SeenVideo>) = synchronized(lock) { if (l.isNotEmpty()) writeSeen(TopicLogic.remember(seen(), l)) }
    fun forget(id: String) = synchronized(lock) { writeSeen(LinkedHashMap(seen()).also { it.remove(id) }) }
    fun forgetSeen() = synchronized(lock) { seenFile.delete(); seenMap = null }
    fun seenCount(): Int = synchronized(lock) { seen().size }
    /** The latest first. */
    fun seenList(): List<SeenVideo> = synchronized(lock) { seen().values.toList().asReversed() }

    /** Takes videos out of the list of the theme and its history of the dropped; their names and links stay as text. */
    fun delete(topic: String, ids: Set<String>) = synchronized(lock) {
        val s = found(topic)
        val out = dropped(topic)
        remember((s.found + out).filter { it.id in ids }.map { SeenVideo(it.id, it.title, it.url) })
        setFound(topic, s.copy(found = s.found.filter { it.id !in ids }, picked = s.picked - ids))
        setDropped(topic, out.filter { it.id !in ids })
    }

    // ---------- the morning ----------

    var morning: Boolean
        get() = p.getBoolean("remake_morning", false)
        set(v) = p.edit().putBoolean("remake_morning", v).apply()
    var minute: Int
        get() = p.getInt("remake_morning_min", 8 * 60)
        set(v) = p.edit().putInt("remake_morning_min", v.coerceIn(0, 1439)).apply()

    private fun next(now: Long) = TopicLogic.nextAt(now, minute / 60, minute % 60, ZoneId.systemDefault())

    /** Sets the next morning search ([again] — also over the one that is set already). */
    fun schedule(ctx: Context, again: Boolean = false) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        val ids = listOf(JOB_FIND, JOB_FIND + 10)
        if (!morning) { (ids + JOB_NOTE).forEach { js.cancel(it) }; return }
        if (!again && js.allPendingJobs.any { it.id in ids }) return
        if (again) ids.forEach { js.cancel(it) }
        val now = System.currentTimeMillis()
        val today = next(now)
        // the morning that is being got ready was searched already: the one after it
        val done = (list().filter { it.on }.map { it.lastDay } + RemakeNews.list().filter { it.on }.map { it.lastDay }).let { l -> l.isNotEmpty() && l.all { it == TopicLogic.dayOf(today, ZoneId.systemDefault()) } }
        val at = if (done) next(today + 1000) else today
        set(ctx, at)
    }

    /** Two numbers in turn: a job that sets the next one must not replace itself while it runs. */
    private fun set(ctx: Context, at: Long) = System.currentTimeMillis().let { now ->
        job(ctx, JOB_FIND + (if ((at + 12 * 3_600_000L) / 86_400_000L % 2 == 0L) 0 else 10), "find", at, maxOf(1000L, at - LEAD_MS - now), maxOf(60_000L, at - now), true)
    }

    private fun job(ctx: Context, id: Int, kind: String, at: Long, wait: Long, deadline: Long, net: Boolean) {
        val b = JobInfo.Builder(id, ComponentName(ctx, RemakeMorningJob::class.java)).setMinimumLatency(wait).setOverrideDeadline(maxOf(deadline, wait)).setPersisted(true)
            .setExtras(PersistableBundle().apply { putString("kind", kind); putLong("at", at) })
        if (net) b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        runCatching { ctx.getSystemService(JobScheduler::class.java).schedule(b.build()) }.onFailure { RemakeLog.w("", "morning job: ${it.message}") }
    }

    /** The morning search for the time [at]; [onEnd] (main thread) — true when it has to be tried again. */
    fun runMorning(ctx: Context, at: Long, onEnd: (Boolean) -> Unit) {
        if (task() != null || RemakeNews.task() != null) return onEnd(true)
        val day = TopicLogic.dayOf(at, ZoneId.systemDefault())
        val todo = list().filter { it.on && it.lastDay != day }
        val news = RemakeNews.list().filter { it.on && it.lastDay != day }
        RemakeLog.i("", "morning search for $day: ${todo.size} themes, ${news.size} of news")
        fun finish() {
            val now = System.currentTimeMillis()
            if (todo.isNotEmpty() || news.isNotEmpty()) job(ctx, JOB_NOTE, "note", at, maxOf(1000L, at - now), maxOf(60_000L, at - now + 5 * 60_000L), false)
            // the morning after this one, even when a theme failed: no endless repeats
            if (morning) set(ctx, next(maxOf(now, at) + 1000))
        }
        fun end(vararg l: Throwable?) {
            if (l.any { it != null && it !is CancellationException } && System.currentTimeMillis() < at + 6 * 3_600_000L) onEnd(true) else { finish(); onEnd(false) }
        }
        // the news first: they take a minute, the videos much longer
        fun videos(e: Throwable?) = if (todo.isEmpty()) end(e) else run(ctx, todo, day) { end(e, it) }
        if (news.isEmpty()) videos(null) else RemakeNews.run(ctx, news, day) { videos(it) }
    }

    /** "Cars: 100 new · Animals: 80 new". */
    fun note(ctx: Context) {
        RemakeNews.note(ctx)
        if (list().none { it.on }) return
        val l = list().filter { it.on }.mapNotNull { t -> found(t.id).let { s -> if (s.viewedAt < s.at && s.found.isNotEmpty()) t.name to s.found.size else null } }
        val title = if (l.isEmpty()) t("🌅 Новых видео не нашлось", "🌅 No new videos were found") else t("🌅 Новые видео: ", "🌅 New videos: ") + l.sumOf { it.second }
        val body = if (l.isEmpty()) t("Откройте «Темы»: там видно, что случилось.", "Open Themes to see what happened.") else l.joinToString(" · ") { "${it.first}: ${it.second}" }
        Notify.channels(ctx)
        val b = Notify.builder(ctx, Notify.doneChannel()).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title).setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true)
            .setContentIntent(Nav.pending(ctx, NOTE_ID, RemakeActivity.intent(ctx).putExtra("tab", RemakeActivity.TAB_TOPICS)))
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(NOTE_ID, b.build())
        } catch (e: SecurityException) {
            // notifications permission not granted
        }
    }

    // ---------- the search ----------

    fun task(): BgTasks.Task? = RemakeJob.task(TASK)

    /** Searches [topics] one after another; a failed one does not stop the others. [day] — the morning it is for. */
    fun run(ctx: Context, topics: List<RTopic>, day: String = "", onEnd: (Throwable?) -> Unit) {
        if (task() != null || topics.isEmpty()) return
        val key = RemakeJob.PREFIX + TASK
        BgTasks.run(ctx.applicationContext, key, t("Новые видео по темам", "New videos of the themes"), RemakeActivity.intent(ctx).putExtra("tab", RemakeActivity.TAB_TOPICS), { task ->
            var bad: Throwable? = null
            var good = 0
            for ((n, x) in topics.withIndex()) {
                BgTasks.checkpoint()
                val head = (if (topics.size > 1) "${n + 1}/${topics.size} · " else "") + x.name + ": "
                try {
                    val k = one(x, task) { s -> BgTasks.progress(key, head + s) }
                    good++
                    RemakeLog.i("", "theme ${x.name}: $k new")
                    if (day.isNotEmpty()) edit(x.id) { it.copy(lastDay = day) }
                } catch (e: Exception) {
                    if (e is CancellationException || task.cancelled) throw e
                    RemakeLog.w("", "theme ${x.name}: ${e.message}", e)
                    bad = e
                }
            }
            if (good == 0) bad?.let { throw it }
            good
        }, { e -> onEnd(e) }) { onEnd(null) }.ownReport = true
    }

    private fun one(t0: RTopic, task: BgTasks.Task, say: (String) -> Unit): Int {
        val now = System.currentTimeMillis()
        val stop = AtomicBoolean(false)
        fun tick() { if (task.cancelled) stop.set(true) }
        val t = queries(t0, say)
        val marks = RemakeUsed.marks()
        val skip = synchronized(lock) { seen().keys.toSet() } + marks.ids
        val words = TopicLogic.words(t.stop)
        val min = t.minSec.takeIf { it < t.maxSec } ?: 0
        val byLang = t.langMode != VideoLang.ANY && t.langs.isNotEmpty()
        val guessed = HashMap<String, Boolean>()
        fun fits(id: String, title: String, sec: Long, short: Boolean) = id !in skip && RemakeFind.fitsVideo(sec, short, t.maxSec, min) &&
            (!byLang || synchronized(guessed) { guessed.getOrPut(id) { VideoLang.ok(t.langMode, t.langs, VideoLang.guess(title), title) } })
        fun ok(v: Video) = fits(v.id, v.title, v.duration, v.isShort)
        fun of(v: Video) = RFound(v.id, v.url, v.title, v.channel, maxOf(0L, v.duration) * 1000, v.views, "https://i.ytimg.com/vi/${v.id}/mqdefault.jpg", v.isShort, v.uploadText)
        val (links, names) = TopicLogic.channels(t.channels)
        val own = ArrayList<RFound>()
        for (u in links) {
            tick()
            say(t("канал ", "channel ") + u.substringAfterLast('/'))
            runCatching { YouTube.importList(u, 60, SearchFilters(period = t.period), stop, shorts = t.shape == "v") }
                .onSuccess { l -> own += l.filter { ok(it) }.map { of(it).let { f -> if (f.channel.isBlank()) f.copy(channel = u.substringAfterLast('/')) else f } } }
                .onFailure { e -> if (e is CancellationException) throw e; RemakeLog.w("", "channel $u: ${e.message}") }
        }
        // texts throw out many: search with a reserve
        val limit = (t.count * (if (t.strict < 2) 4 else 2) * (if (t.shape.isEmpty()) 2 else 3) / 2).coerceIn(60, 1200)
        val tag = if (TopicLogic.shorts(t)) " shorts" else ""
        val q = (names + t.queries).map { if ("short" in it.lowercase() || "шортс" in it.lowercase()) it else it + tag }.distinctBy { it.lowercase() }
        val sf = SearchFilters(limit = limit, period = t.period, country = VideoLang.country(t.langMode, t.langs))
        val short = if (t.shape == "h") emptyList() else ShortsSearch.search((names + t.queries).distinctBy { it.lowercase() }, sf, stop, { ok(it) }) { n, s -> tick(); say(t("ищу шортсы: $n · $s", "searching Shorts: $n · $s")) }
        BgTasks.checkpoint()
        // the ordinary search gives almost no vertical videos: only when the Shorts are few or longer ones are wanted
        val videos = if (TopicLogic.shorts(t) && short.size >= t.count) emptyList() else YouTube.search(q, sf, stop, { !ok(it) }) { n, s -> tick(); say(t("ищу: $n · $s", "searching: $n · $s")) }
        BgTasks.checkpoint()
        val pairs = short.map { "s" + it.query to of(it) } + videos.map { it.query to of(it) }
        val recs = if (!t.graph) emptyList() else {
            val from = (own.distinctBy { it.id }.take(10) + TopicLogic.mix(pairs)).distinctBy { it.id }.filterNot { TopicLogic.stopped(it, words) }.map { it.id }
            walk(t, from, say) { x -> x.url.isNotEmpty() && fits(x.id, x.title, x.duration, x.isShort) && !TopicLogic.stopped(ofRec(x, 0), words) }
        }
        BgTasks.checkpoint()
        val all = (own.distinctBy { it.id } + TopicLogic.mix(pairs + recs.map { "\u0000${it.depth}" to it })).distinctBy { it.id }.filterNot { TopicLogic.stopped(it, words) }
        RemakeLog.i("", "theme ${t.name}: channels ${own.size}, shorts ${short.size}, search ${videos.size} by ${q.size} queries, recommendations ${recs.size}, to check ${all.size}")
        if (all.isEmpty()) error(t("Новых видео не нашлось. Измените запрос, возьмите период больше или нажмите «Забыть показанные».", "No new videos. Change the request, take a longer period or tap \"Forget the shown ones\"."))
        val good = ArrayList<RFound>()
        val out = ArrayList<RFound>()
        val blind = ArrayList<RFound>()
        val unsure = ArrayList<RFound>()
        val looks = t.strict < 2 || t.shape.isNotEmpty()
        // Throwable: a phone the library was not built for has no native part of it
        val scan = if (t.strict >= 2) null else try { TextScan(Lumen.app) } catch (e: Throwable) { RemakeLog.w("", "text detector: ${e.javaClass.simpleName}: ${e.message}"); null }
        try {
            for (part0 in all.chunked(TopicLogic.PART)) {
                if (good.size >= t.count) break
                BgTasks.checkpoint()
                say(t("проверяю видео: подходит ${good.size} из ${t.count}", "checking the videos: ${good.size} of ${t.count} fit"))
                val frames = if (looks) frames(part0) else emptyMap()
                var part = part0
                if (t.shape.isNotEmpty()) {
                    val (fit, not) = shapes(part0, frames).partition { TopicLogic.shapeOk(t.shape, it.shape) }
                    part = fit
                    not.forEach { f -> frames[f.id]?.forEach { it.recycle() } }
                    val (no, dark) = not.map { it.copy(why = "shape") }.partition { it.shape != Shape.UNKNOWN }
                    out += no
                    unsure += dark
                }
                val lv = if (scan == null) emptyMap() else try { texts(scan, part, frames) } catch (e: Exception) { if (e is CancellationException) throw e; RemakeLog.w("", "text check: ${e.message}"); emptyMap() }
                val (yes0, no) = if (t.strict >= 2) part to emptyList() else TopicLogic.split(part.mapIndexed { k, f -> f.copy(text = lv[k] ?: -1) }, t.strict)
                out += no
                val yes = byPage(t, min, byLang, words, yes0.take(t.count - good.size), out)
                // a part nothing of which could be checked waits: shown only when the whole check does not work
                if (t.strict < 2 && lv.isEmpty()) blind += yes else good += yes
                if (good.isEmpty() && blind.size >= t.count) break
            }
        } finally {
            scan?.close()
        }
        if (good.isEmpty() && out.none { it.text >= 0 }) good += blind else out += blind
        val list = good.take(t.count)
        RemakeLog.i("", "theme ${t.name}: ${list.size} fit, ${out.count { it.text > 0 }} dropped with texts, ${out.count { it.why == "shape" }} of another shape, ${unsure.size} of unknown shape, ${out.count { it.why == "length" }} of another length, ${out.count { it.why == "old" }} too old, ${out.count { it.why.length == 2 }} in another language")
        // those with texts are not looked at again tomorrow; a looser choice later may want them, then "forget the shown ones"
        remember((list + out).map { SeenVideo(it.id, it.title, it.url) })
        // the shape could not be told (no network?): to be looked at by hand, and by the next search again
        setDropped(t.id, TopicLogic.addOut(dropped(t.id), out + unsure))
        if (list.isEmpty()) error(t("Ни одно найденное видео не прошло фильтры: они лежат в «Отсеянных» этой темы с причиной. Можно смягчить фильтры в её настройках.", "No found video passed the filters: they are in \"Dropped\" of this theme with the reason. You can loosen the filters in its settings."))
        setFound(t.id, TopicLogic.merge(found(t.id), list, marks.ids, now))
        return list.size
    }

    /** Search queries of the theme: new ones from Gemini every three days, else the old ones or the request itself. */
    private fun queries(t: RTopic, say: (String) -> Unit): RTopic {
        val ask = t.request.ifBlank { t.name }.trim()
        val key = TopicLogic.queryKey(t)
        if (t.queries.isNotEmpty() && t.queriesFor == key && System.currentTimeMillis() - t.queriesAt < TopicLogic.QUERIES_MS) return t
        say(t("Gemini придумывает запросы…", "Gemini thinks up the queries…"))
        val old = if (t.queriesFor == key) t.queries else emptyList()
        val got = runCatching {
            val text = Prompts.get("remake_topic").replace("{old}", old.joinToString("; ").ifBlank { "—" }).replace("{length}", TopicLogic.lengthWords(t)).replace("{request}", ask) +
                if (key == ask) "" else (if (t.langMode == VideoLang.ONLY) "\nНужны видео только на этих языках, запросы пиши тоже только на них: " else "\nНе нужны видео на этих языках, запросов на них не пиши: ") + t.langs.joinToString(", ") { java.util.Locale(it).getDisplayLanguage(java.util.Locale("ru")) }
            RemakeJob.ask("", "queries", RemakePrefs.models(RemakePrefs.opt.model, true)) { m ->
                Llm.complete(Provider.GEMINI, m, "", text, json = true, maxTokens = 3000, task = "remake_topic", schema = TopicLogic.QUERY_SCHEMA, neighbours = false, light = true)
            }.text.let { a -> RemakeFind.parseAnswer(a, null).queries }
        }.getOrElse { e -> if (e is CancellationException) throw e; RemakeLog.w("", "queries: ${e.message}"); emptyList() }
        RemakeLog.i("", "theme ${t.name}: queries $got")
        val q = got.ifEmpty { old }.ifEmpty { listOf(ask.take(100)) }
        val n = t.copy(queries = q, queriesAt = if (got.isEmpty()) 0 else System.currentTimeMillis(), queriesFor = key)
        edit(t.id) { it.copy(queries = n.queries, queriesAt = n.queriesAt, queriesFor = n.queriesFor) }
        return n
    }

    /** [WnItem.isShort] is also true for any video up to a minute: that says nothing of its shape. */
    private fun ofRec(x: WnItem, depth: Int) = RFound(x.id, x.url, x.title, x.channel, maxOf(0L, x.duration) * 1000, x.views, "https://i.ytimg.com/vi/${x.id}/mqdefault.jpg", x.isShort && x.duration !in 1..60, x.uploadText, depth = depth)

    /** Fitting videos from the graph of recommendations; Gemini leaves those on the theme, since the graph drifts away from it. */
    private fun walk(t: RTopic, seeds: List<String>, say: (String) -> Unit, ok: (WnItem) -> Boolean): List<RFound> {
        val start = YtQuery.periodStart(t.period, System.currentTimeMillis())
        var opened = 0
        val got = RecWalk.walk(seeds, t.depth, t.pages, { x: WnItem -> x.id }) { d, ids ->
            BgTasks.checkpoint()
            say(t("рекомендации: глубина $d из ${t.depth}, страниц ${opened + ids.size} из ${t.pages}", "recommendations: depth $d of ${t.depth}, pages ${opened + ids.size} of ${t.pages}"))
            opened += ids.size
            val pages = Par.map(ids) { _, id -> WatchNext.get(id).items }
            RemakeLog.i("", "graph depth $d: ${ids.size} pages, ${pages.count { it == null }} failed, ${pages.sumOf { it?.size ?: 0 }} videos")
            pages.map { l -> l.orEmpty().filter { ok(it) && !(start > 0 && it.uploadMs in 1 until start) } }
        }.map { (d, x) -> ofRec(x, d) }
        BgTasks.checkpoint()
        if (got.isEmpty()) return got
        val part = TopicLogic.mix(got.map { it.depth.toString() to it }).take(200)
        say(t("Gemini убирает рекомендации не по теме…", "Gemini drops recommendations off the theme…"))
        val pick = runCatching {
            RemakeJob.ask("", "graph pick", RemakePrefs.models(RemakePrefs.opt.model, true)) { m ->
                Llm.complete(Provider.GEMINI, m, "", RemakeFind.pickPrompt(Prompts.get("remake_pick"), t.request.ifBlank { t.name }, part, part.size),
                    json = true, maxTokens = 3000, task = "remake_pick", schema = RemakeFind.PICK_SCHEMA, neighbours = false, light = true)
            }.text.let { RemakeFind.parsePick(it, part.size, part.size) }
        }.getOrElse { e -> if (e is CancellationException) throw e; RemakeLog.w("", "graph pick: ${e.message}"); emptyList() }
        RemakeLog.i("", "graph: ${got.size} fit, ${pick.size} of ${part.size} on the theme")
        return if (pick.isEmpty()) part else pick.map { part[it] }
    }

    /** [l] with the shape and, for [text], the texts on the picture of every video. */
    internal fun look(l: List<RFound>, text: Boolean): List<RFound> {
        val f = frames(l)
        val s = shapes(l, f)
        if (!text) return s
        val scan = try { TextScan(Lumen.app) } catch (e: Throwable) { RemakeLog.w("", "text detector: ${e.message}"); return s }
        return scan.use { texts(it, s, f) }.let { lv -> s.mapIndexed { k, x -> x.copy(text = lv[k] ?: -1) } }
    }

    /** Three frames of every video by its id. */
    private fun frames(part: List<RFound>): Map<String, List<Bitmap>> {
        val got = Par.map(part.flatMap { f -> (1..3).map { f.id to it } }, 8) { _, (id, k) -> frame(id, k) }
        return part.indices.associate { n -> part[n].id to (0..2).mapNotNull { got[n * 3 + it] } }
    }

    /** Shapes by the bars of the frames; where they do not tell, YouTube is asked whether it is a Short. */
    private fun shapes(part: List<RFound>, frames: Map<String, List<Bitmap>>): List<RFound> {
        val seen = part.map { f ->
            val l = frames[f.id].orEmpty()
            if (f.short) Shape.TALL else if (l.isEmpty()) Shape.UNKNOWN else {
                val (w, h) = l[0].width to l[0].height
                Shape.of(l.filter { it.width == w && it.height == h }.map { b -> IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) } }, w, h)
            }
        }
        val asked = Par.map(part.indices.filter { seen[it] == Shape.UNKNOWN }) { _, n -> n to Shape.ask(part[n].id) }.filterNotNull().toMap()
        BgTasks.checkpoint()
        RemakeLog.i("", "shapes: ${seen.count { it == Shape.TALL }} vertical, ${seen.count { it == Shape.WIDE }} horizontal by frames; by page ${asked.values.count { it == Shape.TALL }} / ${asked.values.count { it == Shape.WIDE }}, unknown ${asked.values.count { it == Shape.UNKNOWN }}")
        return part.mapIndexed { n, f -> f.copy(shape = asked[n] ?: seen[n]) }
    }

    /** The page of the video tells the language of the speech and the length YouTube did not give in the list; the rest goes to [out]. */
    private fun byPage(t: RTopic, min: Int, byLang: Boolean, stop: List<String>, l: List<RFound>, out: MutableList<RFound>): List<RFound> {
        val ask = l.filter { byLang || it.durMs <= 0 }
        if (ask.isEmpty()) return l
        val got = ask.map { it.id }.zip(Par.map(ask) { _, f -> WatchNext.get(f.id) }).toMap()
        BgTasks.checkpoint()
        val start = YtQuery.periodStart(t.period, System.currentTimeMillis())
        return l.mapNotNull { f ->
            val p = got[f.id] ?: return@mapNotNull f
            val x = f.copy(durMs = if (f.durMs <= 0 && p.duration > 0) p.duration * 1000 else f.durMs, channel = f.channel.ifBlank { p.channel }, title = f.title.ifBlank { p.title },
                views = if (f.views < 0) p.views else f.views, upload = f.upload.ifBlank { if (p.uploadMs > 0) Fmt.isoDay(p.uploadMs) else "" })
            val lang = VideoLang.code(p.speech)
            when {
                byLang && lang.isNotEmpty() && !VideoLang.ok(t.langMode, t.langs, lang, f.title) -> { out += x.copy(why = lang); null }
                x.durMs > 0 && !RemakeFind.fitsVideo(x.durMs / 1000, false, t.maxSec, min) -> { out += x.copy(why = "length"); null }
                start > 0 && p.uploadMs in 1 until start -> { out += x.copy(why = "old"); null }
                TopicLogic.stopped(x, stop) -> null
                else -> x
            }
        }
    }

    /** The largest text on three frames of every video, found on the phone itself; no frames or no detector — not in the answer. */
    private fun texts(scan: TextScan, part: List<RFound>, frames: Map<String, List<Bitmap>>): Map<Int, Int> {
        val out = HashMap<Int, Int>()
        var ms = 0L
        for (n in part.indices) {
            BgTasks.checkpoint()
            for ((k, b) in frames[part[n].id].orEmpty().withIndex()) {
                val pic = middle(b, part[n].short || part[n].shape == Shape.TALL)
                val t0 = System.currentTimeMillis()
                val boxes = scan.boxes(pic)
                ms += System.currentTimeMillis() - t0
                pic.recycle()
                val lv = TextBoxes.level(boxes)
                if (lv > (out[n] ?: -1)) out[n] = lv
                if (lv > 0) RemakeLog.i("", "text $lv on ${part[n].id} frame $k: " + boxes.take(4).joinToString(" ") { "%.0fx%.1f@%.0f,%.0f".format(Locale.US, it.w * 100, it.h * 100, it.x0 * 100, it.y0 * 100) })
            }
        }
        val count = part.sumOf { frames[it.id].orEmpty().size }
        RemakeLog.i("", "text check: ${part.size} videos, $count frames, ${if (count > 0) ms / count else 0} ms each")
        return out
    }

    /** The picture without the bars YouTube puts around it in a 4:3 frame. */
    private fun middle(b: Bitmap, short: Boolean): Bitmap {
        val w = if (short) (b.height * 9 / 16).coerceAtMost(b.width) else b.width
        val h = if (short) b.height else (b.width * 9 / 16).coerceAtMost(b.height)
        if (w == b.width && h == b.height) return b
        return Bitmap.createBitmap(b, (b.width - w) / 2, (b.height - h) / 2, w, h).also { if (it !== b) b.recycle() }
    }

    /** Frame [k] (1…3) that YouTube itself takes from the video. */
    private fun frame(id: String, k: Int): Bitmap? = runCatching {
        val c = URL("https://i.ytimg.com/vi/$id/hq$k.jpg").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        try {
            if (c.responseCode != 200) null else c.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally {
            c.disconnect()
        }
    }.getOrNull()
}

/** Background work of the section: the morning search, its notification, the line of videos after a limit is renewed. */
class RemakeMorningJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        Lumen.init(this)
        when (params.extras.getString("kind")) {
            "find" -> RemakeTopics.runMorning(applicationContext, params.extras.getLong("at")) { again -> jobFinished(params, again) }
            "note" -> { RemakeTopics.note(applicationContext); return false }
            "line" -> {
                RemakeBatch.kick(applicationContext)
                // Android lets the work go on while the job is held
                Thread {
                    do Thread.sleep(5000) while (!stopped && RemakeBatch.busy())
                    if (!stopped) jobFinished(params, false)
                }.apply { isDaemon = true; start() }
            }
            else -> return false
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return true
    }
}
