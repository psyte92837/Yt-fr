/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import org.jsoup.Connection
import org.jsoup.Jsoup
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * News → videos: gathers the news of a theme from several sources, Gemini leaves the interesting ones, the author ticks;
 * then the article is read, footage is found on YouTube and the video goes to the common line ([RemakeBatch]) with the
 * facts of the article as its task. The morning run is the one of [RemakeTopics].
 */
object RemakeNews {
    /** The search of news and the finding of footage: neither holds the line of videos. */
    const val TASK = "news"
    const val MAKE = "newsclip"
    private const val NOTE_ID = 8_872
    internal const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    private val lock = Any()
    private val dir get() = File(RemakeJob.root, "news").also { it.mkdirs() }
    private val file get() = File(dir, "topics.json")
    private val seenFile get() = File(dir, "seen.txt")

    // ---------- storage ----------

    private fun write(f: File, s: String) {
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(s)
        if (!tmp.renameTo(f)) tmp.copyTo(f, overwrite = true)
    }

    fun list(): List<NTopic> = synchronized(lock) { if (file.exists()) News.topicsFrom(file.readText()) else emptyList() }
    fun get(id: String): NTopic? = list().firstOrNull { it.id == id }
    fun put(t: NTopic) = synchronized(lock) {
        val l = list()
        write(file, News.topicsJson(if (l.any { it.id == t.id }) l.map { if (it.id == t.id) t else it } else l + t))
    }
    private fun edit(id: String, f: (NTopic) -> NTopic) = synchronized(lock) { get(id)?.let { put(f(it)) } }
    fun remove(id: String) = synchronized(lock) {
        write(file, News.topicsJson(list().filter { it.id != id }))
        File(dir, "$id.json").delete()
    }

    fun found(id: String): NList = synchronized(lock) { File(dir, "$id.json").let { if (it.exists()) News.listFrom(it.readText()) else NList() } }
    fun change(id: String, f: (NList) -> NList) = synchronized(lock) { write(File(dir, "$id.json"), News.listJson(f(found(id)))) }
    private fun item(topic: String, id: String, f: (NItem) -> NItem) = change(topic) { l -> l.copy(items = l.items.map { if (it.id == id) f(it) else it }) }

    private fun seen(): LinkedHashMap<String, SeenVideo> = synchronized(lock) { TopicLogic.seenFrom(if (seenFile.exists()) seenFile.readText() else "") }
    private fun remember(l: List<NItem>) = synchronized(lock) { if (l.isNotEmpty()) write(seenFile, TopicLogic.seenText(TopicLogic.remember(seen(), l.map { SeenVideo(it.id, it.title, it.url) }).values)) }
    fun forgetSeen() = synchronized(lock) { seenFile.delete(); Unit }
    fun seenCount(): Int = seen().size

    fun delete(topic: String, ids: Set<String>) = change(topic) { l -> l.copy(items = l.items.filter { it.id !in ids }, picked = l.picked - ids) }

    /** A news of the author's own by its link, ticked at once. */
    fun addLink(topic: String, url: String) = change(topic) { l ->
        val x = NItem(News.idOf(url), url, listOf(url), runCatching { java.net.URL(url).host.removePrefix("www.") }.getOrDefault(""), System.currentTimeMillis(), from = listOf(News.OWN))
        l.copy(items = listOf(x) + l.items.filter { it.id != x.id }, picked = l.picked + x.id)
    }

    fun choose(topic: String, id: String, clip: String) = item(topic, id) { it.copy(clip = clip) }
    /** Back to the choice of the footage. */
    fun again(topic: String, id: String) = item(topic, id) { it.copy(state = if (it.clips.isEmpty()) "" else "ready", error = "") }

    // ---------- the net ----------

