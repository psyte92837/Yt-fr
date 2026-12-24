/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** A video found for a batch; [gemini] — its link came from Gemini's own answer (and opened on YouTube). */
data class RFound(
    val id: String, val url: String, val title: String, val channel: String, val durMs: Long, val views: Long, val thumb: String,
    val short: Boolean, val upload: String = "", val gemini: Boolean = false,
    /** Text put on the picture: −1 not checked, 0 none, 1 small (a mark, a nick), 2 large. */
    val text: Int = -1,
    /** [Shape]. */
    val shape: Int = Shape.UNKNOWN,
    /** Steps by recommendations from the search to it (0 — found by the search itself). */
    val depth: Int = 0,
    /** Why it was dropped, when not for its texts: "shape" or the code of a language. */
    val why: String = ""
)

/**
 * The last search of the batch tab: what was asked, what was found and what the author ticked. [links] — how many video
 * links Gemini sent, [fake] — how many of them do not open on YouTube.
 */
data class RSearch(val request: String = "", val source: String = "", val count: Int = RemakeFind.COUNT, val maxSec: Int = RemakeFind.MAX_SEC,
                   val found: List<RFound> = emptyList(), val picked: Set<String> = emptySet(), val queries: List<String> = emptyList(), val at: Long = 0,
                   val links: Int = 0, val fake: Int = 0, val answer: String = "", val viewedAt: Long = 0)

/** What Gemini answered to the search: video links, search queries and channels. */
data class RAnswer(val ids: List<String>, val queries: List<String>, val channels: List<String>)

/**
 * Finding source videos for a batch, pure part. The author's prompt goes to Gemini as is (the link of a similar video
 * first, no quotes) and asks for links; every link is checked on YouTube, since Gemini cannot see YouTube and often
 * makes them up. When the real ones are too few, the app searches YouTube with the queries and channels of the same
 * answer, and Gemini picks the best of what was found by the titles.
 */
object RemakeFind {
    const val COUNT = 30
    val COUNTS = listOf(5, 10, 20, 30, 50, 100)
    /** Longest source, seconds: Shorts, up to 3 minutes, up to the limit of the section. */
    const val MAX_SEC = 600
    val LENGTHS = listOf(60, 180, 600)

    fun lengthName(sec: Int): String = when {
        sec < 60 -> t("до $sec с", "up to $sec s")
        sec % 60 != 0 -> t("до ${sec / 60}:${"%02d".format(sec % 60)}", "up to ${sec / 60}:${"%02d".format(sec % 60)}")
        else -> t("до ${sec / 60} мин", "up to ${sec / 60} min")
    }

    fun findPrompt(template: String, request: String, count: Int, maxSec: Int, source: String): String =
        template.replace("{source}", if (source.isBlank()) "" else source.trim() + " ")
            .replace("{count}", count.toString())
            .replace("{length}", if (maxSec <= 60) ", короткие вертикальные шортсы" else ", не длиннее ${maxSec / 60} мин")
            .replace("{request}", request.trim().ifBlank { if (source.isBlank()) "Найди интересные шортсы" else "Найди похожие шортсы" })
            .trim()

