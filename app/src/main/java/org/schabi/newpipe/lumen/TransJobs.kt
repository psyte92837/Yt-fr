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
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** A job of "Translations": what videos to gather and how to translate them. */
data class TJob(
    val title: String = "", val query: String = "",
    /** Links, @names or names of channels, one per line. */
    val channels: String = "",
    val kind: String = JobLogic.SHORTS, val count: Int = 30, val minViews: Long = 0,
    /** any | week | month | m3 | m6 | year | custom ([from], [to] as yyyy-MM-dd). */
    val period: String = "any", val from: String = "", val to: String = "",
    /** Length in seconds, 0 — any. */
    val minSec: Int = 0, val maxSec: Int = 0,
    /** Language of the speech, "" — any but the one translated to. */
    val lang: String = "",
    /** Words of a title or a channel by commas: one of [must] has to be there, none of [stop] may. */
    val must: String = "", val stop: String = "",
    /** views | talk (comments) | hot (comments for views) | date | match | rise (gaining views now, at least [minSpeed] a day) */
    val sort: String = "views", val minSpeed: Long = 0, val perChannel: Int = 0, val skipKnown: Boolean = true,
    /** Translate at once; otherwise the list waits for a choice. */
    val auto: Boolean = true,
    /** "" | h6 | day | week */
    val repeat: String = "",
    /** Gemini words the queries in the languages of the videos. */
    val ai: Boolean = true, val queries: List<String> = emptyList(), val queriesFor: String = "",
    val opt: Dub.Opt = Dub.Opt(),
    /** More limits, 0 — none: views at most, subscribers of the channel, minutes of all videos of one run together. */
    val maxViews: Long = 0, val minSubs: Long = 0, val maxSubs: Long = 0, val totalMin: Int = 0,
    /** The same video uploaded again. */
    val noCopies: Boolean = true,
    val minTalk: Long = 0,
    /** Country whose YouTube is asked, "" — by [lang]. */
    val country: String = ""
) {
    /** The number of comments is asked for only when it decides something. */
    val talks: Boolean get() = minTalk > 0 || sort == JobLogic.TALK || sort == JobLogic.HOT
    val name: String get() = title.ifBlank { query }.ifBlank { channels.lines().firstOrNull { it.isNotBlank() }.orEmpty().trim().trimEnd('/').substringAfterLast('/') }.ifBlank { t("Задание", "Job") }
    val queryKey: String get() = "$query|$lang|${opt.target}"

    fun json(): String = JSONObject().put("title", title).put("query", query).put("channels", channels).put("kind", kind).put("count", count).put("minViews", minViews)
        .put("period", period).put("from", from).put("to", to).put("minSec", minSec).put("maxSec", maxSec).put("lang", lang).put("must", must).put("stop", stop).put("sort", sort)
        .put("minSpeed", minSpeed).put("perChannel", perChannel).put("skipKnown", skipKnown).put("auto", auto).put("repeat", repeat).put("ai", ai).put("queries", JSONArray(queries)).put("queriesFor", queriesFor)
        .put("opt", Dub.optJson(opt)).put("maxViews", maxViews).put("minSubs", minSubs).put("maxSubs", maxSubs).put("totalMin", totalMin).put("noCopies", noCopies).put("minTalk", minTalk).put("country", country).toString()

    companion object {
        fun from(s: String): TJob = runCatching { JSONObject(s) }.getOrDefault(JSONObject()).let { o ->
            TJob(o.optString("title"), o.optString("query"), o.optString("channels"), o.optString("kind", JobLogic.SHORTS), o.optInt("count", 30).coerceIn(1, JobLogic.MAX_COUNT), o.optLong("minViews"),
                o.optString("period", "any"), o.optString("from"), o.optString("to"), o.optInt("minSec"), o.optInt("maxSec"), o.optString("lang"), o.optString("must"), o.optString("stop"),
                o.optString("sort", "views"), o.optLong("minSpeed"), o.optInt("perChannel"), o.optBoolean("skipKnown", true), o.optBoolean("auto", true), o.optString("repeat"), o.optBoolean("ai", true),
                o.optJSONArray("queries")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(), o.optString("queriesFor"), Dub.optOf(o.optString("opt")),
                o.optLong("maxViews"), o.optLong("minSubs"), o.optLong("maxSubs"), o.optInt("totalMin"), o.optBoolean("noCopies", true), o.optLong("minTalk"), o.optString("country"))
        }
    }
}

/** A video found for a job; -1 and "" — not known yet. */
data class JobVideo(val vid: String, val title: String, val channel: String = "", val views: Long = -1, val sec: Long = -1, val upMs: Long = -1, val short: Boolean = false,
                    /** Views a day, and subscribers of the channel. */
                    val speed: Long = -1, val subs: Long = -1, val comments: Long = -1)