    internal fun load(url: String, lang: String = "", body: String? = null, ua: String = UA, wait: Int = 20_000): Pair<String, String> {
        BgTasks.checkpoint()
        val c = Jsoup.connect(url).userAgent(ua).timeout(wait).maxBodySize(5_000_000).ignoreContentType(true).ignoreHttpErrors(true)
            // without them Europe gets the page about cookies
            .header("Cookie", "SOCS=CAI; CONSENT=YES+")
        if (lang.isNotEmpty()) c.header("Accept-Language", if (lang == "en") "en" else "$lang,en;q=0.5")
        if (body != null) c.method(Connection.Method.POST).header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8").requestBody(body)
        val r = c.execute()
        if (r.statusCode() !in 200..299) error("HTTP ${r.statusCode()}")
        return News.text(r.bodyAsBytes(), r.charset()) to r.url().toString()
    }

    /** The page behind a link of Google News. */
    internal fun open(url: String): String {
        val id = News.googleId(url) ?: return url
        val ask = News.googleAsk(id, load("https://news.google.com/rss/articles/$id").first) ?: error("Google News: no signature")
        return News.googleAnswer(load("https://news.google.com/_/DotsSplashUi/data/batchexecute?rpcids=Fbv4je", body = ask).first) ?: error("Google News: no address")
    }

    /** The first page of the news that gives its text: (title, text, picture, address). */
    private fun article(x: NItem): Array<String> {
        for (u in x.urls) try {
            val (html, at) = load(open(u))
            val (title, text, image) = News.article(html, at)
            RemakeLog.i("", "article $at: ${text.length} chars")
            if (text.length >= News.MIN_TEXT) return arrayOf(title, text, image, at)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            RemakeLog.w("", "article ${u.take(120)}: ${e.message}")
        }
        if (x.summary.length >= News.MIN_TEXT) return arrayOf(x.title, x.summary, x.image, x.url)
        error(t("Не удалось прочитать статью: сайт её не отдал. Возьмите другую новость или вставьте ссылку на ту же новость с другого сайта.", "The article could not be read: the site did not give it. Take another news or paste a link to the same news on another site."))
    }

    // ---------- the search ----------

    fun task(): BgTasks.Task? = RemakeJob.task(TASK)
    fun making(): BgTasks.Task? = RemakeJob.task(MAKE)
    private fun intent(ctx: Context) = RemakeActivity.intent(ctx).putExtra("tab", RemakeActivity.TAB_NEWS)

    fun run(ctx: Context, topics: List<NTopic>, day: String = "", onEnd: (Throwable?) -> Unit) {
        if (task() != null || topics.isEmpty()) return
        val key = RemakeJob.PREFIX + TASK
        BgTasks.run(ctx.applicationContext, key, t("Новости по темам", "News of the themes"), intent(ctx), { task ->
            var bad: Throwable? = null
            var good = 0
            for ((n, x) in topics.withIndex()) {
                BgTasks.checkpoint()
                val head = (if (topics.size > 1) "${n + 1}/${topics.size} · " else "") + x.name + ": "
                try {
                    val k = one(x) { s -> BgTasks.progress(key, head + s) }
                    good++
                    RemakeLog.i("", "news ${x.name}: $k new")
                    if (day.isNotEmpty()) edit(x.id) { it.copy(lastDay = day) }
                } catch (e: Exception) {
                    if (e is CancellationException || task.cancelled) throw e
                    RemakeLog.w("", "news ${x.name}: ${e.message}", e)
                    bad = e
                }
            }
            if (good == 0) bad?.let { throw it }
            good
        }, { e -> onEnd(e) }) { onEnd(null) }.ownReport = true
    }

    private class Ask(val from: String, val label: String, val get: () -> List<NItem>)

