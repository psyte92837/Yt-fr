/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * "Book of complaints" of a topic (Share → Lumen → 📕): not one video but its whole subject area.
 * Topic by the AI → walk over "Up next" and search, every candidate judged by the AI → comments of each video, an equal
 * share of each → complaints read per video ([VocAi]) and merged across the videos.
 * The model only groups: people, videos and likes are counted here, quotes are the comments themselves.
 * Pure functions are covered by ComplaintsTest.
 */
object Complaints {
    const val MODE = "complaints"
    const val FILE = "complaints.json"
    const val CFG = "complaints_cfg.json"
    const val ITEMS = "complaints_items.json"
    const val TOPIC = "complaints_topic"
    const val PICK = "complaints_pick"
    const val BOOK = "complaints_book"

    /** [Video.query] of the videos the walk added. */
    const val TAG = "complaints"

    /** This many different people with one complaint — worth a product of its own. */
    const val MANY = 30
    private const val PICK_BATCH = 40
    private const val PER_CHANNEL = 2
    private const val WAVES = 4
    private const val SEED_CHARS = 40_000
    private const val VIDEO_CHARS = 14_000
    private val TYPES = setOf("pain", "case", "question", "objection", "idea")

    data class Topic(val domain: String, val audience: String, val queries: List<String>) {
        fun toJson(): JSONObject = JSONObject().put("domain", domain).put("audience", audience).put("queries", JSONArray(queries))
    }

    /** [videos] — similar videos to add (0 = only the shared one), [hint] — the user's own words about the topic. */
    data class Cfg(val videos: Int = 10, val hint: String = "", val topic: Topic? = null) {
        fun toJson(): JSONObject = JSONObject().put("videos", videos).put("hint", hint).also { o -> topic?.let { o.put("topic", it.toJson()) } }

        companion object {
            fun from(text: String?): Cfg {
                val o = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return Cfg()
                return Cfg(o.optInt("videos", 10), o.optString("hint"), o.optJSONObject("topic")?.let { topicOf(it) })
            }
        }
    }

    /** A comment: [m] with its short id, [cid] — YouTube's id for a direct link. */
    data class Msg(val m: Pains.Msg, val cid: String)

    data class Quote(val text: String, val likes: Int, val video: String, val cid: String) {
        val url get() = "https://www.youtube.com/watch?v=$video" + if (cid.isBlank()) "" else "&lc=$cid"
    }

    data class Complaint(
        val title: String, val detail: String, val who: String, val wants: String, val product: String, val post: String,
        val sev: Int, val people: Int, val videos: Int, val likes: Int, val quotes: List<Quote>
    )

    data class Book(
        val topic: String, val audience: String, val summary: String, val list: List<Complaint>,
        val videos: Int, val comments: Int, val model: String, val at: Long, val missed: Int = 0
    ) {
        fun toJson(): JSONObject = JSONObject().put("topic", topic).put("audience", audience).put("summary", summary)
            .put("videos", videos).put("comments", comments).put("model", model).put("at", at).put("missed", missed)
            .put("list", JSONArray(list.map { c ->
                JSONObject().put("title", c.title).put("detail", c.detail).put("who", c.who).put("wants", c.wants).put("product", c.product)
                    .put("post", c.post).put("sev", c.sev).put("people", c.people).put("videos", c.videos).put("likes", c.likes)
                    .put("quotes", JSONArray(c.quotes.map { JSONObject().put("text", it.text).put("likes", it.likes).put("video", it.video).put("cid", it.cid) }))
            }))
    }

    // ---- pure helpers

    private fun objects(a: JSONArray?): List<JSONObject> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
    private fun strings(a: JSONArray?): List<String> = (0 until (a?.length() ?: 0)).map { a!!.optString(it).trim() }.filter { it.isNotEmpty() }

    private fun topicOf(o: JSONObject): Topic? {
        val d = o.optString("domain").trim()
        val q = strings(o.optJSONArray("queries")).distinct().take(6)
        return if (d.isEmpty() || q.isEmpty()) null else Topic(d, o.optString("audience").trim(), q)
    }