object JobLogic {
    const val SHORTS = "shorts"
    const val VIDEO = "video"
    const val ANY = "any"
    const val MAX_COUNT = 500
    const val RISE = "rise"
    const val TALK = "talk"
    const val HOT = "hot"
    /** Yandex takes nothing longer. */
    const val LONGEST = 4 * 3600
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    /** Days of publishing that fit, 0 — no border. */
    fun range(j: TJob, now: Long): Pair<Long, Long> = when (j.period) {
        "week" -> now - 7 * DAY to 0L
        "month" -> now - 30 * DAY to 0L
        "m3" -> now - 91 * DAY to 0L
        "m6" -> now - 182 * DAY to 0L
        "year" -> now - 365 * DAY to 0L
        "custom" -> maxOf(0L, Fmt.parseIsoDay(j.from)) to Fmt.parseIsoDay(j.to).let { if (it > 0) it + DAY else 0L }
        // what grows now came out lately
        else -> (if (j.sort == RISE) now - 30 * DAY else 0L) to 0L
    }

    /**
     * Views a day now: between two looks at the page when there was an earlier one ([was] views at [wasAt]) some hours ago,
     * otherwise on the average since the video came out. A video of a few hours counts as of half a day: its first views say little.
     */
    fun speed(views: Long, upMs: Long, now: Long, was: Long = -1, wasAt: Long = 0): Long = when {
        views < 0 -> -1
        was in 0..views && now - wasAt in 3 * HOUR..7 * DAY -> (views - was) * DAY / (now - wasAt)
        upMs <= 0 -> -1
        else -> views * DAY / maxOf(now - upMs, DAY / 2)
    }

    /** Views a day, more for a video that went beyond the subscribers of its channel: there the topic works, not the name. */
    fun rise(v: JobVideo): Double = v.speed * (if (v.subs > 0 && v.views > 0) Math.sqrt(v.views.toDouble() / v.subs).coerceIn(0.5, 3.0) else 1.0)

    /** In a list of [n] videos from the newest to the oldest — the first that came out before [at]; [up] tells when (null — not known). */
    fun older(n: Int, at: Long, up: (Int) -> Long?): Int {
        var a = 0
        var b = n
        while (a < b) {
            val m = (a + b) / 2
            // one that does not open is judged by its neighbours
            val t = (m until minOf(b, m + 3)).firstNotNullOfOrNull { up(it) } ?: return b
            if (t >= at) a = m + 1 else b = m
        }
        return a
    }

    /** Countries whose YouTube is asked. */
    fun places(j: TJob): List<String> = if (j.country == Regions.WORLD) Regions.world(j.lang) else listOf(place(j))
    private fun place(j: TJob) = j.country.takeIf { it != Regions.WORLD }.orEmpty().ifEmpty { QueryLang.country(j.lang) }

    /** The same period for the search of YouTube. */
    fun filters(j: TJob, now: Long, limit: Int): SearchFilters {
        val (from, to) = range(j, now)
        return SearchFilters(period = if (from > 0 || to > 0) "custom" else "any", from = if (from > 0) Fmt.isoDay(from) else "", to = if (to > 0) Fmt.isoDay(to - DAY) else "",
            excludeShorts = j.kind == VIDEO, limit = limit, country = place(j))
    }

    /** Why [v] does not fit ("" — it fits); what is not known yet does not count against it. */
    fun why(j: TJob, v: JobVideo, speech: String, now: Long): String {
        val (from, to) = range(j, now)
        val text = (v.title + " " + v.channel).lowercase()
        val must = TopicLogic.words(j.must)
        return when {
            v.views in 0 until j.minViews -> "views"
            j.maxViews > 0 && v.views > j.maxViews -> "famous"
            v.comments in 0 until j.minTalk -> "talk"
            v.subs >= 0 && (v.subs < j.minSubs || j.maxSubs > 0 && v.subs > j.maxSubs) -> "subs"
            j.sort == RISE && v.speed in 0 until j.minSpeed -> "speed"
            v.upMs > 0 && (v.upMs < from || to in 1..v.upMs) -> "date"
            // YouTube counts vertical videos up to three minutes as Shorts
            j.kind == SHORTS && !v.short && v.sec > TopicLogic.SHORTS_SEC || j.kind == VIDEO && v.short -> "kind"
            v.sec > 0 && (v.sec < j.minSec || j.maxSec > 0 && v.sec > j.maxSec || v.sec > LONGEST) -> "length"
            must.isNotEmpty() && must.none { it in text } || TopicLogic.words(j.stop).any { it in text } -> "words"
            speech.isNotEmpty() && (if (j.lang.isNotEmpty()) speech != j.lang else speech == j.opt.target && j.opt.source == Dub.AUTO) -> "lang"
            else -> ""
        }
    }