    private fun one(t0: NTopic, say: (String) -> Unit): Int {
        val now = System.currentTimeMillis()
        val since = now - t0.hours * 3_600_000L
        val t = queries(t0, say)
        val en = t.langs.isEmpty() || "en" in t.langs
        val eq = t.queries.filter { it.lang == "en" }.ifEmpty { t.queries.take(1) }
        val quick = ArrayList<Ask>()
        if (News.GOOGLE in t.sources) t.queries.forEach { q -> quick += Ask(News.GOOGLE, q.q) { News.feed(load(News.googleUrl(q, t.hours), q.lang).first, News.GOOGLE, q.lang) } }
        if (News.BING in t.sources) t.queries.forEach { q -> quick += Ask(News.BING, q.q) { News.feed(load(News.bingUrl(q, t.hours), q.lang).first, News.BING, q.lang) } }
        if (News.HN in t.sources && en) eq.forEach { q -> quick += Ask(News.HN, q.q) { News.hn(load(News.hnUrl(q.q, since)).first) } }
        if (News.TRENDS in t.sources) t.queries.map { it.lang }.distinct().distinctBy { News.country(it) }.forEach { l -> quick += Ask(News.TRENDS, News.country(l)) { News.feed(load(News.trendsUrl(l), l).first, News.TRENDS, l) } }
        News.feeds(t.feeds).forEach { u -> quick += Ask(News.OWN, u) { own(u) } }
        // these allow only a few requests one after another
        val slow = ArrayList<Ask>()
        if (News.REDDIT in t.sources) {
            News.subreddits(t.subs).forEach { s -> slow += Ask(News.REDDIT, "r/$s") { News.feed(load(News.subredditUrl(s, t.hours)).first, News.REDDIT, "") } }
            if (en) eq.take(2).forEach { q -> slow += Ask(News.REDDIT, q.q) { News.feed(load(News.redditUrl(q.q, t.hours)).first, News.REDDIT, "en") } }
        }
        if (News.GDELT in t.sources) t.queries.distinctBy { it.lang }.take(4).forEach { q ->
            slow += Ask(News.GDELT, q.q) { load(News.gdeltUrl(q, t.hours)).first.let { s -> if (s.trimStart().startsWith("{")) News.gdelt(s, q.lang) else error(s.take(120)) } }
        }
        if (quick.isEmpty() && slow.isEmpty()) error(t("Отметьте в ⚙ темы хотя бы один источник новостей.", "Tick at least one source of news in ⚙ of the theme."))
        say(t("собираю новости, запросов: ${quick.size + slow.size}", "gathering the news, requests: ${quick.size + slow.size}"))
        val errors = java.util.concurrent.ConcurrentHashMap<String, String>()
        fun take(a: Ask): List<NItem> = try {
            a.get().also { RemakeLog.i("", "news ${a.from} «${a.label}»: ${it.size}") }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            RemakeLog.w("", "news ${a.from} «${a.label}»: ${e.javaClass.simpleName}: ${e.message}")
            errors[a.from] = (e.message ?: e.javaClass.simpleName).take(80)
            emptyList()
        }
        val got = ArrayList<NItem>()
        Par.map(quick, 6) { _, a -> take(a) }.forEach { got += it.orEmpty() }
        BgTasks.checkpoint()
        for ((k, a) in slow.withIndex()) {
            say("${News.sourceName(a.from)}: ${a.label}")
            if (k > 0) pause(if (a.from == News.GDELT) 6000 else 3000)
            got += take(a)
        }
        val report = (quick + slow).map { it.from }.distinct().map { f -> News.sourceName(f) to (got.count { f in it.from }.let { n -> if (n == 0) errors[f] ?: "0" else "$n" }) }
        if (got.isEmpty()) error(t("Ни один источник не ответил: ", "No source answered: ") + report.joinToString("; ") { "${it.first} — ${it.second}" })
        val old = synchronized(lock) { seen() }
        val all = News.merge(News.fresh(got, since, TopicLogic.words(t.stop), old.keys, emptyList()))
            .let { l -> News.fresh(l, since, emptyList(), emptySet(), old.values.toList().takeLast(1500).map { News.stems(it.title) }) }
        RemakeLog.i("", "news ${t.name}: got ${got.size}, new and fresh ${all.size}")
        if (all.isEmpty()) error(t("Свежих новостей, которых вы ещё не видели, не нашлось. Возьмите период больше или измените тему.", "No fresh news you have not seen. Take a longer period or change the theme."))
        val part = News.mix(all)
        say(t("Gemini выбирает интересные из ${part.size}…", "Gemini picks the interesting of ${part.size}…"))
        val pick = runCatching {
            RemakeJob.ask("", "news pick", RemakePrefs.models(RemakePrefs.opt.model, true)) { m ->
                Llm.complete(Provider.GEMINI, m, "", News.pickPrompt(Prompts.get("remake_news_pick"), t, part), json = true, maxTokens = 12_000, task = "remake_news", schema = News.PICK_SCHEMA, neighbours = false, light = true)
            }.text.let { News.picked(it, part, t.count) }
        }
        pick.exceptionOrNull()?.let { e -> if (e is CancellationException) throw e; RemakeLog.w("", "news pick: ${e.message}") }
        val l = pick.getOrNull()
        // Gemini answered that nothing is on the theme
        if (l != null && l.isEmpty()) error(t("Среди найденных новостей нет ничего по теме. Опишите её подробнее.", "Nothing on the theme among the news found. Describe it in more detail."))
        val list = l ?: part.take(t.count)
        remember(list)
        change(t.id) { News.list(it, list, now, report) }
        return list.size
    }

