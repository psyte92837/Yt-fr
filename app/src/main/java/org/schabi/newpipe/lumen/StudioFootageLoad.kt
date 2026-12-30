/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.io.File
import java.util.Collections
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** What [StudioFootageLoad.find] is asked for. */
class FootageAsk(
    val says: List<String>, val lang: String, val wish: String,
    /** Videos the author has already; they are watched too. */
    val clips: List<SClip>,
    /** Look for new videos on YouTube, not only at [clips]. */
    val search: Boolean,
    val count: Int, val maxSec: Int, val minFit: Int, val noText: Boolean, val portrait: Boolean,
    /** Language of the search queries ([VoiceLangs] id), "" — as Gemini sees fit. */
    val searchLang: String = ""
)

class FootageFound(val clips: List<SClip>, val aims: List<SAim>, val by: String, val watched: Int, val errors: List<String>)

/**
 * Footage by the meaning of the voice-over (worker thread): Gemini writes the queries, Lumen searches YouTube,
 * Gemini picks by the titles and then watches every picked video by its link and names the seconds that fit
 * ([StudioFootage]). A model at its limit is asked with every key first, then the next model goes ([RemakeJob.ask]).
 */
object StudioFootageLoad {
    private fun dir() = File(Lumen.app.cacheDir, "footage").apply { mkdirs() }

    private fun models(spare: Boolean) = RemakePrefs.models(CutsPrefs.model.ifBlank { RemakePrefs.opt.model }, spare)