    fun parseTopic(reply: String): Topic? =
        JsonText.firstObject(reply)?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { topicOf(it) }

    fun fromJson(text: String?): Book? {
        val o = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        return Book(
            o.optString("topic"), o.optString("audience"), o.optString("summary"),
            objects(o.optJSONArray("list")).map { c ->
                Complaint(c.optString("title"), c.optString("detail"), c.optString("who"), c.optString("wants"), c.optString("product"), c.optString("post"),
                    c.optInt("sev"), c.optInt("people"), c.optInt("videos"), c.optInt("likes"),
                    objects(c.optJSONArray("quotes")).map { Quote(it.optString("text"), it.optInt("likes"), it.optString("video"), it.optString("cid")) })
            },
            o.optInt("videos"), o.optInt("comments"), o.optString("model"), o.optLong("at"), o.optInt("missed")
        )
    }

    /** Comments as c1, c2… in the order of the videos: videos added later do not renumber the earlier ones. */
    fun messages(byVideo: List<Pair<String, List<Comment>>>): List<Msg> {
        val out = ArrayList<Msg>()
        for ((vid, list) in byVideo) for (c in list) {
            if (c.text.isNotBlank()) out += Msg(Pains.Msg("c" + (out.size + 1), vid, c.text.trim(), c.likes, c.author), c.id)
        }
        return out
    }

    /** The most viewed on-topic videos, at most [perChannel] of one channel while there are others. */
    fun choose(videos: List<Video>, need: Int, perChannel: Int = PER_CHANNEL): List<Video> {
        val used = HashMap<String, Int>()
        val (first, rest) = videos.distinctBy { it.id }.sortedByDescending { it.views }.partition {
            val n = used.merge(it.channelUrl.ifBlank { it.channel }, 1, Int::plus)!!
            n <= perChannel
        }
        return (first + rest).take(need.coerceAtLeast(0))
    }

    /** Items that can be a complaint, the most supported first; their numbers in the prompt are p1, p2… */
    fun candidates(items: List<VocCore.Item>, likes: Map<String, Int>): List<VocCore.Item> =
        items.filter { it.type in TYPES }.sortedWith(compareByDescending<VocCore.Item> { it.ids.size }
            .thenByDescending { it.ids.sumOf { id -> likes[id] ?: 0 } }.thenByDescending { it.sev })

    /** "p1 [pain ×3 ♥120 sev4] essence" lines within [limit] characters. */
    fun input(items: List<VocCore.Item>, likes: Map<String, Int>, limit: Int): String {
        val sb = StringBuilder()
        for ((i, x) in items.withIndex()) {
            val l = "p${i + 1} [${x.type} ×${x.ids.size} ♥${x.ids.sumOf { likes[it] ?: 0 }}" + (if (x.sev > 0) " sev${x.sev}" else "") + "] ${x.text}\n"
            if (sb.length + l.length > limit) break
            sb.append(l)
        }
        return sb.toString()
    }

    /** Different people behind the comments; a comment without an author counts as one person. */
    private fun people(list: List<Msg>) = list.map { it.m.author.ifBlank { it.m.id } }.toSet().size

    /** The most liked comments, first one from every video, then the rest. */
    fun quotes(list: List<Msg>, max: Int = 8): List<Quote> {
        val s = list.sortedByDescending { it.m.likes }.distinctBy { Voc.normalize(it.m.text) }
        val first = s.distinctBy { it.m.videoId }
        return (first + (s - first.toSet())).take(max).map { Quote(short(it.m.text, 400), it.m.likes, it.m.videoId, it.cid) }
    }