    private fun pause(ms: Long) { var left = ms; while (left > 0) { BgTasks.checkpoint(); Thread.sleep(minOf(200L, left)); left -= 200 } }

    /** A feed, or a site that names its feed. */
    private fun own(url: String): List<NItem> {
        val (s, at) = load(url)
        News.feed(s, News.OWN, "").let { if (it.isNotEmpty()) return it }
        val u = News.feedOf(s, at) ?: error(t("на сайте не нашлась лента RSS: ", "the site names no RSS feed: ") + url)
        return News.feed(load(u).first, News.OWN, "")
    }

    private fun queries(t: NTopic, say: (String) -> Unit): NTopic {
        val key = t.request.ifBlank { t.name }.trim() + "|" + t.langs.sorted().joinToString(",")
        if (t.queries.isNotEmpty() && t.queriesFor == key) return t
        say(t("Gemini придумывает запросы…", "Gemini thinks up the queries…"))
        val answer = runCatching {
            RemakeJob.ask("", "news queries", RemakePrefs.models(RemakePrefs.opt.model, true)) { m ->
                Llm.complete(Provider.GEMINI, m, "", News.queryPrompt(Prompts.get("remake_news_query"), t), json = true, maxTokens = 3000, task = "remake_news", schema = News.QUERY_SCHEMA, neighbours = false, light = true)
            }.text
        }.getOrElse { e -> if (e is CancellationException) throw e; RemakeLog.w("", "news queries: ${e.message}"); "" }
        val q = News.queries(answer, t)
        RemakeLog.i("", "news ${t.name}: queries " + q.joinToString { "${it.lang}: ${it.q}" })
        // the bare request is not kept: Gemini is asked again next time
        if (answer.isNotBlank()) edit(t.id) { it.copy(queries = q, queriesFor = key) }
        return t.copy(queries = q)
    }

    // ---------- from a news to a video ----------

    /** Reads the articles of [ids] and finds footage; with [NTopic.auto] the videos go to the line at once. */
    fun make(ctx: Context, jobs: List<Pair<NTopic, List<String>>>, onEnd: (Int, Throwable?) -> Unit) {
        if (making() != null) return
        val app = ctx.applicationContext
        val key = RemakeJob.PREFIX + MAKE
        val all = jobs.flatMap { (x, l) -> l.map { x to it } }
        BgTasks.run(app, key, t("Видеоряд для новостей", "Footage for the news"), intent(ctx), { task ->
            var good = 0
            val taken = HashSet<String>()
            for ((n, j) in all.withIndex()) {
                BgTasks.checkpoint()
                val (x, id) = j
                val i = found(x.id).items.firstOrNull { it.id == id } ?: continue
                val head = (if (all.size > 1) "${n + 1}/${all.size} · " else "") + i.name.take(40) + ": "
                try {
                    val r = footage(x, i, taken, task) { s -> BgTasks.progress(key, head + s) }
                    taken += r.clip
                    item(x.id, id) { r }
                    change(x.id) { it.copy(picked = it.picked - id) }
                    if (x.auto) give(app, x, r)
                    good++
                } catch (e: Exception) {
                    if (e is CancellationException || task.cancelled) throw e
                    RemakeLog.w("", "news «${i.name.take(80)}»: ${e.message}", e)
                    item(x.id, id) { it.copy(state = "error", error = (e.message ?: e.javaClass.simpleName).take(300)) }
                }
            }
            good
        }, { e -> onEnd(0, e) }) { onEnd(it, null) }.ownReport = all.all { it.first.auto }
    }