    fun whyName(w: String): String = when (w) {
        "views" -> t("мало просмотров", "too few views")
        "talk" -> t("мало комментариев", "too few comments")
        "famous" -> t("слишком много просмотров", "too many views")
        "subs" -> t("не тот размер канала", "another size of the channel")
        "copy" -> t("повторы", "repeated uploads")
        "total" -> t("сверх общей длительности", "over the total length")
        "speed" -> t("растут медленно", "growing slowly")
        "date" -> t("не тот период", "another period")
        "kind" -> t("не тот формат", "another format")
        "length" -> t("не та длина", "another length")
        "words" -> t("не те слова", "other words")
        "lang" -> t("не тот язык", "another language")
        "channel" -> t("много с одного канала", "too many of one channel")
        else -> t("не открылись", "did not open")
    }

    /** The same title and, to a couple of seconds, the same length: one video uploaded again. */
    fun isCopy(a: JobVideo, b: JobVideo): Boolean = a.sec > 0 && Math.abs(a.sec - b.sec) <= 2 && plain(a.title).let { it.length >= 8 && it == plain(b.title) }
    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** As many of [l] as fit into [TJob.totalMin], in its order; those too long for what is left are passed over. */
    fun within(j: TJob, l: List<JobVideo>, need: Int): List<JobVideo> {
        var left = if (j.totalMin > 0) j.totalMin * 60L else Long.MAX_VALUE
        return l.filter { v -> (maxOf(0, v.sec) <= left).also { if (it) left -= maxOf(0, v.sec) } }.take(need)
    }

    /** The limits in force, in words. */
    fun limits(j: TJob): List<String> = listOfNotNull(
        if (j.minSec > 0 || j.maxSec > 0) t("длина ", "length ") + listOfNotNull(j.minSec.takeIf { it > 0 }?.let { t("от ", "from ") + secs(it) }, j.maxSec.takeIf { it > 0 }?.let { t("до ", "to ") + secs(it) }).joinToString(" ") else null,
        if (j.minTalk > 0) t("комментариев от ", "comments from ") + Fmt.num(j.minTalk) else null,
        if (j.maxViews > 0) t("просмотров до ", "views up to ") + Fmt.num(j.maxViews) else null,
        if (j.minSubs > 0 || j.maxSubs > 0) t("подписчиков ", "subscribers ") + listOfNotNull(j.minSubs.takeIf { it > 0 }?.let { t("от ", "from ") + Fmt.num(it) }, j.maxSubs.takeIf { it > 0 }?.let { t("до ", "to ") + Fmt.num(it) }).joinToString(" ") else null,
        if (j.lang.isNotEmpty()) t("язык: ", "language: ") + Dub.langName(j.lang) else null, if (j.country.isNotEmpty()) Regions.countryName(j.country) else null,
        if (j.must.isNotBlank()) t("есть слова: ", "with words: ") + j.must else null, if (j.stop.isNotBlank()) t("без слов: ", "without words: ") + j.stop else null,
        if (j.perChannel > 0) t("с канала до ${j.perChannel}", "up to ${j.perChannel} of a channel") else null, if (j.totalMin > 0) t("всего до ", "up to ") + secs(j.totalMin * 60) + t("", " in total") else null)

    fun secs(s: Int): String = when {
        s < 60 || s % 60 != 0 && s < 300 -> "$s " + t("с", "s")
        s >= 3600 && s % 3600 == 0 -> "${s / 3600} " + t("ч", "h")
        else -> "${s / 60} " + t("мин", "min")
    }

    /** When a repeated job runs next, 0 — never by itself. */
    fun nextAt(j: TJob, last: Long): Long = if (last <= 0) 0 else when (j.repeat) { "h6" -> last + 6 * HOUR; "day" -> last + DAY; "week" -> last + 7 * DAY; else -> 0 }

    fun sorted(j: TJob, l: List<JobVideo>): List<JobVideo> = when (j.sort) { "views" -> l.sortedByDescending { it.views }; "date" -> l.sortedByDescending { it.upMs }; RISE -> l.sortedByDescending { rise(it) }; TALK -> l.sortedByDescending { it.comments }; HOT -> l.sortedByDescending { TalkCount.rate(it.comments, it.views) }; else -> l }

    const val PROMPT = "Пользователь ищет на YouTube видео, чтобы перевести их на другой язык.\nЧто ищет: {query}\nЯзык речи в видео: {lang}\n" +
        "Составь 3–6 коротких поисковых запросов, по которым YouTube найдёт именно это. Имена пиши так, как их пишут на языке видео (например, «Джо Диспенза» → «Joe Dispenza»). " +
        "Первый запрос — самый точный. Слово shorts, число роликов, просмотры и даты в запросы не добавляй.\nВерни строго JSON: {\"queries\":[\"...\"]}"
}