    /**
     * Complaints of an answer {"summary","complaints":[{…,"items":["p1"]}]}. Numbers and quotes come from the comments
     * behind the cited items; an item serves one complaint; a complaint without items is dropped. Null when nothing usable.
     */
    fun parseBook(reply: String, items: List<VocCore.Item>, msgs: List<Msg>): Pair<String, List<Complaint>>? {
        val o = JsonText.firstObject(reply)?.let { runCatching { JSONObject(it) }.getOrNull() }
        val a = o?.optJSONArray("complaints") ?: JsonSalvage.array(reply, "complaints")?.let { runCatching { JSONObject(it).optJSONArray("complaints") }.getOrNull() } ?: return null
        val byId = msgs.associateBy { it.m.id }
        val taken = HashSet<Int>()
        val list = objects(a).mapNotNull { c ->
            val title = c.optString("title").trim()
            if (title.isEmpty()) return@mapNotNull null
            val own = strings(c.optJSONArray("items")).mapNotNull { it.removePrefix("p").toIntOrNull()?.minus(1) }.filter { it in items.indices && taken.add(it) }.map { items[it] }
            val src = own.flatMap { it.ids }.distinct().mapNotNull { byId[it] }
            if (src.isEmpty()) return@mapNotNull null
            Complaint(title, c.optString("detail").trim(), c.optString("who").trim(), c.optString("wants").trim(), c.optString("product").trim(), c.optString("post").trim(),
                c.optInt("sev").coerceIn(0, 5), people(src), src.map { it.m.videoId }.toSet().size, src.sumOf { it.m.likes }, quotes(src))
        }
        return if (list.isEmpty()) null else o?.optString("summary").orEmpty().trim() to sorted(list)
    }

    fun sorted(list: List<Complaint>): List<Complaint> =
        list.sortedWith(compareByDescending<Complaint> { it.people }.thenByDescending { it.videos }.thenByDescending { it.likes }.thenByDescending { it.sev })

    /** Without AI: comments with words of a problem or distrust, as they are. */
    fun localList(msgs: List<Msg>, max: Int = 30): List<Complaint> =
        msgs.filter { !Voc.isSpam(it.m.text) && Voc.classify(it.m.text).let { c -> Voc.PAIN in c || Voc.OBJECTION in c } }
            .groupBy { Voc.normalize(it.m.text) }.values.map { g ->
                Complaint(short(g.first().m.text, 160), "", "", "", "", "", 0, people(g), g.map { it.m.videoId }.toSet().size, g.sumOf { it.m.likes }, quotes(g))
            }.let { sorted(it) }.take(max)

    private fun short(s: String, n: Int) = s.replace('\n', ' ').trim().let { if (it.length > n) it.take(n).trimEnd() + "…" else it }

    fun numbers(c: Complaint): String = listOfNotNull(
        (if (c.people >= MANY) "🔥 " else "👥 ") + t("людей: ", "people: ") + c.people,
        "▶ " + t("видео: ", "videos: ") + c.videos,
        "♥ " + Fmt.num(c.likes.toLong()),
        if (c.sev > 0) t("острота ", "severity ") + "${c.sev}/5" else null
    ).joinToString(" · ")

    /** One complaint in full: with every quote and a link to the comment. */
    fun detail(c: Complaint): String = buildString {
        append(numbers(c)).append("\n")
        if (c.detail.isNotBlank()) append('\n').append(c.detail).append('\n')
        listOf(t("Кто", "Who") to c.who, t("Чего хотят", "What they want") to c.wants, t("Что сделать", "What to make") to c.product, t("Пост-вопрос", "Question post") to c.post)
            .forEach { (h, v) -> if (v.isNotBlank()) append('\n').append(h).append(": ").append(v).append('\n') }
        if (c.quotes.isNotEmpty()) append('\n').append(t("Слово в слово:", "Word for word:")).append('\n')
        c.quotes.forEach { append("\n«").append(it.text).append("» ♥").append(it.likes).append('\n').append(it.url).append('\n') }
    }

    fun text(b: Book): String = buildString {
        append("📕 ").append(t("Книга жалоб", "Book of complaints")).append(": ").append(b.topic).append('\n')
        append(t("Видео: ", "Videos: ")).append(b.videos).append(t(" · комментариев: ", " · comments: ")).append(b.comments).append("\n\n")
        if (b.audience.isNotBlank()) append(t("Кто эти люди: ", "Who they are: ")).append(b.audience).append("\n\n")
        if (b.summary.isNotBlank()) append(b.summary).append("\n\n")
        b.list.forEachIndexed { i, c -> append(i + 1).append(". ").append(c.title).append('\n').append(detail(c)).append('\n') }
        append(note(b))
    }