    private fun footage(t: NTopic, i0: NItem, taken: Set<String>, task: BgTasks.Task, say: (String) -> Unit): NItem {
        var i = i0
        var queries = emptyList<String>()
        var subject = ""
        say(t("читаю статью", "reading the article"))
        val (title, text, image, at) = article(i)
        say(t("Gemini выписывает факты…", "Gemini writes out the facts…"))
        val real = if (i.title.startsWith("http")) title else i.title
        val b = RemakeJob.ask("", "news facts", RemakePrefs.models(t.opt.model, true)) { m ->
            Llm.complete(Provider.GEMINI, m, "", News.briefPrompt(Prompts.get("remake_news_facts"), real, i.source, text), json = true, maxTokens = 4000, task = "remake_news", schema = News.BRIEF_SCHEMA, neighbours = false, light = true)
        }.text.let { News.brief(it) } ?: error(t("Gemini не нашёл в статье фактов.", "Gemini found no facts in the article."))
        queries = b.queries.ifEmpty { listOf(b.subject.ifBlank { real }) }
        subject = b.subject.ifBlank { real }
        i = i.copy(title = real, tr = i.tr.ifBlank { b.title }, facts = b.facts, image = i.image.ifEmpty { image }, urls = (listOf(at) + i.urls).distinct())
        // the facts stay even when no footage is found
        item(t.id, i.id) { i }
        RemakeLog.i("", "news «${i.name.take(80)}»: ${b.facts.size} facts · $subject · $queries")
        val clips = clips(t, subject, queries, taken, task, say)
        return i.copy(clips = clips, clip = clips.first().id, state = "ready", error = "")
    }

