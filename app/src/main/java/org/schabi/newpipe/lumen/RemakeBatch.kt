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

/** A video found for a batch. */
data class RFound(
    val id: String, val url: String, val title: String, val channel: String, val durMs: Long, val views: Long, val thumb: String,
    val short: Boolean, val upload: String = ""
)

/** The last search of the batch tab: what was asked, what was found and what the author ticked. */
data class RSearch(val request: String = "", val source: String = "", val count: Int = RemakeFind.COUNT, val maxSec: Int = RemakeFind.MAX_SEC,
                   val found: List<RFound> = emptyList(), val picked: Set<String> = emptySet(), val queries: List<String> = emptyList(), val at: Long = 0)

/**
 * Finding source videos for a batch, pure part: Gemini turns the author's request into YouTube search queries (links
 * it would write itself are often made up), the app searches YouTube for real videos, Gemini picks the best of them by
 * their titles.
 */
object RemakeFind {
    const val COUNT = 30
    val COUNTS = listOf(5, 10, 20, 30, 50, 100)
    /** Longest source, seconds: Shorts, up to 3 minutes, up to the limit of the section. */
    const val MAX_SEC = 600
    val LENGTHS = listOf(60, 180, 600)

    /** How many queries for [count] videos. */
    fun queries(count: Int): Int = (count / 6).coerceIn(3, 8)

    fun findPrompt(template: String, request: String, count: Int, maxSec: Int, srcTitle: String, srcChannel: String): String =
        template.replace("{n}", queries(count).toString())
            .replace("{source}", if (srcTitle.isBlank()) "" else " Нужны видео, похожие на «$srcTitle»" + (if (srcChannel.isBlank()) "." else " (канал $srcChannel)."))
            .replace("{length}", if (maxSec <= 60) "Нужны короткие вертикальные видео (Shorts) — добавляй «shorts» туда, где это помогает." else "Видео не длиннее ${maxSec / 60} мин.")
            .replace("{request}", request.trim().ifBlank { "похожие видео" })