/** Runs the jobs: gathers videos in the background and puts them in the queue of [DubJob]. */
object TransJobs {
    const val TASK = "trans_job_queries"
    private const val PREFIX = "transjob:"
    private const val NOTE = 9_700
    private const val TRIES = 3
    private const val PAGES = 400

    fun finding(id: Long): BgTasks.Task? = BgTasks.running().firstOrNull { it.key == PREFIX + id }
    fun finding(): Boolean = BgTasks.has(PREFIX)

    /** Gathers up to [more] new videos for the job (0 — as many as it says). Main thread. */
    fun find(ctx: Context, id: Long, more: Int = 0) {
        if (finding(id) != null) return
        val app = ctx.applicationContext
        val key = PREFIX + id
        var label = t("Поиск для задания", "Search for a job")
        BgTasks.run(app, key, label, TransJobActivity.intent(app, id), { task ->
            val job = TransDb.job(id) ?: throw CancellationException()
            label = t("Задание: ", "Job: ") + job.j.name.take(50)
            TransDb.jobState(id, true, "", job.tries + 1)
            TransDb.log(label + t(" · ищу видео", " · looking for videos"))
            try {
                val (l, note) = collect(id, job.j, if (more > 0) more else job.j.count, task) { BgTasks.progress(key, it) }
                // a stopped search puts nothing in the queue
                if (task.cancelled) throw CancellationException()
                TransDb.addJobVideos(id, l, job.j)
                TransDb.jobState(id, false, note, 0, System.currentTimeMillis())
                TransDb.log("$label: $note")
                Triple(l.size, note, job.j)
            } catch (e: Throwable) {
                val msg = if (e is CancellationException || task.cancelled) t("Поиск остановлен", "The search was stopped") else NetWait.message(e).take(400)
                // the person may have started it again already
                if (finding(id).let { it == null || it === task }) TransDb.jobState(id, false, msg, 0, System.currentTimeMillis())
                TransDb.log("$label: $msg", bad = e !is CancellationException && !task.cancelled)
                if (e !is CancellationException && !task.cancelled) TransDb.log("⚙ " + TransReport.trace(e))
                throw e
            }
        }, { e -> if (e !is CancellationException) DubJob.failed(app, label, e); wake(app) }) { (n, note, j) ->
            if (j.auto) DubJob.pump(app) else note(app, id, t("Найдено видео: $n · ", "Videos found: $n · ") + j.name, t("Выберите, что переводить", "Choose what to translate") + "\n" + note)
            wake(app)
        }.ownReport = true
    }

    private fun queries(id: Long, j: TJob, say: (String) -> Unit): List<String> {
        if (j.query.isBlank()) return emptyList()
        /** Without an AI: the words of the person, translated into the language looked for. */
        fun plain(): List<String> {
            val l = listOf(QueryLang.to(j.query.trim(), j.lang))
            TransDb.log(t("Запрос: ", "Query: ") + l[0])
            TransDb.job(id)?.let { TransDb.saveJob(id, it.j.copy(queries = l, queriesFor = "")) }
            return l
        }
        if (!j.ai) return plain()
        if (j.queries.isNotEmpty() && j.queriesFor == j.queryKey) return j.queries
        val p = if (Llm.geminiKey() != null) Provider.GEMINI else Provider.active() ?: return plain()
        say(t("Подбираю запросы…", "Wording the queries…"))
        val got = runCatching {
            val text = Prompts.get(TASK).replace("{lang}", if (j.lang.isEmpty()) "любой, кроме языка перевода (" + Dub.langName(j.opt.target) + "), чаще всего английский" else Dub.langName(j.lang)).replace("{query}", j.query.trim().take(300))
            LlmJson.call(p, p.smartModel, "Отвечаешь только JSON.", text, TASK, "", 2_000, { s -> RemakeFind.parseAnswer(s, null).queries.takeIf { it.isNotEmpty() } }, schema = TopicLogic.QUERY_SCHEMA).value.take(6)
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            TransDb.log(t("Запросы от ИИ не получены, перевожу ваш текст: ", "No queries from the AI, translating your text: ") + e.message, bad = true)
            return plain()
        }
        TransDb.log(t("Запросы: ", "Queries: ") + got.joinToString("; "))
        TransDb.job(id)?.let { TransDb.saveJob(id, it.j.copy(queries = got, queriesFor = j.queryKey)) }
        return got
    }