    private fun clips(t: NTopic, subject: String, queries: List<String>, taken: Set<String>, task: BgTasks.Task, say: (String) -> Unit): List<RFound> {
        val stop = AtomicBoolean(false)
        val marks = RemakeUsed.marks()
        val skip = marks.ids + taken
        val sf = SearchFilters(limit = 40)
        fun tick(n: Int, q: String) { if (task.cancelled) stop.set(true); say(t("ищу видеоряд: $n · $q", "finding footage: $n · $q")) }
        val short = if (t.shape == "h") emptyList() else ShortsSearch.search(queries, sf, stop, { it.id !in skip }) { n, q -> tick(n, q) }
        BgTasks.checkpoint()
        val videos = if (t.shape == "v" && short.size >= 12) emptyList() else YouTube.search(queries, sf, stop, { it.id in skip }) { n, q -> tick(n, q) }
        BgTasks.checkpoint()
        val all = TopicLogic.mix((short.map { "s" + it.query to it } + videos.map { it.query to it }).map { (q, v) ->
            q to RFound(v.id, v.url, v.title, v.channel, maxOf(0L, v.duration) * 1000, v.views, "https://i.ytimg.com/vi/${v.id}/mqdefault.jpg", v.isShort, v.uploadText)
        }).filter { it.id !in skip }.take(30)
        // the cards of Shorts have no length
        val pages = Par.map(all) { _, f -> if (f.durMs > 0) null else WatchNext.get(f.id) }
        val full = all.mapIndexed { k, f -> pages[k]?.let { p -> f.copy(durMs = maxOf(0L, p.duration) * 1000, channel = f.channel.ifBlank { p.channel }) } ?: f }
        fun fit(max: Int) = full.filter { it.durMs / 1000 in 10..max.toLong() }
        // a bit longer is better than no video
        val l = fit(t.maxSec).ifEmpty { fit(maxOf(t.maxSec, TopicLogic.SHORTS_SEC)) }
        RemakeLog.i("", "footage: shorts ${short.size}, videos ${videos.size}, fit by length ${l.size} of ${full.size}")
        if (l.isEmpty()) error(t("Подходящего видео на YouTube не нашлось. Разрешите в ⚙ темы видео длиннее или любую ориентацию.", "No fitting video was found on YouTube. Allow longer videos or any orientation in ⚙ of the theme."))
        say(t("Gemini выбирает видеоряд из ${l.size}…", "Gemini picks the footage of ${l.size}…"))
        val pick = runCatching {
            RemakeJob.ask("", "news footage", RemakePrefs.models(t.opt.model, true)) { m ->
                Llm.complete(Provider.GEMINI, m, "", RemakeFind.pickPrompt(Prompts.get("remake_news_clip"), subject, l, 10), json = true, maxTokens = 2000, task = "remake_news", schema = RemakeFind.PICK_SCHEMA, neighbours = false, light = true)
            }.text.let { RemakeFind.parsePick(it, l.size, 10) }
        }.getOrElse { e -> if (e is CancellationException) throw e; RemakeLog.w("", "news footage: ${e.message}"); emptyList() }
        val best = if (pick.isEmpty()) l.take(10) else pick.map { l[it] }
        val seen = if (t.shape.isEmpty() && !t.clean) best else try {
            say(t("проверяю кадры", "checking the frames"))
            RemakeTopics.look(best, t.clean)
        } catch (e: Exception) { if (e is CancellationException) throw e; RemakeLog.w("", "footage look: ${e.message}"); best }
        return News.order(seen, t.shape, t.clean).take(5)
    }

    /** The news goes to the common line with its chosen footage. */
    fun give(ctx: Context, t: NTopic, i: NItem) {
        val f = i.clips.firstOrNull { it.id == i.clip } ?: i.clips.firstOrNull() ?: return
        val now = RemakePrefs.opt
        val o = t.opt.copy(mode = Remake.BY_TOPIC, clip = if (RemakePrefs.hasClip) t.opt.clip else "", proof = now.proof, proofSec = now.proofSec, voiceModel = now.voiceModel, model = now.model)
        val wish = t.prompt.replace(Regex("\\s*\\[[^\\[\\]]{2,60}]"), "")
        val batch = RemakeBatch.add(ctx, listOf(f), News.sayPrompt(Prompts.get("remake_news_say"), i, wish), o)
        item(t.id, i.id) { it.copy(state = "made", batch = batch, error = "") }
    }

    /** "News: 34" with the first titles. */
    fun note(ctx: Context) {
        val on = list().filter { it.on }
        if (on.isEmpty()) return
        val l = on.map { x -> x to found(x.id) }.filter { (_, s) -> s.viewedAt < s.at && s.items.any { it.state.isEmpty() } }
        val n = l.sumOf { (_, s) -> s.items.count { it.state.isEmpty() } }
        val title = if (n == 0) t("📰 Свежих новостей не нашлось", "📰 No fresh news were found") else t("📰 Новостей: ", "📰 News: ") + n
        val body = if (n == 0) t("Откройте «Новости»: там видно, что случилось.", "Open News to see what happened.")
            else l.joinToString("\n\n") { (x, s) -> x.name + "\n" + s.items.filter { it.state.isEmpty() }.take(if (l.size > 2) 2 else 4).joinToString("\n") { "• " + it.name.take(110) } }
        Notify.channels(ctx)
        val b = Notify.builder(ctx, Notify.doneChannel()).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title).setContentText(body.lines().getOrElse(1) { body })
            .setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true).setContentIntent(Nav.pending(ctx, NOTE_ID, intent(ctx)))
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(NOTE_ID, b.build())
        } catch (e: SecurityException) {
            // notifications permission not granted
        }
    }
}