    fun find(a: FootageAsk, cancel: AtomicBoolean, say: (String) -> Unit): FootageFound {
        val phrases = StudioFootage.phrases(a.says)
        val wish = if (a.wish.isBlank()) "" else "Пожелание автора к видеоряду: " + a.wish.trim().take(500)
        val errors = Collections.synchronizedList(ArrayList<String>())
        var by = ""
        fun check() { if (cancel.get()) throw CancellationException(); BgTasks.checkpoint() }

        val list = ArrayList(a.clips)
        val fresh = HashSet<String>()
        if (a.search && a.clips.size < StudioCuts.MAX_CLIPS) {
            say(t("Gemini придумывает запросы для поиска…", "Gemini is writing the search queries…"))
            val queries = RemakeJob.ask("", "footage queries", models(true), { by = it }) { m ->
                val r = Llm.complete(Provider.GEMINI, m, StudioFootage.SYSTEM, Prompts.fill(StudioFootage.QUERIES, mapOf("wish" to wish, "phrases" to phrases)) + StudioFootage.langRule(a.searchLang),
                    json = true, maxTokens = 4000, neighbours = false, task = StudioFootage.QUERIES, media = MediaOpts(schema = StudioFootage.QUERY_SCHEMA, thinkingLevel = "low"))
                StudioFootage.parseQueries(r.text) ?: throw LlmException(t("Gemini не прислал запросы", "Gemini sent no queries"), code = 500)
            }
            RemakeLog.i("", "footage: queries (${a.searchLang.ifEmpty { "auto" }}) ${queries.joinToString(" | ")}")
            check()
            val hits = search(queries, a, cancel, say)
            check()
            val best = pick(hits, a, phrases, say)
            val before = list.map { it.id }.toSet()
            val more = StudioCuts.addHits(list, best)
            list.clear()
            list += more
            fresh += more.map { it.id }.filter { it !in before }
            RemakeLog.i("", "footage: found ${hits.size}, taken ${fresh.size} of ${a.count}")
        }
        if (list.isEmpty()) error(t("Подходящих видео не нашлось. Добавьте видео по ссылке или измените пожелание к видеоряду.", "No fitting videos found. Add a video by its link or change the wish for the footage."))

        val first = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
        val picks = ConcurrentHashMap<String, List<FPick>>()
        val n = AtomicInteger()
        say(t("Gemini смотрит видео 1/${list.size}…", "Gemini is watching video 1/${list.size}…"))
        Par.mapAll(list, 2) { _, c ->
            check()
            try {
                picks[c.url] = watch(c, a, phrases, wish) { by = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                first.compareAndSet(null, e)
                RemakeLog.w("", "footage: ${c.url}: ${e.message}")
                errors += (c.title.ifBlank { c.url }).take(60) + ": " + (e.message ?: e.javaClass.simpleName).take(160)
            }
            val k = n.incrementAndGet()
            if (k < list.size) say(t("Gemini смотрит видео ${k + 1}/${list.size}…", "Gemini is watching video ${k + 1}/${list.size}…"))
            c.id
        }
        check()
        if (picks.isEmpty()) throw first.get() ?: LlmException("?")
        val chosen = StudioFootage.assign(a.says.size.coerceAtMost(StudioFootage.MAX_PHRASES), list.flatMap { picks[it.url].orEmpty() }, a.minFit, a.noText)
        val idOf = list.associate { it.url to it.id }
        val aims = chosen.flatMapIndexed { i, l -> l.map { SAim(a.says[i], idOf.getValue(it.url), it.url, it.fromMs, it.toMs, it.fit, it.what) } }
        val used = aims.map { it.clip }.toSet()
        RemakeLog.i("", "footage: ${chosen.count { it.isNotEmpty() }} of ${a.says.size} phrases have shots, ${used.size} videos used")
        // a found video nothing was taken from only clutters the list
        return FootageFound(list.filter { it.id !in fresh || it.id in used }, aims, by, picks.size, errors.toList())
    }

    private fun search(queries: List<String>, a: FootageAsk, cancel: AtomicBoolean, say: (String) -> Unit): List<CutHit> {
        val have = a.clips.mapNotNull { YtQuery.videoIdFromUrl(it.url) }.toSet()
        val groups = queries.map { q ->
            say(t("Ищу на YouTube: ", "Searching YouTube: ") + q)
            val f = SearchFilters(limit = 12)
            val found = ArrayList<Video>()
            // a vertical video looks best cut from vertical ones
            if (a.portrait) runCatching { found += ShortsSearch.search(listOf(q), f, cancel, { true }) { _, _ -> } }.onFailure { if (it is CancellationException) throw it }
            if (found.size < 6) runCatching { found += YouTube.search(listOf(q), SearchFilters(limit = 12), cancel) }.onFailure {
                if (it is CancellationException) throw it
                RemakeLog.w("", "footage search \"$q\": ${it.message}")
            }
            found.mapNotNull { v ->
                val id = YtQuery.videoIdFromUrl(v.url) ?: return@mapNotNull null
                if (id in have || v.duration > a.maxSec || (v.duration in 1..3)) null
                else CutHit("https://www.youtube.com/watch?v=$id", v.title, v.channel, if (v.duration > 0) v.duration * 1000 else 0, "https://i.ytimg.com/vi/$id/mqdefault.jpg", q)
            }
        }
        return StudioCuts.mergeHits(groups).take(40)
    }

    /** The best of the found by their titles; when Gemini cannot say, the first ones of every query. */
    private fun pick(hits: List<CutHit>, a: FootageAsk, phrases: String, say: (String) -> Unit): List<CutHit> {
        if (hits.size <= a.count) return hits
        say(t("Gemini отбирает видео по названиям…", "Gemini is picking videos by their titles…"))
        val want = "до ${a.count} видео, в кадре которых видно то, о чём говорят фразы озвучки (вместе они должны закрыть как можно больше фраз; без нарезок с крупным текстом, " +
            "подкастов и говорящих голов):\n" + phrases + if (a.wish.isBlank()) "" else "\nПожелание: ${a.wish.take(300)}"
        val got = try {
            RemakeJob.ask("", "footage pick", models(true)) { m ->
                val r = Llm.complete(Provider.GEMINI, m, "You pick YouTube videos by their titles. Answer with JSON only.",
                    Prompts.fill("studio_cuts_filter", mapOf("want" to want, "lang" to a.lang, "hits" to StudioCuts.hitsBlock(hits))), json = true, maxTokens = 4000, neighbours = false,
                    task = "studio_cuts_filter", media = MediaOpts(thinkingLevel = "low"))
                StudioCuts.parsePicks(r.text, hits.size)?.keys?.map { hits[it] } ?: throw LlmException("?", code = 500)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RemakeLog.w("", "footage pick: ${e.message}, the first ones are taken")
            emptyList()
        }
        return (got + hits).distinctBy { it.url }.take(a.count)
    }

    /** One video: its shots for the phrases. The answer is kept, so another try with the same text is free. */
    private fun watch(c: SClip, a: FootageAsk, phrases: String, wish: String, by: (String) -> Unit): List<FPick> {
        val task = Prompts.fill(StudioFootage.WATCH, mapOf("lang" to a.lang, "shots" to StudioFootage.MAX_SHOTS.toString(), "wish" to wish, "phrases" to phrases))
        val n = a.says.size.coerceAtMost(StudioFootage.MAX_PHRASES)
        val link = YtQuery.videoIdFromUrl(c.url)?.let { "https://www.youtube.com/watch?v=$it" } ?: c.url
        val f = File(dir(), sha1("$link\n${CutsPrefs.model}\n$task") + ".json")
        if (f.exists()) StudioFootage.parseWatch(f.readText(), c.url, n, c.durMs)?.let { return it }
        return RemakeJob.ask("", "footage watch", models(false), by) { m ->
            val r = Llm.complete(Provider.GEMINI, m, StudioFootage.SYSTEM, task, json = true, fileUri = link, maxTokens = 24_000, neighbours = false, task = StudioFootage.WATCH,
                lowMedia = c.durMs == 0L || c.durMs > 180_000, media = MediaOpts(fps = StudioFootage.fps(c.durMs), schema = StudioFootage.WATCH_SCHEMA, thinkingLevel = "low"))
            val got = StudioFootage.parseWatch(r.text, c.url, n, c.durMs) ?: throw LlmException(t("Gemini не прислал планы видео", "Gemini sent no shots"), code = 500)
            RemakeLog.i("", "footage: $link · ${got.size} fits · tokens ${r.inTokens}/${r.outTokens}")
            runCatching { f.writeText(r.text) }
            got
        }
    }
}