    val FIND_SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"queries":{"type":"ARRAY","items":{"type":"STRING"}}},"required":["queries"]}""")

    /** Queries of the answer: trimmed, without repeats, at most 10. */
    fun parseQueries(answer: String): List<String> {
        val o = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        val a = o.optJSONArray("queries") ?: return emptyList()
        return (0 until a.length()).map { a.optString(it).replace(Regex("\\s+"), " ").trim().trim('"', '«', '»') }
            .filter { it.length in 2..120 }.distinctBy { it.lowercase() }.take(10)
    }

    /** A video the batch can take: known length up to [maxSec], not a live stream, not the source itself. */
    fun fits(durSec: Long, maxSec: Int, id: String, sourceId: String?): Boolean = durSec in 1..maxSec.toLong() && id != sourceId

    fun pickPrompt(template: String, request: String, found: List<RFound>, count: Int): String =
        template.replace("{count}", count.toString()).replace("{list}", found.withIndex().joinToString("\n") { (i, f) ->
            "${i + 1}. ${f.title.replace('\n', ' ').take(110)} — ${f.channel.take(40)} — ${StudioEdit.clock(f.durMs)}" + if (f.views > 0) " — ${f.views}" else ""
        }).replace("{request}", request.trim().ifBlank { "похожие видео" })

    val PICK_SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"picked":{"type":"ARRAY","items":{"type":"INTEGER"}}},"required":["picked"]}""")

    /** Indexes (from 0) of the picked videos among [n], best first, at most [count]; empty when the answer has none. */
    fun parsePick(answer: String, n: Int, count: Int): List<Int> {
        val o = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        val a = o.optJSONArray("picked") ?: return emptyList()
        return (0 until a.length()).map { a.optInt(it) - 1 }.filter { it in 0 until n }.distinct().take(count)
    }

    // ---------- saved search ----------

    fun searchJson(s: RSearch): String = JSONObject().put("request", s.request).put("source", s.source).put("count", s.count).put("maxSec", s.maxSec)
        .put("at", s.at).put("queries", JSONArray(s.queries)).put("picked", JSONArray(s.picked.toList()))
        .put("found", JSONArray().apply {
            s.found.forEach { f ->
                put(JSONObject().put("id", f.id).put("url", f.url).put("title", f.title).put("channel", f.channel).put("dur", f.durMs)
                    .put("views", f.views).put("thumb", f.thumb).put("short", f.short).put("upload", f.upload))
            }
        }).toString()

    fun searchFrom(s: String): RSearch = runCatching {
        val o = JSONObject(s)
        fun strings(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val found = o.optJSONArray("found")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { f ->
                val id = f.optString("id").ifBlank { return@mapNotNull null }
                RFound(id, f.optString("url"), f.optString("title"), f.optString("channel"), f.optLong("dur"), f.optLong("views", -1), f.optString("thumb"),
                    f.optBoolean("short"), f.optString("upload"))
            }
        }.orEmpty()
        RSearch(o.optString("request"), o.optString("source"), o.optInt("count", COUNT), o.optInt("maxSec", MAX_SEC), found,
            strings("picked").filter { p -> found.any { it.id == p } }.toSet(), strings("queries"), o.optLong("at"))
    }.getOrDefault(RSearch())

    // ---------- the line of videos ----------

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
            var srcTitle = ""
            var srcChannel = ""
            if (srcId != null) runCatching { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$srcId") }.getOrNull()?.let {
                srcTitle = it.name.orEmpty()
                srcChannel = it.uploaderName.orEmpty()
            }
            RemakeLog.i("", "batch search: «$request» like ${srcTitle.ifBlank { "—" }} · $count · up to $maxSec s")
            say(t("Gemini придумывает, что искать…", "Gemini works out what to search…"))
            val ask = RemakeFind.findPrompt(Prompts.get("remake_find"), request, count, maxSec, srcTitle, srcChannel)
            val queries = runCatching {
                RemakeJob.ask("", "search queries", Remake.models(LIGHT, false)) { m ->
                    Llm.complete(Provider.GEMINI, m, SYSTEM, ask, json = true, maxTokens = 2000, task = "remake_find", schema = RemakeFind.FIND_SCHEMA, neighbours = false, light = true)
                }.text.let { RemakeFind.parseQueries(it) }
            }.getOrElse { e -> if (e is CancellationException) throw e; RemakeLog.w("", "search queries: ${e.message}"); emptyList() }
                .ifEmpty { listOfNotNull(request.trim().takeIf { it.isNotEmpty() } ?: srcTitle.takeIf { it.isNotEmpty() }) }
            if (queries.isEmpty()) error(t("Напишите, какие видео искать, или вставьте ссылку на похожее", "Write what videos to find or paste a link to a similar one"))
            RemakeLog.i("", "queries: " + queries.joinToString(" | "))
            val stop = AtomicBoolean(false)
            val f = SearchFilters(limit = maxOf(count * 2, 40), duration = "any")
            val videos = YouTube.search(queries, f, stop) { n, q ->
                if (task.cancelled) stop.set(true)
                say(t("Ищу на YouTube: найдено $n · «$q»", "Searching YouTube: $n found · \"$q\""))
            }
            BgTasks.checkpoint()
            val fit = videos.filter { RemakeFind.fits(it.duration, maxSec, it.id, srcId) }.map {
                RFound(it.id, it.url, it.title, it.channel, it.duration * 1000, it.views, it.thumb.ifBlank { "https://i.ytimg.com/vi/${it.id}/mqdefault.jpg" }, it.isShort, it.uploadText)
            }
            RemakeLog.i("", "found ${videos.size}, fit ${fit.size}")
            if (fit.isEmpty()) error(t("Ничего подходящего не нашлось. Напишите запрос иначе или разрешите видео длиннее.", "Nothing fitting was found. Word the request otherwise or allow longer videos."))
            val chosen = if (fit.size <= count) fit else {
                say(t("Gemini выбирает лучшие из ${fit.size}…", "Gemini picks the best of ${fit.size}…"))
                val pick = runCatching {
                    RemakeJob.ask("", "pick", Remake.models(LIGHT, false)) { m ->
                        Llm.complete(Provider.GEMINI, m, SYSTEM, RemakeFind.pickPrompt(Prompts.get("remake_pick"), request.ifBlank { "похожие на «$srcTitle»" }, fit.take(150), count),
                            json = true, maxTokens = 2000, task = "remake_pick", schema = RemakeFind.PICK_SCHEMA, neighbours = false, light = true)
                    }.text.let { RemakeFind.parsePick(it, minOf(fit.size, 150), count) }
                }.getOrElse { e -> if (e is CancellationException) throw e; RemakeLog.w("", "pick: ${e.message}"); emptyList() }
                // the search order is a fair choice too
                if (pick.isEmpty()) fit.take(count) else pick.map { fit[it] }
            }
            search = search.copy(found = chosen, picked = emptySet(), queries = queries, at = System.currentTimeMillis())
            chosen.size
        }, { e -> if (e !is CancellationException) RemakeLog.w("", "batch search failed: ${e.message}", e); onEnd(e) }) { onEnd(null) }
    }

    /** Cheap model for the search: the daily limit of the main one is kept for the videos. */
    private const val LIGHT = "gemini-3.5-flash-lite"
    private const val SYSTEM = "Ты помогаешь автору коротких видео подобрать исходники на YouTube. Отвечаешь только JSON."

    // ---------- the line ----------

    private const val QUEUE = "remake_queue"
    private const val PAUSE = "remake_queue_pause"

    val queue: List<String>
        get() = runCatching { JSONArray(p.getString(QUEUE, "[]")).let { a -> (0 until a.length()).map { a.optString(it) } } }.getOrDefault(emptyList())

    private fun setQueue(ids: List<String>) = p.edit().putString(QUEUE, JSONArray(ids.distinct()).toString()).apply()

    /** Why the line stands ("" — it goes). */
    val paused: String get() = p.getString(PAUSE, "") ?: ""
    private fun pause(why: String) = p.edit().putString(PAUSE, why).apply()

    /** Videos of [found] made one by one with [prompt] and [opt]; returns the id of the batch. */
    fun add(ctx: Context, found: List<RFound>, prompt: String, opt: ROptions): String {
        val ts = SimpleDateFormat("yyyyMMddHHmmssSSS", Locale.US).format(Date())
        val batch = "b$ts"
        val now = System.currentTimeMillis()
        // the first one on top of the history: it is made first
        val ids = found.mapIndexed { k, f ->
            RemakeJob.put(RItem("r${ts}_%03d".format(k), f.url, now - k, prompt, opt, state = "new", srcTitle = f.title, channel = f.channel, batch = batch)).id
        }
        RemakeLog.i("", "batch $batch: ${ids.size} videos · mode ${opt.mode} · model ${opt.model}")
        setQueue(queue + ids)
        pause("")
        kick(ctx)
        return batch
    }

    /** Starts the next video of the line when nothing else is being made. */
    fun kick(ctx: Context) {
        if (paused.isNotEmpty()) return
        if (BgTasks.running().any { it.key.startsWith(RemakeJob.PREFIX) && it.key != RemakeJob.PREFIX + FIND }) return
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