    val FIND_SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"links":{"type":"ARRAY","items":{"type":"STRING"}},""" +
        """"queries":{"type":"ARRAY","items":{"type":"STRING"}},"channels":{"type":"ARRAY","items":{"type":"STRING"}}},"required":["links","queries"]}""")

    private val ID = Regex("""(?:youtu\.be/|[?&]v=|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""")

    /** Ids of every video link in [s], in order, without repeats. */
    fun ids(s: String): List<String> = ID.findAll(s).map { it.groupValues[1] }.distinct().toList()

    /** The answer: JSON of [FIND_SCHEMA], or plain text with links (a prompt changed in ⚙ may ask for that). */
    fun parseAnswer(answer: String, sourceId: String?): RAnswer {
        val o = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() }
        fun list(k: String) = o?.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        fun clean(l: List<String>) = l.map { it.replace(Regex("\\s+"), " ").trim().trim('"', '«', '»', '`', '@') }
            .filter { it.length in 2..120 && !it.contains("://") }.distinctBy { it.lowercase() }.take(10)
        val ids = (ids(list("links").joinToString(" ")) + ids(answer)).distinct().filter { it != sourceId }
        return RAnswer(ids, clean(list("queries")), clean(list("channels")))
    }

    /** A video the batch can take: known length up to [maxSec], not a live stream, not the source itself. */
    fun fits(durSec: Long, maxSec: Int, id: String, sourceId: String?): Boolean = durSec in 1..maxSec.toLong() && id != sourceId

    /** The same for a found video: YouTube does not tell the length of a Short on the Shorts tab of a channel. */
    fun fitsVideo(durSec: Long, short: Boolean, maxSec: Int, minSec: Int = 0): Boolean = durSec in maxOf(1L, minSec.toLong())..maxSec.toLong() || (short && durSec <= 0)

    /** Queries for the search on YouTube: Gemini's own, its channels, or the request itself. */
    fun searchQueries(a: RAnswer, request: String, maxSec: Int): List<String> {
        val tag = if (maxSec <= 60) " shorts" else ""
        val q = a.queries + a.channels.map { it + tag }
        return q.ifEmpty { listOfNotNull(request.trim().takeIf { it.isNotEmpty() }?.take(100)) }.distinctBy { it.lowercase() }.take(10)
    }

    fun pickPrompt(template: String, request: String, found: List<RFound>, count: Int): String =
        template.replace("{count}", count.toString()).replace("{list}", found.withIndex().joinToString("\n") { (i, f) ->
            "${i + 1}. ${f.title.replace('\n', ' ').take(110)} — ${f.channel.take(40)} — ${StudioEdit.clock(f.durMs)}" + if (f.views > 0) " — ${f.views}" else ""
        }).replace("{request}", request.trim().ifBlank { "похожие шортсы" })

    val PICK_SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"picked":{"type":"ARRAY","items":{"type":"INTEGER"}}},"required":["picked"]}""")

    /** Indexes (from 0) of the picked videos among [n], best first, at most [count]; empty when the answer has none. */
    fun parsePick(answer: String, n: Int, count: Int): List<Int> {
        val o = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        val a = o.optJSONArray("picked") ?: return emptyList()
        return (0 until a.length()).map { a.optInt(it) - 1 }.filter { it in 0 until n }.distinct().take(count)
    }

    // ---------- saved search ----------

    fun searchJson(s: RSearch): String = JSONObject().put("request", s.request).put("source", s.source).put("count", s.count).put("maxSec", s.maxSec)
        .put("at", s.at).put("queries", JSONArray(s.queries)).put("links", s.links).put("fake", s.fake).put("answer", s.answer).put("viewed", s.viewedAt).put("picked", JSONArray(s.picked.toList()))
        .put("found", JSONArray().apply {
            s.found.forEach { f ->
                put(JSONObject().put("id", f.id).put("url", f.url).put("title", f.title).put("channel", f.channel).put("dur", f.durMs)
                    .put("views", f.views).put("thumb", f.thumb).put("short", f.short).put("upload", f.upload).put("gemini", f.gemini).put("text", f.text)
                    .put("shape", f.shape).put("depth", f.depth).put("why", f.why))
            }
        }).toString()

    fun searchFrom(s: String): RSearch = runCatching {
        val o = JSONObject(s)
        fun strings(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val found = o.optJSONArray("found")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { f ->
                val id = f.optString("id").ifBlank { return@mapNotNull null }
                RFound(id, f.optString("url"), f.optString("title"), f.optString("channel"), f.optLong("dur"), f.optLong("views", -1), f.optString("thumb"),
                    f.optBoolean("short"), f.optString("upload"), f.optBoolean("gemini"), f.optInt("text", -1), f.optInt("shape", Shape.UNKNOWN), f.optInt("depth"), f.optString("why"))
            }
        }.orEmpty()
        RSearch(o.optString("request"), o.optString("source"), o.optInt("count", COUNT), o.optInt("maxSec", MAX_SEC), found,
            strings("picked").filter { p -> found.any { it.id == p } }.toSet(), strings("queries"), o.optLong("at"),
            o.optInt("links"), o.optInt("fake"), o.optString("answer"), o.optLong("viewed"))
    }.getOrDefault(RSearch())

    /**
     * The original of [i] downloaded before: the first other video of [items] with the same YouTube video and quality whose
     * project (or unfinished download) still has the file. (that video, the file) or null.
     */
    fun reuse(items: List<RItem>, i: RItem, file: (RItem) -> File? = ::originalOf): Pair<RItem, File>? {
        val vid = YtQuery.videoIdFromUrl(i.url) ?: return null
        return items.asSequence().filter { it.id != i.id && it.opt.quality == i.opt.quality && YtQuery.videoIdFromUrl(it.url) == vid }
            .mapNotNull { o -> file(o)?.takeIf { it.length() > 0 }?.let { o to it } }.firstOrNull()
    }

    private fun originalOf(o: RItem): File? {
        val ctx = Lumen.app
        o.project.takeIf { it.isNotEmpty() }?.let { File(StudioEditStore.dir(ctx, it), StudioEditStore.BASE) }?.takeIf { it.exists() }?.let { return it }
        return File(RemakeJob.root, "${o.id}/source.mp4").takeIf { it.exists() }
    }

    // ---------- the line of videos ----------

    /** Id of the [k]-th video of a batch: letters and digits only, others are dropped when the history is read. */
    fun itemId(ts: String, k: Int): String = "r${ts}n%03d".format(k)

    /** The next video of [queue] to make: the first one still in [items] and not done. */
    fun next(queue: List<String>, items: Map<String, RItem>): String? = queue.firstOrNull { items[it]?.done == false }

    /** How a batch stands: (done, failed, all). */
    fun progress(batch: String, items: List<RItem>): Triple<Int, Int, Int> {
        val mine = items.filter { it.batch == batch }
        return Triple(mine.count { it.done }, mine.count { !it.done && it.error.isNotBlank() }, mine.size)
    }
}