    fun note(b: Book): String = (if (b.model.isBlank()) t("Без ИИ: комментарии отобраны по словам. ", "No AI: comments picked by keywords. ") else "AI: ${b.model}. ") +
        (if (b.missed > 0) t("Не прочитано частей: ", "Parts not read: ") + b.missed + t(" (перезапустите анализ — дочитаются только они). ", " (restart the analysis: only they are read again). ") else "") +
        t("Жалоба показывает, что проблема есть, но не что за решение заплатят. Авторы скрыты.", "A complaint shows that the problem exists, not that people will pay for a solution. Authors are hidden.")

    /** The complaints word for word with a request on top: paste into any AI to make a guide of them. */
    fun phrases(b: Book): String = buildString {
        append(t("Ниже фразы моих будущих покупателей, слово в слово. Помоги собрать по ним короткий практический гайд, который решает эти проблемы. " +
            "Но сначала задай мне пять вопросов, без которых хорошего текста не выйдет.",
            "Below are the words of my future customers, exactly as they said them. Help me turn them into a short practical guide that solves these problems. " +
                "But first ask me the five questions without which a good text is not possible."))
        append("\n\n").append(t("Тема: ", "Topic: ")).append(b.topic).append('\n')
        b.list.forEach { c ->
            append("\n# ").append(c.title).append(" (").append(t("людей: ", "people: ")).append(c.people).append(")\n")
            c.quotes.forEach { append("- «").append(it.text).append("»\n") }
        }
    }

    // ---- Android side: settings, walk, AI

    fun cfg(pid: String): Cfg = Cfg.from(Store.readFile(pid, CFG))
    fun saveCfg(pid: String, c: Cfg) = Store.writeFile(pid, CFG, c.toJson().toString())
    fun load(pid: String): Book? = fromJson(Store.readFile(pid, FILE))

    private fun langName() = if (Settings.lang == "en") "English" else "русский"

    /** The videos the walk starts from: the shared one, or the marked ones of a channel. */
    fun seeds(p: Project): List<Video> {
        val all = Store.videos(p.id).values.toList()
        val id = YtQuery.videoIdFromUrl(p.source)
        return all.filter { it.id == id || (id == null && it.marked && it.query != TAG) }
            .ifEmpty { all.filter { it.query != TAG }.sortedByDescending { it.views }.take(5) }
    }

    /** Videos the book is made of. */
    fun videos(p: Project): List<Video> {
        val s = seeds(p)
        return s + Store.videos(p.id).values.filter { v -> v.query == TAG && s.none { it.id == v.id } }
    }

    /** Comments to load for [v]: the shared video deeper and with replies, the similar ones evenly. */
    fun collectConfig(p: Project, v: Video): CollectConfig =
        if (v.query == TAG) p.collect.copy(commentsLimit = 200, replies = false) else p.collect.copy(commentsLimit = 500)