    private fun collect(id: Long, job: TJob, need: Int, task: BgTasks.Task, say: (String) -> Unit): Pair<List<JobVideo>, String> {
        val now = System.currentTimeMillis()
        // the titles are in the language looked for, the conditions may be typed in another one
        val j = job.copy(must = QueryLang.words(job.must, job.lang), stop = QueryLang.words(job.stop, job.lang))
        val stop = AtomicBoolean(false)
        val cancelled = { task.cancelled.also { if (it) stop.set(true) } }
        val voiced = if (j.skipKnown) TransDb.voiced(j.opt.target).map { JobVideo(it.vid, it.title, it.channel, sec = it.sec) } else emptyList()
        val old = if (j.skipKnown) TransDb.knownVids(j.opt.target) else emptySet()
        val known = TransDb.jobVids(id) + old
        val met = HashSet<String>()
        val (from, _) = JobLogic.range(j, now)
        val rise = j.sort == JobLogic.RISE
        // the most discussed are looked for among the most viewed: no list of YouTube tells the comments
        val byViews = j.sort == "views" || j.sort == JobLogic.TALK
        val wide = j.sort == "date" || rise || j.sort == JobLogic.TALK || j.sort == JobLogic.HOT
        val all = LinkedHashMap<String, JobVideo>()
        val out = HashMap<String, Int>()
        var last: Throwable? = null
        fun of(v: Video) = JobVideo(v.id, v.title, v.channel, v.views, v.duration, v.uploadMs, v.isShort)
        fun fits(v: Video) = v.id !in known && JobLogic.why(j, of(v), "", now).isEmpty()
        fun take(l: List<Video>) = l.forEach { v ->
            if (v.id in old) met += v.id
            if (v.id in known || v.id in all) return@forEach
            val why = JobLogic.why(j, of(v), "", now)
            if (why.isEmpty()) all[v.id] = of(v) else out[why] = (out[why] ?: 0) + 1
        }
        /** One source that fails does not stop the others. */
        fun part(what: String, f: () -> List<Video>) {
            BgTasks.checkpoint()
            try {
                take(NetWait.run(cancelled, say, f))
            } catch (e: Exception) {
                if (e is CancellationException || e is InterruptedException || task.cancelled) throw e
                last = e
                TransDb.log("$what: " + YtBlock.message(e), bad = true)
            }
        }
        /** Several sources read at once; what they give is taken in their order. */
        fun parts(l: List<Pair<String, ((String) -> Unit) -> List<Video>>>) {
            if (l.isEmpty()) return
            BgTasks.checkpoint()
            val ready = java.util.concurrent.atomic.AtomicInteger(0)
            val tell = { s: String -> say(s + if (l.size > 1) t(" · готово ${ready.get()} из ${l.size}", " · ${ready.get()} of ${l.size} done") else "") }
            val got = Par.map(l, Par.readers) { _, (_, f) -> runCatching { NetWait.run(cancelled, tell) { f(tell) } }.also { ready.incrementAndGet() } }
            BgTasks.checkpoint()
            for ((x, r) in l.zip(got)) r?.onSuccess { take(it) }?.onFailure { e ->
                if (e !is Exception || e is CancellationException || e is InterruptedException) throw e
                last = e
                TransDb.log(x.first + ": " + YtBlock.message(e), bad = true)
            }
        }
        // a popular video may be far from the newest one
        val deep = (need * 20).coerceIn(300, 2000)
        val (links, names) = TopicLogic.channels(j.channels)
        val found = Par.map(names, Par.readers) { _, n ->
            BgTasks.checkpoint()
            say(t("Ищу канал: ", "Looking for the channel: ") + n)
            val c = try { NetWait.run(cancelled, say) { NameMatch.pick(n, TransScan.candidates(n)) ?: QueryLang.to(n, j.lang.ifEmpty { "en" }).takeIf { it != n }?.let { NameMatch.pick(it, TransScan.candidates(it)) } } } catch (e: Exception) { if (e is CancellationException || task.cancelled) throw e; last = e; null }
            TransDb.log(n + " → " + (c?.first?.let { it.name + " " + it.url } ?: t("канал не найден", "no channel found")), bad = c == null)
            c?.first?.url
        }.filterNotNull()
        BgTasks.checkpoint()
        /** The list as YouTube itself orders it; the popular ones are read only as far as needed. */
        fun feed(u: String, shorts: Boolean, top: Boolean, say: (String) -> Unit): List<Video> {
            val f = ListFeed(u, shorts, top)
            val l = ArrayList<Video>()
            while (!f.ended && l.size < deep) {
                BgTasks.checkpoint()
                val p = NetWait.run(cancelled, say) { f.next() }
                l += p
                say((if (f.playlist) t("Смотрю плейлист: ", "Reading the playlist: ") else t("Смотрю канал: ", "Reading the channel: ")) + t("${l.size} видео", "${l.size} videos"))
                // some of the found will not pass the check of their pages
                if (f.popular && (l.count { fits(it) } >= need * (if (wide) 4 else 2) + 20 || p.isNotEmpty() && p.all { it.views in 0 until j.minViews })) break
            }
            if (j.title.isBlank() && j.query.isBlank() && f.title.isNotBlank()) TransDb.job(id)?.let { if (it.j.title.isBlank()) TransDb.saveJob(id, it.j.copy(title = f.title.take(80))) }
            return l
        }
        fun channel(u: String, say: (String) -> Unit): List<Video> = if (ListFeed.isPlaylist(u)) feed(u, false, false, say) else (when (j.kind) { JobLogic.SHORTS -> listOf(true); JobLogic.VIDEO -> listOf(false); else -> listOf(true, false) }).flatMap { shorts ->
            fun old() = YouTube.importList(u, deep, JobLogic.filters(j, now, deep), stop, shorts = shorts) { n -> cancelled(); say(t("Смотрю канал: $n видео", "Reading the channel: $n videos")) }
            val top = (byViews || j.sort == JobLogic.HOT) && from <= 0
            // ordinary videos have their dates only in the list of the extractor
            val l = if (!shorts && !top) old() else try { feed(u, shorts, top, say) } catch (e: Exception) {
                if (e is CancellationException || e is InterruptedException || task.cancelled || NetWait.isDrop(e) || YtBlock.isBotCheck(e)) throw e
                TransDb.log(u + ": " + e.message, bad = true)
                old()
            }
            // the lists of Shorts have no dates: the end of the period is found by a few pages, not by all of them
            if (from <= 0 || l.size < 8 || l.any { it.uploadMs > 0 }) l else l.take(JobLogic.older(l.size, from) { i -> BgTasks.checkpoint(); runCatching { WatchNext.get(l[i].id).uploadMs.takeIf { it > 0 } }.getOrNull() })
        }
        val q = queries(id, j, say)
        fun search(l: List<String>, shorts: Boolean): List<Pair<String, ((String) -> Unit) -> List<Video>>> {
            // the same videos come for different queries, so each is read a little deeper than its share
            val places = JobLogic.places(j)
            val limit = (need * 9 / maxOf(1, l.size * places.size)).coerceIn(if (places.size > 1) 30 else 60, 800)
            return l.flatMap { one -> places.map { one to it } }.map { (one, place) ->
                val sf = JobLogic.filters(j, now, limit).copy(country = place)
                if (shorts) t("Поиск шортсов", "Search of Shorts") to { tell ->
                    ShortsSearch.search(listOf(one), sf, stop, { fits(it) }) { _, s -> cancelled(); tell(t("Ищу шортсы: $s", "Searching Shorts: $s")) }
                        // the search of Shorts itself keeps quiet about a lost connection
                        .also { if (it.isEmpty() && !NetWait.online()) throw java.net.UnknownHostException("youtube.com") }
                } else t("Поиск видео", "Search of videos") to { tell ->
                    YouTube.search(listOf(one), sf, stop, { !fits(it) }) { _, s -> cancelled(); tell(t("Ищу видео: $s", "Searching videos: $s")) }
                }
            }
        }
        fun kinds(l: List<String>) = (if (j.kind != JobLogic.VIDEO) search(l, true) else emptyList()) + if (j.kind != JobLogic.SHORTS) search(l, false) else emptyList()
        parts((links + found).distinct().map { u -> u to { tell: (String) -> Unit -> channel(u, tell) } } + kinds(q))
        if (q.isNotEmpty()) {
            // some of the found will not pass the check of their pages
            val few = { all.size < need * (if (wide) 4 else 2) }
            // one query soon repeats itself: what people ask YouTube about the same brings others
            if (few()) {
                val more = runCatching { Par.gate(); RecEngine.suggestions(q[0]) }.onFailure { if (it is CancellationException) throw it else L.w("trans", "suggestions: ${it.message}") }.getOrDefault(emptyList())
                for (l in more.filter { x -> q.none { it.equals(x, true) } }.take(8).chunked(4)) if (few()) parts(kinds(l))
            }
            // the channel of the person or the show itself, when it is surely the one
            if (few() && links.isEmpty() && names.isEmpty()) part(t("Канал по запросу", "Channel of the query")) {
                NameMatch.pick(q[0], TransScan.candidates(q[0]))?.takeIf { it.second }?.first?.let { c -> channel(c.url, say) }.orEmpty()
            }
            if (j.kind == JobLogic.SHORTS && all.size < need) parts(search(q, false))
        }
        BgTasks.checkpoint()
        if (all.isEmpty()) last?.let { throw it }

        // the page of a video tells what the lists do not: exact views, the date of a Short, its length and language
        // the list of Shorts of a channel tells no views: those are read before the choice, not left to the end
        val (blind, told) = if (byViews) all.values.partition { it.views < 0 } else emptyList<JobVideo>() to all.values.toList()
        val order = blind.take(PAGES / 2) + if (byViews) told.sortedByDescending { it.views } else told
        var read = 0
        // the newest and the growing ones can be chosen only among those whose pages were read
        val want = if (wide) need * 4 else need
        val good = ArrayList<JobVideo>()
        val of = HashMap<String, Int>()
        var cut: Throwable? = null
        for (part in order.take(maxOf(PAGES, need * 2)).chunked(if (Par.readers > 1) Par.readers * 2 else 8)) {
            if (read >= minOf(blind.size, PAGES / 2) && good.size >= want || cut != null) break
            read += part.size
            say(t("Проверяю видео: подходит ${minOf(good.size, need)} из $need", "Checking the videos: ${minOf(good.size, need)} of $need fit") + (if (good.size < need) t(", осталось найти ${need - good.size}", ", ${need - good.size} to find") else t(", выбираю лучшие", ", choosing the best")))
            // the pages kept from the last time tell how many views came since
            val was = if (rise) part.associate { it.vid to WatchNext.last(it.vid) } else emptyMap()
            fun pages() = Par.map(part, Par.readers) { _, v -> WatchNext.get(v.vid, fresh = rise) }
            var got = pages()
            BgTasks.checkpoint()
            if (got.all { it == null }) try {
                // all at once: the connection or YouTube itself, not the videos
                NetWait.run(cancelled, say) { WatchNext.get(part[0].vid) }
                got = pages()
            } catch (e: Exception) {
                if (e is CancellationException || task.cancelled) throw e
                if (NetWait.isDrop(e) || YtBlock.isBotCheck(e)) { cut = e; continue }
            }
            val talk = if (!j.talks) emptyMap() else part.zip(got).filter { (v, p) -> p != null && JobLogic.why(j, v.copy(views = p.views, sec = p.duration, upMs = p.uploadMs, subs = p.subs), VideoLang.code(p.speech).ifEmpty { QueryLang.script(p.title) }, now).isEmpty() }
                .map { it.first.vid }.let { l -> l.zip(Par.map(l, Par.readers) { _, x -> TalkCount.get(x) }).mapNotNull { (x, n) -> n?.let { x to it } }.toMap() }
            BgTasks.checkpoint()
            for ((v0, p) in part.zip(got)) {
                if (p == null) { out["page"] = (out["page"] ?: 0) + 1; continue }
                val v = v0.copy(title = v0.title.ifBlank { p.title }, channel = p.channel.ifBlank { v0.channel }, views = if (p.views >= 0) p.views else v0.views, sec = if (p.duration > 0) p.duration else v0.sec,
                    upMs = if (p.uploadMs > 0) p.uploadMs else v0.upMs, subs = p.subs, comments = talk[v0.vid] ?: -1)
                    .let { x -> x.copy(speed = was[x.vid].let { o -> JobLogic.speed(x.views, x.upMs, p.at, o?.views ?: -1, o?.at ?: 0) }) }
                var why = JobLogic.why(j, v, VideoLang.code(p.speech).ifEmpty { QueryLang.script(p.title) }, now)
                if (why.isEmpty() && j.minTalk > 0 && v.comments < 0) why = "page"
                val ch = v.channel.lowercase()
                if (why.isEmpty() && j.perChannel > 0 && ch.isNotEmpty() && (of[ch] ?: 0) >= j.perChannel) why = "channel"
                if (why.isEmpty() && j.noCopies && good.any { JobLogic.isCopy(it, v) }) why = "copy"
                // voiced over already, only uploaded by someone else
                if (why.isEmpty() && j.noCopies && voiced.any { JobLogic.isCopy(it, v) }) { met += v.vid; continue }
                if (why.isNotEmpty()) { out[why] = (out[why] ?: 0) + 1; continue }
                of[ch] = (of[ch] ?: 0) + 1
                good += v
            }
            BgTasks.checkpoint()
        }
        val fit = JobLogic.sorted(j, good)
        val list = JobLogic.within(j, fit, need)
        if (list.size < minOf(need, fit.size)) out["total"] = minOf(need, fit.size) - list.size
        val why = out.entries.sortedByDescending { it.value }.joinToString("") { " · " + JobLogic.whyName(it.key) + ": " + it.value }
        val skipped = if (met.isEmpty()) "" else t(" · пропущено уже озвученных: ${met.size}", " · already voiced over, skipped: ${met.size}")
        if (list.isEmpty()) {
            cut?.let { throw it }
            error(t("Подходящих новых видео не нашлось", "No new videos fit") + skipped + why + t(". Смягчите условия или напишите имя на языке видео.", ". Loosen the conditions or write the name in the language of the videos."))
        }
        return list to t("Найдено ${list.size} из $need", "Found ${list.size} of $need") + skipped + (if (list.size < need) why else "") + (cut?.let { " · " + NetWait.reason(it) } ?: "")
    }