/**
 * Batches: the search of source videos as a background task and the line ("conveyor") of videos made one after
 * another with the same prompt and choices. The line survives a restart of the app; a spent daily limit of Gemini or a
 * bad key pauses it instead of failing every video that is left.
 */
object RemakeBatch {
    const val FIND = "find"
    private val p get() = Lumen.prefs
    private val file: File get() = File(RemakeJob.root, "search.json")
    private val lock = Any()

    var search: RSearch
        get() = synchronized(lock) { if (file.exists()) RemakeFind.searchFrom(file.readText()) else RSearch() }
        set(v) = synchronized(lock) { file.writeText(RemakeFind.searchJson(v)) }

    fun findTask(): BgTasks.Task? = RemakeJob.task(FIND)

    /** The model that finds videos: its own setting, or the one that writes the text. */
    var model: String
        get() = p.getString("remake_find_model", "") ?: ""
        set(v) = p.edit().putString("remake_find_model", v).apply()

    /** Searches videos for [request] (or like [source]) in the background; the result goes to [search]. */
    fun find(ctx: Context, request: String, source: String, count: Int, maxSec: Int, onEnd: (Throwable?) -> Unit) {
        if (findTask() != null) return
        val app = ctx.applicationContext
        val key = RemakeJob.PREFIX + FIND
        search = search.copy(request = request, source = source, count = count, maxSec = maxSec)
        BgTasks.run(app, key, t("Поиск видео для пачки", "Finding videos for a batch"), RemakeActivity.intent(app), { task ->
            fun say(s: String) = BgTasks.progress(key, s)
            if (Llm.geminiKey() == null) error(t("Нужен ключ Gemini: Настройки → ИИ → Google Gemini.", "A Gemini key is needed: Settings → AI → Google Gemini."))
            val srcId = YtQuery.videoIdFromUrl(source)
            val ask = RemakeFind.findPrompt(Prompts.get("remake_find"), request, count, maxSec, source)
            RemakeLog.i("", "batch search · $count · up to $maxSec s\nsent: $ask")
            say(t("Спрашиваю Gemini…", "Asking Gemini…"))
            val chosen = model.ifBlank { RemakePrefs.opt.model }
            val answer = runCatching {
                RemakeJob.ask("", "batch search", RemakePrefs.models(chosen, false, own = model.isNotBlank())) { m ->
                    Llm.complete(Provider.GEMINI, m, "", ask, json = true, maxTokens = 6000, task = "remake_find", schema = RemakeFind.FIND_SCHEMA, neighbours = false)
                }.text
            }.getOrElse { e -> if (e is CancellationException) throw e; RemakeLog.w("", "batch search: ${e.message}"); "" }
            RemakeLog.i("", "answer: " + answer.take(3000))
            val a = RemakeFind.parseAnswer(answer, srcId)
            RemakeLog.i("", "links ${a.ids.size} · queries ${a.queries} · channels ${a.channels}")
            // every link of Gemini is opened on YouTube: made-up ones do not open
            val stop = AtomicBoolean(false)
            val checked = AtomicInteger(0)
            val ids = a.ids.take(maxOf(count * 2, 20))
            val real = Par.map(ids, 4, stop) { _, id ->
                if (task.cancelled) stop.set(true)
                say(t("Проверяю ссылки Gemini: ${checked.incrementAndGet()} из ${ids.size}", "Checking Gemini's links: ${checked.get()} of ${ids.size}"))
                val s = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id")
                RFound(id, "https://www.youtube.com/watch?v=$id", s.name.orEmpty(), s.uploaderName.orEmpty(), s.duration * 1000, s.viewCount,
                    "https://i.ytimg.com/vi/$id/mqdefault.jpg", s.isShortFormContent || s.duration in 1..60, s.textualUploadDate.orEmpty(), gemini = true)
            }
            BgTasks.checkpoint()
            val opened = real.filterNotNull()
            val fake = ids.size - opened.size
            val good = opened.filter { RemakeFind.fits(it.durMs / 1000, maxSec, it.id, srcId) }.take(count)
            RemakeLog.i("", "Gemini links: ${ids.size}, open ${opened.size}, fit ${good.size}")
            var found = good
            var queries = emptyList<String>()
            if (good.size < count) {
                queries = RemakeFind.searchQueries(a, request, maxSec)
                if (queries.isNotEmpty()) {
                    val need = count - good.size
                    val sf = SearchFilters(limit = maxOf(need * 2, 40))
                    val short = if (maxSec > TopicLogic.SHORTS_SEC) emptyList() else ShortsSearch.search(queries, sf, stop, { true }) { n, q ->
                        if (task.cancelled) stop.set(true)
                        say(t("Ищу шортсы: найдено $n · $q", "Searching Shorts: $n found · $q"))
                    }.let { l ->
                        // the cards have no length
                        val pages = Par.map(l) { _, v -> WatchNext.get(v.id) }
                        l.mapIndexed { k, v -> pages[k]?.let { p -> v.copy(duration = p.duration, channel = p.channel) } ?: v }
                    }
                    BgTasks.checkpoint()
                    val videos = if (short.size >= need) short else short + YouTube.search(queries, sf, stop) { n, q ->
                        if (task.cancelled) stop.set(true)
                        say(t("Ищу на YouTube: найдено $n · $q", "Searching YouTube: $n found · $q"))
                    }
                    BgTasks.checkpoint()
                    val have = good.map { it.id }.toSet()
                    val fit = videos.distinctBy { it.id }.filter { RemakeFind.fitsVideo(it.duration, it.isShort, maxSec) && it.id != srcId && it.id !in have }.map {
                        RFound(it.id, it.url, it.title, it.channel, maxOf(0L, it.duration) * 1000, it.views, it.thumb.ifBlank { "https://i.ytimg.com/vi/${it.id}/mqdefault.jpg" }, it.isShort, it.uploadText)
                    }
                    RemakeLog.i("", "search ${queries.size} queries: found ${videos.size} (shorts ${short.size}), fit ${fit.size}")
                    val more = if (fit.size <= need) fit else {
                        say(t("Gemini выбирает лучшие из ${fit.size}…", "Gemini picks the best of ${fit.size}…"))
                        val pick = runCatching {
                            RemakeJob.ask("", "pick", RemakePrefs.models(chosen, false, own = model.isNotBlank())) { m ->
                                Llm.complete(Provider.GEMINI, m, "", RemakeFind.pickPrompt(Prompts.get("remake_pick"), request.ifBlank { source }, fit.take(150), need),
                                    json = true, maxTokens = 2000, task = "remake_pick", schema = RemakeFind.PICK_SCHEMA, neighbours = false, light = true)
                            }.text.let { RemakeFind.parsePick(it, minOf(fit.size, 150), need) }
                        }.getOrElse { e -> if (e is CancellationException) throw e; RemakeLog.w("", "pick: ${e.message}"); emptyList() }
                        // the order of the search is a fair choice too
                        if (pick.isEmpty()) fit.take(need) else pick.map { fit[it] }
                    }
                    found = good + more
                }
            }
            if (found.isEmpty()) error(if (answer.isBlank()) t("Gemini не ответил. Попробуйте позже или выберите другую модель в ⚙.", "Gemini did not answer. Try later or pick another model in ⚙.")
                else t("Ничего подходящего не нашлось. Напишите промпт иначе или разрешите видео длиннее.", "Nothing fitting was found. Word the prompt otherwise or allow longer videos."))
            // those voiced before stay in the list with a mark, but not ticked
            val marks = RemakeUsed.marks()
            search = search.copy(found = found, picked = found.map { it.id }.filter { marks.of(it) == RMark.NEW }.toSet(), queries = queries, at = System.currentTimeMillis(),
                links = ids.size, fake = fake, answer = answer.take(4000))
            found.size
        }, { e -> if (e !is CancellationException) RemakeLog.w("", "batch search failed: ${e.message}", e); onEnd(e) }) { onEnd(null) }
    }