    private fun topic(p: Project, seeds: List<Video>, prov: Provider?): Topic {
        val c = cfg(p.id)
        c.topic?.let { return it }
        val title = seeds.firstOrNull()?.title.orEmpty().ifBlank { p.name }
        val plain = Topic(c.hint.ifBlank { title }, "", listOf(c.hint, title).filter { it.isNotBlank() }.distinct())
        if (prov == null) return plain
        val data = seeds.joinToString("\n\n") { v ->
            v.title + " — " + v.channel + (if (v.tags.isEmpty()) "" else "\nTags: " + v.tags.take(12).joinToString(", ")) + "\n" + v.description.replace('\n', ' ').take(700)
        }
        val prompt = Prompts.fill(TOPIC, mapOf("lang" to langName(), "hint" to c.hint.ifBlank { "-" }, "data" to data))
        return try {
            LlmJson.call(prov, prov.fastModel, Prompts.SYSTEM, prompt, TOPIC, p.id, 1200, { parseTopic(it) }).value.also { saveCfg(p.id, c.copy(topic = it)) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            L.w("complaints", "topic: ${e.message}")
            plain
        }
    }

    /** On-topic videos of [list]: the AI judges by titles in batches; words of the topic when there is no AI or it failed. */
    private fun onTopic(pid: String, topic: Topic, list: List<Video>, prov: Provider?, cancel: AtomicBoolean): List<Video> {
        val kw = Relevance.keywords(topic.domain + " " + topic.queries.joinToString(" "))
        fun byWords(l: List<Video>) = l.filter { Relevance.matches(kw, it.title) }
        if (prov == null) return byWords(list)
        return Par.map(list.chunked(PICK_BATCH), cancel = cancel) { _, b ->
            val data = b.mapIndexed { i, v -> "${i + 1}. ${v.title} — ${v.channel}" }.joinToString("\n")
            val prompt = Prompts.fill(PICK, mapOf("domain" to topic.domain, "audience" to topic.audience.ifBlank { "-" }, "data" to data))
            try {
                val r = Llm.complete(prov, prov.fastModel, Prompts.SYSTEM, prompt, json = true, maxTokens = 600, task = PICK, pid = pid)
                if (TopicFilter.hasVerdict(r.text)) TopicFilter.parseIndexes(r.text).let { yes -> b.filterIndexed { i, _ -> i + 1 in yes } } else byWords(b)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                L.w("complaints", "pick: ${e.message}")
                byWords(b)
            }
        }.filterNotNull().flatten()
    }

    /** Adds similar videos of the topic until there are [Cfg.videos] of them: search and "Up next" of the source, then "Up next" of what was found. */
    fun walk(p: Project, cancel: AtomicBoolean, progress: (String) -> Unit): String {
        val prov = Provider.active()
        val seeds = seeds(p)
        if (seeds.isEmpty()) throw IllegalStateException(t("Исходное видео не загрузилось", "The source video did not load"))
        progress(t("ИИ определяет тему…", "AI finds the topic…"))
        val topic = topic(p, seeds, prov)
        val target = cfg(p.id).videos
        val had = Store.videos(p.id).values.filter { it.query == TAG }
        val need = target - had.size
        val seen = Store.videos(p.id).keys.toHashSet()
        val opened = HashSet<String>()
        val good = ArrayList<Video>()
        var checked = 0
        var wave = 0
        while (wave < WAVES && good.size < need && !cancel.get()) {
            progress(t("Обход похожих: ", "Similar videos: ") + "${minOf(good.size, need)}/$need · " + topic.domain)
            val found = ArrayList<Video>()
            if (wave == 0) try {
                found += YouTube.search(topic.queries, SearchFilters(excludeShorts = true, limit = maxOf(40, need * 3)), cancel)
            } catch (e: Exception) {
                L.w("complaints", "search: ${e.message}")
            }
            val from = (if (wave == 0) seeds + had.shuffled() else good.sortedByDescending { it.views }).filter { it.id !in opened }.take(5)
            from.forEach { opened += it.id }
            Par.map(from, cancel = cancel) { _, v -> WatchNext.get(v.id).items }.filterNotNull().flatten().filter { !it.isShort }.forEach {
                found += Video(id = it.id, url = it.url, title = it.title, channel = it.channel, channelUrl = it.channelUrl, uploadMs = it.uploadMs,
                    uploadText = it.uploadText, views = it.views, duration = it.duration, thumb = it.thumb)
            }
            val fresh = found.filter { seen.add(it.id) }
            if (fresh.isEmpty() && from.isEmpty()) break
            checked += fresh.size
            good += onTopic(p.id, topic, fresh, prov, cancel)
            wave++
        }
        val picked = choose(good, need).onEach { it.query = TAG }
        if (picked.isNotEmpty()) Store.mergeVideos(p.id, picked)
        return topic.domain + t(" · проверено ", " · checked ") + checked + t(", взято ", ", taken ") + picked.size +
            if (had.isEmpty()) "" else t(" (всего ", " (total ") + (had.size + picked.size) + ")"
    }

    private fun loadMessages(p: Project): Pair<List<Video>, List<Msg>> {
        val vids = videos(p)
        return vids to messages(vids.map { it.id to Store.comments(p.id, it.id) })
    }

    /** Reads the comments and writes the book. Without AI (or when it fails and there is no earlier book) — keyword complaints. */
    fun build(p: Project, force: Boolean = false, progress: (String) -> Unit = {}): Book {
        val (vids, msgs) = loadMessages(p)
        if (msgs.isEmpty()) throw IllegalStateException(t("Комментарии не собраны (отключены или недоступны)", "No comments collected (disabled or unavailable)"))
        val withComments = msgs.map { it.m.videoId }.toSet().size
        val topic = cfg(p.id).topic
        val name = topic?.domain ?: vids.firstOrNull()?.title.orEmpty()
        fun save(b: Book) = b.also { Store.writeFile(p.id, FILE, it.toJson().toString()) }
        fun local() = Book(name, topic?.audience.orEmpty(), "", localList(msgs), withComments, msgs.size, "", System.currentTimeMillis())
        val prov = Provider.active() ?: Provider.MANUAL.takeIf { Relay.mode != "off" } ?: return save(local())
        try {
            // each video is read apart and within its own share: one viral video does not crowd out the others
            val tags = vids.associate { it.id to (it.query == TAG) }
            val batches = msgs.groupBy { it.m.videoId }.flatMap { (vid, l) ->
                VocCore.batches(VocAi.lines(l.map { it.m }, if (tags[vid] == true) VIDEO_CHARS else SEED_CHARS), VocAi.BATCH)
            }
            progress(t("ИИ читает комментарии…", "AI reads the comments…"))
            val likes = msgs.associate { it.m.id to it.m.likes }
            var missed = 0
            val items = candidates(VocAi.read(prov, p.id, batches, ITEMS, force) { missed = it }, likes)
            if (items.isEmpty()) throw LlmException(t("В комментариях не нашлось жалоб.", "No complaints in the comments."))
            progress(t("ИИ собирает книгу жалоб…", "AI writes the book of complaints…"))
            val prompt = Prompts.fill(BOOK, mapOf("lang" to langName(), "domain" to name, "audience" to topic?.audience.orEmpty().ifBlank { "-" },
                "data" to input(items, likes, Settings.chunkChars)))
            val r = LlmJson.call(prov, prov.smartModel, Prompts.SYSTEM, prompt, BOOK, p.id, 8000, { parseBook(it, items, msgs) },
                arrayKey = "complaints", allowPartial = true)
            return save(Book(name, topic?.audience.orEmpty(), r.value.first, r.value.second, withComments, msgs.size, r.model, System.currentTimeMillis(), missed))
        } catch (e: Exception) {
            // an earlier AI book is worth more than keywords
            if (load(p.id)?.model.isNullOrBlank()) save(local())
            throw e
        }
    }

    /** Chat context: the book first, then the comments the question is about. */
    fun chatContext(pid: String, question: String): String {
        val p = Store.project(pid) ?: return ""
        val budget = Settings.chunkChars
        val head = load(pid)?.let { "Book of complaints:\n" + text(it).take(budget / 2) + "\n\n" }.orEmpty()
        val list = Pains.ordered(loadMessages(p).second.map { it.m })
        val pick = if (question.isBlank()) list else Retrieve.topK(question, list.map { it.text }, budget - head.length, minDocs = 20).map { list[it] }
        return head + "Comments:\n" + Pains.aiInput(pick, (budget - head.length).coerceAtLeast(4000))
    }

    fun write(b: Book, pdf: Boolean, out: OutputStream) {
        val r = mutableListOf<ReportKit.Block>()
        r += ReportKit.Hero(t("Голос аудитории", "Voice of the audience"), t("Книга жалоб", "Book of complaints"), b.topic,
            t("видео: ", "videos: ") + b.videos + t(" · комментариев: ", " · comments: ") + b.comments)
        if (b.audience.isNotBlank()) r += ReportKit.Paragraph("**" + t("Кто эти люди: ", "Who they are: ") + "**" + b.audience, 13f)
        if (b.summary.isNotBlank()) r += ReportKit.Paragraph(b.summary, 13.5f)
        r += ReportKit.Section(t("Жалобы", "Complaints"), t("Сначала то, что повторяет больше людей.", "What more people repeat comes first."))
        b.list.forEachIndexed { i, c ->
            val sb = StringBuilder("**").append(i + 1).append(". ").append(c.title).append("**\n").append(numbers(c))
            if (c.detail.isNotBlank()) sb.append('\n').append(c.detail)
            if (c.wants.isNotBlank()) sb.append('\n').append(t("Чего хотят: ", "They want: ")).append(c.wants)
            if (c.product.isNotBlank()) sb.append('\n').append(t("Что сделать: ", "To make: ")).append(c.product)
            if (c.post.isNotBlank()) sb.append('\n').append(t("Пост-вопрос: ", "Question post: ")).append(c.post)
            c.quotes.take(3).forEach { sb.append("\n«").append(short(it.text, 220)).append("»") }
            r += ReportKit.Insight(if (c.people >= MANY) "🔥" else "😣", sb.toString())
        }
        r += ReportKit.Footer(note(b))
        ReportKit.write(r, pdf, out, "Lumen · " + t("книга жалоб", "book of complaints"))
    }
}

val COMPLAINTS_PROMPTS = linkedMapOf(
    Complaints.TOPIC to (
        "Below is a YouTube video (or several of one channel): title, tags, description. We collect what the people of this subject area complain about.\n" +
            "The user's clarification (more important than the video when given): {hint}\n" +
            "Return JSON: {\"domain\":\"the subject area in 2-6 words, in {lang}: the life task or problem of the viewers, wider than this one video, narrower than a whole industry\"," +
            "\"audience\":\"who these people are, one sentence in {lang}\"," +
            "\"queries\":[\"5 YouTube search queries in the language of the video, 2-5 words each: different sides of the subject area where people discuss their own problems " +
            "(mistakes, does not work, how to start, reviews, my experience); no names of this channel\"]}\n\n{data}"
        ),
    Complaints.PICK to (
        "Subject area: {domain}\nPeople: {audience}\n\nVideos:\n{data}\n\n" +
            "Which videos belong to this subject area, so that the same people with the same problems comment on them? " +
            "Leave out other topics that only share a word, music, news, films, compilations and entertainment. Judge by meaning, any language is fine.\n" +
            "Return JSON only: {\"relevant\":[numbers]}. An empty array is fine."
        ),
    Complaints.BOOK to (
        "Ниже мысли из комментариев к видео YouTube на тему «{domain}» (люди: {audience}). Строка: номер [тип ×сколько комментариев ♥лайки sev острота] суть.\n" +
            "Собери книгу жалоб: что людям мешает, что у них не получается, что дорого, непонятно, раздражает, чему они не верят, чего им не хватает. " +
            "Одинаковые по смыслу мысли объедини в одну жалобу и перечисли в items ВСЕ их номера; каждый номер — только в одной жалобе. " +
            "Вопрос или просьба — тоже жалоба, если за ними стоит нерешённая проблема.\n" +
            "Пропусти: недовольство самим роликом, автором, звуком и рекламой; споры о политике; всё не по теме; похвалу и шутки. Не выдумывай жалоб, которых нет в данных.\n" +
            "Верни JSON на языке {lang}:\n" +
            "{\"summary\":\"3-4 предложения: что болит сильнее всего и чего этим людям не дают готовые решения\"," +
            "\"complaints\":[{\"title\":\"жалоба словами самих людей, до 10 слов\",\"detail\":\"суть и причина, 1-2 предложения\",\"who\":\"у кого, коротко\"," +
            "\"wants\":\"какой результат им нужен\",\"product\":\"что для них сделать: гайд, чек-лист, видео, сервис — конкретно, одна фраза\"," +
            "\"post\":\"короткий пост-вопрос на эту тему, на который захочется ответить, без рекламы\",\"sev\":1-5,\"items\":[\"p1\",\"p7\"]}]}\n" +
            "До 20 жалоб, самые частые первыми.\n\n{data}"
        )
)