    /** Stops the search and the translations of the job. */
    fun stop(id: Long, onDone: () -> Unit) {
        finding(id)?.let { BgTasks.stop(it) }
        Lumen.async({ TransDb.stopJob(id) }, { L.w("trans", "stop: ${it.message}") }) { works -> works.forEach { DubJob.stop(it) }; DubLeft.refresh(); wake(Lumen.app); onDone() }
    }

    /** A translation of the job has ended; after the last one the person is told. */
    fun step(app: Context, id: Long) = Lumen.async({ TransDb.job(id) to TransReport.reasons(TransDb.jobRows(id)) }, { L.w("trans", "step: ${it.message}") }) { (x, why) ->
        if (x == null || x.waiting + x.running > 0 || finding(id) != null) return@async
        note(app, id, t("✓ Задание готово: ", "✓ The job is done: ") + x.j.name, t("Переведено ${x.done} из ${x.total}", "${x.done} of ${x.total} translated") + (if (x.bad > 0) t(" · с ошибкой ${x.bad}", " · ${x.bad} failed") else "") + (if (x.stopped > 0) t(" · остановлено ${x.stopped}", " · ${x.stopped} stopped") else "") +
            why.take(3).joinToString("") { "\n• " + it.first.take(120) + " — " + it.second }, x.bad > 0)
    }