    // ---------- the line ----------

    private const val QUEUE = "remake_queue"
    private const val PAUSE = "remake_queue_pause"

    val queue: List<String>
        get() = runCatching { JSONArray(p.getString(QUEUE, "[]")).let { a -> (0 until a.length()).map { a.optString(it) } } }.getOrDefault(emptyList())

    private fun setQueue(ids: List<String>) = p.edit().putString(QUEUE, JSONArray(ids.distinct()).toString()).apply()

    /** Why the line stands ("" — it goes). */
    val paused: String get() = p.getString(PAUSE, "") ?: ""
    /** When a line that stands on a daily limit goes on by itself (0 — only by hand). */
    val resumeAt: Long get() = if (autoResume) p.getLong("remake_queue_until", 0) else 0
    private fun pause(why: String, until: Long = 0) = p.edit().putString(PAUSE, why).putLong("remake_queue_until", until).apply()

    /** The line goes on by itself when the daily limit of Gemini is renewed. */
    var autoResume: Boolean
        get() = p.getBoolean("remake_auto_resume", true)
        set(v) = p.edit().putBoolean("remake_auto_resume", v).apply()

    private const val JOB_LINE = 49_203
    private fun wakeAt(ctx: Context, at: Long) = runCatching {
        val wait = maxOf(1000L, at - System.currentTimeMillis())
        ctx.getSystemService(android.app.job.JobScheduler::class.java).schedule(
            android.app.job.JobInfo.Builder(JOB_LINE, android.content.ComponentName(ctx, RemakeMorningJob::class.java)).setMinimumLatency(wait).setPersisted(true)
                .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_ANY)
                .setExtras(android.os.PersistableBundle().apply { putString("kind", "line") }).build())
    }.onFailure { RemakeLog.w("", "line job: ${it.message}") }

    private fun working() = BgTasks.running().any { it.key.startsWith(RemakeJob.PREFIX) && it.key != RemakeJob.PREFIX + FIND && it.key != RemakeJob.PREFIX + RemakeTopics.TASK &&
        it.key != RemakeJob.PREFIX + RemakeNews.TASK && it.key != RemakeJob.PREFIX + RemakeNews.MAKE }

    /** Videos of the line are being made or are about to be. */
    fun busy(): Boolean = paused.isEmpty() && (working() || queue.isNotEmpty())

    /** Videos of [found] made one by one with [prompt] and [opt]; returns the id of the batch. */
    fun add(ctx: Context, found: List<RFound>, prompt: String, opt: ROptions): String {
        val ts = synchronized(lock) { Thread.sleep(2); SimpleDateFormat("yyyyMMddHHmmssSSS", Locale.US).format(Date()) }
        val batch = "b$ts"
        val now = System.currentTimeMillis()
        // the first one on top of the history: it is made first
        val ids = found.mapIndexed { k, f ->
            RemakeJob.put(RItem(RemakeFind.itemId(ts, k), f.url, now - k, prompt, opt, state = "new", srcTitle = f.title, channel = f.channel, batch = batch)).id
        }
        RemakeLog.i("", "batch $batch: ${ids.size} videos · mode ${opt.mode} · model ${opt.model}")
        setQueue(queue + ids)
        pause("")
        kick(ctx)
        return batch
    }

    /** Starts the next video of the line when nothing else is being made. */
    fun kick(ctx: Context) {
        if (paused.isNotEmpty()) { if (resumeAt in 1..System.currentTimeMillis()) pause("") else return }
        if (working()) return
        val items = RemakeJob.list().associateBy { it.id }
        val left = queue.filter { items[it]?.done == false }
        if (left != queue) setQueue(left)
        RemakeFind.next(left, items)?.let { RemakeJob.go(ctx, it) }
    }

    /** A video has ended ([e] — its error): the line goes on, or stands on a spent limit or a stop. */
    fun ended(ctx: Context, id: String, e: Throwable?) {
        if (id in queue) {
            val llm = (e as? LlmException) ?: (e?.cause as? LlmException)
            when {
                e is CancellationException -> pause(t("Остановлено", "Stopped"))
                llm?.fatal == LlmErrors.Kind.DAILY -> {
                    // three minutes after midnight in California
                    val at = GeminiKeys.until(GeminiKeys.Why.DAILY, System.currentTimeMillis()) + 3 * 60_000L
                    pause(t("Дневной лимит Gemini: ", "Daily limit of Gemini: ") + (llm.message ?: "").take(160), at)
                    if (autoResume) wakeAt(ctx.applicationContext, at)
                }
                llm?.fatal != null -> pause(t("Лимит или ключ Gemini: ", "Gemini limit or key: ") + (llm.message ?: "").take(160))
                // done, or failed for its own reasons: it stays in the history, the line goes on
                else -> setQueue(queue - id)
            }
            if (paused.isNotEmpty()) RemakeLog.w(id, "the line is paused: $paused")
        }
        // the ended task leaves the list of running ones a moment later
        val app = ctx.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ kick(app) }, 800)
    }

    fun resume(ctx: Context) { pause(""); kick(ctx) }

    fun pauseLine() = pause(t("На паузе", "Paused"))

    /** Takes the videos that are left off the line; they stay in the history to be made one by one. */
    fun clear() { setQueue(emptyList()); pause("") }
}