    private fun note(ctx: Context, job: Long, title: String, body: String, errors: Boolean = false) {
        Notify.channels(ctx)
        val id = NOTE + (job % 100).toInt()
        val b = Notify.builder(ctx, Notify.doneChannel()).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title).setContentText(body.substringBefore('\n'))
            .setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true).setContentIntent(Nav.pending(ctx, id, TransJobActivity.intent(ctx, job).putExtra("errors", errors)))
        if (errors) b.addAction(Notification.Action.Builder(0, t("Ошибки и отчёт", "Errors and report"), Nav.pending(ctx, id + 100, TransJobActivity.intent(ctx, job).putExtra("errors", true))).build())
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(id, b.build())
        } catch (e: SecurityException) {
            // notifications permission not granted
        }
    }

    // ---------- without the person ----------

    /** Goes on with what a closed app left and runs the repeated jobs whose time has come. Main thread. */
    fun resume(app: Context, onDone: () -> Unit = {}) = Lumen.async({
        val now = System.currentTimeMillis()
        TransDb.jobs().filter { x ->
            if (x.finding && x.tries >= TRIES && finding(x.id) == null) {
                TransDb.jobState(x.id, false, t("Поиск прерывался несколько раз. Запустите его ещё раз.", "The search was interrupted several times. Start it again."), 0, now)
                return@filter false
            }
            x.finding || JobLogic.nextAt(x.j, x.last).let { it in 1..now } && x.waiting + x.running == 0
        }.map { it.id }
    }, { L.w("trans", "resume: ${it.message}"); onDone() }) { l ->
        l.forEach { find(app, it) }
        DubJob.pump(app)
        wake(app)
        onDone()
    }

    fun busy(): Boolean = finding() || DubJob.running().isNotEmpty()

    /** Asks Android to start the app when there is something to go on with, or when a repeated job is due. */
    fun wake(ctx: Context) {
        if (TransQueueJob.held) return
        val app = ctx.applicationContext
        Lumen.async({
            val now = System.currentTimeMillis()
            val jobs = TransDb.jobs()
            if (TransDb.pending() > 0 || jobs.any { it.finding }) now + 15 * 60_000L
            else jobs.map { JobLogic.nextAt(it.j, it.last) }.filter { it > 0 }.minOrNull()?.coerceAtLeast(now + 60_000L) ?: 0L
        }, { L.w("trans", "wake: ${it.message}") }) { at ->
            runCatching {
                val js = app.getSystemService(JobScheduler::class.java)
                if (at == 0L) js.cancel(TransQueueJob.ID) else js.schedule(JobInfo.Builder(TransQueueJob.ID, ComponentName(app, TransQueueJob::class.java))
                    .setMinimumLatency(at - System.currentTimeMillis()).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
            }.onFailure { L.w("trans", "job: ${it.message}") }
        }
    }
}

/** Goes on with the queue of translations and the repeated jobs when the app is closed. */
class TransQueueJob : JobService() {
    companion object {
        const val ID = 49_210
        /** Setting the next one now would stop the one that works. */
        @Volatile var held = false
    }

    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        Lumen.init(this)
        held = true
        val app = applicationContext
        TransJobs.resume(app) {
            // Android lets the work go on while the job is held
            Thread {
                do Thread.sleep(5000) while (!stopped && TransJobs.busy())
                if (!stopped) Lumen.ui {
                    held = false
                    jobFinished(params, false)
                    TransJobs.wake(app)
                }
            }.apply { isDaemon = true; start() }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        held = false
        return true
    }
}
