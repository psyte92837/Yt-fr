/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

/** A theme whose news are gathered every morning, with the choices of the videos made from them. */
data class NTopic(
    val id: String, val name: String = "", val request: String = "",
    val count: Int = 20,
    /** Ids of [News.SOURCES]. */
    val sources: List<String> = News.DEFAULT_SOURCES,
    /** Own feeds or sites, one per line; subreddits, one per line. */
    val feeds: String = "", val subs: String = "",
    /** Languages of the news; empty — any. */
    val langs: List<String> = emptyList(),
    /** Not older than this. */
    val hours: Int = 48,
    val stop: String = "", val on: Boolean = true,
    /** The footage: "v" / "h" / "" and the longest video, seconds; without texts on the picture when there is a choice. */
    val shape: String = "v", val maxSec: Int = 90, val clean: Boolean = true,
    /** The best footage is taken without asking. */
    val auto: Boolean = true,
    val prompt: String = "", val opt: ROptions = ROptions(mode = Remake.BY_TOPIC),
    val queries: List<NQuery> = emptyList(), val queriesFor: String = "",
    val lastDay: String = ""
)

data class NQuery(val lang: String, val q: String)

/** One news. [urls] — all its pages, the direct ones first; [from] — ids of the sources that had it. */
data class NItem(
    val id: String, val title: String, val urls: List<String>, val source: String = "", val at: Long = 0, val summary: String = "", val image: String = "",
    val from: List<String> = emptyList(), val lang: String = "",
    /** How many times it was met: many write about it. */
    val met: Int = 1,
    /** The title and "why it is interesting" in the language of the app, from Gemini. */
    val tr: String = "", val why: String = "",
    /** "" — new, "ready" — the footage is found and waits for the choice, "made" — given to the line of videos, "error". */
    val state: String = "", val error: String = "",
    val facts: List<String> = emptyList(), val clips: List<RFound> = emptyList(), val clip: String = "",
    val batch: String = ""
) {
    val url: String get() = urls.firstOrNull().orEmpty()
    val name: String get() = tr.ifBlank { title }.ifBlank { url }
}

data class NList(val items: List<NItem> = emptyList(), val picked: Set<String> = emptySet(), val at: Long = 0, val viewedAt: Long = 0,
                 /** What every source gave the last time: "Google News" → "34" or an error. */
                 val report: List<Pair<String, String>> = emptyList())

/** What Gemini takes out of an article for a video. */
data class NBrief(val title: String, val facts: List<String>, val subject: String, val queries: List<String>)

/** News for the section "Clips", pure part: addresses of the feeds, their reading, repeats, texts of articles, answers of Gemini. */
object News {
    const val GOOGLE = "google"
    const val BING = "bing"
    const val TRENDS = "trends"
    const val REDDIT = "reddit"
    const val HN = "hn"
    const val GDELT = "gdelt"
    const val OWN = "own"
    val SOURCES = listOf(GOOGLE, BING, REDDIT, HN, GDELT, TRENDS)
    val DEFAULT_SOURCES = listOf(GOOGLE, BING, REDDIT)
    val HOURS = listOf(24, 48, 72, 168, 720)
    val COUNTS = listOf(5, 10, 20, 30, 50, 100)
    val MAX_SECS = listOf(30, 45, 60, 90, 120, 180, 300)
    const val MAX_COUNT = 100
    /** News shown to Gemini at once. */
    const val TO_PICK = 150
    const val KEEP = 300
    /** An article shorter than this tells nothing. */
    const val MIN_TEXT = 250

    fun sourceName(id: String): String = when (id) {
        GOOGLE -> t("Google Новости", "Google News")
        BING -> t("Bing Новости", "Bing News")
        TRENDS -> t("Тренды Google", "Google Trends")
        REDDIT -> "Reddit"
        HN -> "Hacker News"
        GDELT -> t("GDELT (мировые СМИ)", "GDELT (world media)")
        OWN -> t("Мои ленты", "My feeds")
        else -> id
    }

    // ---------- addresses ----------

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun country(lang: String): String = VideoLang.country(VideoLang.ONLY, listOf(lang)).ifEmpty {
        when (lang) { "tt", "ba" -> "RU"; "zh" -> "CN"; "uz" -> "UZ"; "he" -> "IL"; "el" -> "GR"; "cs" -> "CZ"; "sv" -> "SE"; "da" -> "DK"; "nl", "ro", "hu", "fi", "bg" -> lang.uppercase(); else -> "US" }
    }

    fun googleUrl(q: NQuery, hours: Int): String {
        val c = country(q.lang)
        val hl = when (q.lang) { "en" -> "en-US"; "zh" -> "zh-CN"; "pt" -> "pt-BR"; else -> q.lang }
        val ce = when (q.lang) { "zh" -> "zh-Hans"; "pt" -> "pt-419"; else -> q.lang }
        return "https://news.google.com/rss/search?q=${enc(q.q + " when:${maxOf(1, hours / 24)}d")}&hl=$hl&gl=$c&ceid=$c:$ce"
    }

    fun bingUrl(q: NQuery, hours: Int): String = "https://www.bing.com/news/search?q=${enc(q.q)}&format=rss&setlang=${q.lang}&cc=${country(q.lang)}" +
        "&qft=" + enc("sortbydate=\"1\"+interval=\"${if (hours <= 24) 7 else if (hours <= 168) 8 else 9}\"").replace("%2B", "+")

    private fun span(hours: Int) = if (hours <= 24) "day" else if (hours <= 168) "week" else "month"
    fun redditUrl(q: String, hours: Int): String = "https://www.reddit.com/search.rss?q=${enc(q)}&sort=top&t=${span(hours)}&limit=50"
    fun subredditUrl(name: String, hours: Int): String = "https://www.reddit.com/r/$name/top.rss?t=${span(hours)}&limit=50"

    /** "r/cars", "https://reddit.com/r/cars/", "cars". */
    fun subreddits(s: String): List<String> = s.split('\n', ',', ' ', ';').map { it.trim().trimEnd('/').substringAfterLast("r/").substringBefore('/') }
        .filter { it.matches(Regex("[A-Za-z0-9_]{2,30}")) }.distinctBy { it.lowercase() }

    fun feeds(s: String): List<String> = s.lines().map { it.trim() }.filter { '.' in it && ' ' !in it }.map { if (it.startsWith("http")) it else "https://$it" }.distinct()

    fun hnUrl(q: String, since: Long): String = "https://hn.algolia.com/api/v1/search?query=${enc(q)}&tags=story&hitsPerPage=30&numericFilters=${enc("created_at_i>${since / 1000},points>5")}"

    fun gdeltUrl(q: NQuery, hours: Int): String {
        val name = Locale(q.lang).getDisplayLanguage(Locale.ENGLISH).lowercase().replace(" ", "")
        return "https://api.gdeltproject.org/api/v2/doc/doc?query=${enc(q.q + " sourcelang:$name")}&mode=artlist&format=json&maxrecords=50&sort=hybridrel&timespan=${minOf(hours, 720)}h"
    }

    fun trendsUrl(lang: String): String = "https://trends.google.com/trending/rss?geo=${country(lang)}"

    // ---------- reading ----------

    /** Bytes of a page or a feed as text: the encoding of the header, then the one it names itself, then UTF-8. */
    fun text(b: ByteArray, header: String?): String {
        val head = String(b, 0, minOf(b.size, 3000), Charsets.ISO_8859_1)
        val own = Regex("(?:encoding|charset)\\s*=\\s*[\"']?([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
        val cs = listOfNotNull(header, own).firstNotNullOfOrNull { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        return String(b, cs).removePrefix("\uFEFF")
    }

    fun time(s: String): Long {
        val x = s.trim()
        if (x.isEmpty()) return 0
        runCatching { return OffsetDateTime.parse(x).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(x).toEpochMilli() }
        for (f in listOf("EEE, d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm:ss z", "d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm Z", "yyyyMMdd'T'HHmmss'Z'", "yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd HH:mm:ss"))
            runCatching { SimpleDateFormat(f, Locale.US).apply { if ("'Z'" in f) timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(x)?.let { return it.time } }
        return 0
    }

    private fun plain(html: String): String = Jsoup.parse(html).text().trim()
    private fun Element.kid(vararg names: String): Element? = names.firstNotNullOfOrNull { n -> children().firstOrNull { it.tagName().equals(n, true) } }
    private fun Element.kidText(vararg names: String): String = kid(*names)?.text()?.trim().orEmpty()

    fun make(title: String, url: String, source: String, at: Long, summary: String, image: String, from: String, lang: String): NItem? {
        val x = title.replace(Regex("\\s+"), " ").trim()
        if (x.length < 5 || !url.startsWith("http")) return null
        return NItem(idOf(x), x, listOf(url), source.trim(), at, summary.replace(Regex("\\s+"), " ").trim().take(600), image.takeIf { it.startsWith("http") }.orEmpty(), listOf(from), lang)
    }

    fun idOf(title: String): String = java.security.MessageDigest.getInstance("SHA-1").digest(title.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { title }.toByteArray())
        .take(8).joinToString("") { "%02x".format(it) }

    /** RSS 2.0 or Atom of [from]. */
    fun feed(xml: String, from: String, lang: String): List<NItem> {
        val d = Jsoup.parse(xml, "", Parser.xmlParser())
        val site = d.select("channel > title, feed > title").firstOrNull()?.text().orEmpty()
        return d.select("item, entry").flatMap { e ->
            val at = time(e.kidText("pubDate", "published", "updated", "dc:date"))
            if (from == TRENDS) return@flatMap e.children().filter { it.tagName().equals("ht:news_item", true) }.mapNotNull { n ->
                make(n.kidText("ht:news_item_title"), n.kidText("ht:news_item_url"), n.kidText("ht:news_item_source"), at, e.kidText("title"), n.kidText("ht:news_item_picture"), from, lang)
            }
            val links = e.children().filter { it.tagName().equals("link", true) }
            var url = (links.firstOrNull { it.attr("rel").let { r -> r.isEmpty() || r == "alternate" } } ?: links.firstOrNull())?.let { it.text().trim().ifEmpty { it.attr("href") } }.orEmpty()
            val html = e.kidText("content:encoded").ifEmpty { e.kidText("description") }.ifEmpty { e.kidText("summary", "content") }
            var title = plain(e.kidText("title"))
            var source = e.kidText("source", "News:Source").ifEmpty { if (from == OWN) site else "" }
            var summary = plain(html)
            var image = e.kidText("News:Image").ifEmpty { e.children().firstOrNull { it.tagName().lowercase() in setOf("enclosure", "media:content", "media:thumbnail") && it.attr("type").let { x -> x.isEmpty() || x.startsWith("image") } }?.attr("url").orEmpty() }
            when (from) {
                GOOGLE -> { title = title.removeSuffix(" - $source"); summary = "" }
                BING -> url = direct(url)
                REDDIT -> {
                    val body = Jsoup.parse(html)
                    val out = body.select("a").firstOrNull { it.text() == "[link]" }?.attr("href").orEmpty()
                    if (out.startsWith("http") && !Regex("https?://([a-z0-9-]+\\.)*(reddit\\.com|redd\\.it|redditmedia\\.com|imgur\\.com)(/|$).*").matches(out)) url = out
                    source = "r/" + (e.kid("category")?.attr("term")?.ifEmpty { null } ?: "reddit")
                    summary = body.select(".md").text()
                }
            }
            if (image.isEmpty()) image = Regex("<img\\b[^>]*\\bsrc=[\"'](https?[^\"']+)").find(html)?.groupValues?.get(1).orEmpty()
            listOfNotNull(make(title, url, source, at, summary, image, from, lang))
        }
    }

    /** Bing wraps the page into its own counter. */
    fun direct(url: String): String = if ("bing.com/news/apiclick" !in url) url else
        Regex("[?&]url=([^&]+)").find(url)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.takeIf { it.startsWith("http") } ?: url

    fun hn(json: String): List<NItem> = JSONObject(json).optJSONArray("hits").objects().mapNotNull { o ->
        make(o.optString("title"), o.optString("url").ifEmpty { "https://news.ycombinator.com/item?id=" + o.optString("objectID") }, "Hacker News", o.optLong("created_at_i") * 1000, plain(o.optString("story_text")), "", HN, "en")
    }

    fun gdelt(json: String, lang: String): List<NItem> = JSONObject(json).optJSONArray("articles").objects().mapNotNull { o ->
        // its titles come with spaces before the marks
        make(o.optString("title").replace(Regex(" +([,.:;!?%])"), "$1"), o.optString("url"), o.optString("domain"), time(o.optString("seendate")), "", o.optString("socialimage"), GDELT, lang)
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it).trim() }.filter { it.isNotEmpty() }

    /** The feed a site names on its page. */
    fun feedOf(html: String, base: String): String? = Jsoup.parse(html, base).select("link[type=application/rss+xml], link[type=application/atom+xml]").firstOrNull()?.absUrl("href")?.takeIf { it.startsWith("http") }

    // ---------- links of Google News ----------

    fun googleId(url: String): String? = Regex("news\\.google\\.com/(?:rss/)?(?:articles|read)/([A-Za-z0-9_=-]+)").find(url)?.groupValues?.get(1)

    /** The body of the request that opens the link: the id with the time and the signature of its page. */
    fun googleAsk(id: String, page: String): String? {
        val sg = Regex("data-n-a-sg=\"([^\"]+)\"").find(page)?.groupValues?.get(1) ?: return null
        val ts = Regex("data-n-a-ts=\"(\\d+)\"").find(page)?.groupValues?.get(1) ?: return null
        val inner = "[\"garturlreq\",[[\"X\",\"X\",[\"X\",\"X\"],null,null,1,1,\"US:en\",null,1,null,null,null,null,null,0,1],\"X\",\"X\",1,[1,1,1],1,1,null,0,0,null,0],\"$id\",$ts,\"$sg\"]"
        return "f.req=" + enc(JSONArray().put(JSONArray().put(JSONArray().put("Fbv4je").put(inner))).toString())
    }

    fun googleAnswer(s: String): String? = Regex("garturlres\\\\?\",\\\\?\"(https?.*?)\\\\?\"").find(s)?.groupValues?.get(1)
        ?.replace("\\\\u003d", "=")?.replace("\\\\u0026", "&")?.replace("\\u003d", "=")?.replace("\\u0026", "&")?.replace("\\/", "/")?.trimEnd('\\')

    // ---------- the text of an article ----------

    /** (title, text, picture) of the page. */
    fun article(html: String, url: String): Triple<String, String, String> {
        val d: Document = Jsoup.parse(html, url)
        fun meta(vararg n: String) = n.firstNotNullOfOrNull { k -> d.select("meta[property=$k], meta[name=$k]").firstOrNull()?.attr("content")?.trim()?.ifEmpty { null } }.orEmpty()
        val title = meta("og:title", "twitter:title").ifEmpty { d.select("h1").firstOrNull()?.text().orEmpty() }.ifEmpty { d.title() }
        val image = meta("og:image", "twitter:image")
        val ld = d.select("script[type=application/ld+json]").firstNotNullOfOrNull { s -> Regex("\"articleBody\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\")").find(s.data())?.groupValues?.get(1)?.let { runCatching { JSONArray("[$it]").getString(0) }.getOrNull() } }
            ?.let { plain(it) }.orEmpty()
        d.select("script, style, noscript, nav, header, footer, aside, form, iframe, svg, figure figcaption, [class*=comment], [id*=comment], [class*=related], [class*=subscribe], [class*=cookie]").remove()
        // the block with the most text in paragraphs right in it; a page without paragraphs — the block with the most text of its own
        fun own(e: Element) = e.children().filter { it.tagName() in setOf("p", "h2", "h3", "ul", "ol", "blockquote") }.sumOf { it.text().length }
        val box = d.select("[itemprop=articleBody], article, main, section, div, td").maxByOrNull { own(it) }
        var text = if (box != null && own(box) >= MIN_TEXT) box.children().filter { it.tagName() in setOf("p", "h2", "h3", "ul", "ol", "blockquote") }.joinToString("\n") { it.text() }
        else d.select("[itemprop=articleBody], article, div, td").maxByOrNull { it.ownText().length }?.let { it.ownText().takeIf { s -> s.length >= MIN_TEXT }?.let { _ -> it.text() } }.orEmpty()
        if (ld.length > text.length) text = ld
        if (text.length < MIN_TEXT) meta("og:description", "description").let { if (it.length > text.length) text = it }
        return Triple(title, text.trim().take(12_000), image)
    }

    // ---------- repeats ----------

    /** Beginnings of the words that tell one title from another. */
    fun stems(title: String): Set<String> = title.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 3 || it.any { c -> c.isDigit() } }.map { it.take(5) }.toSet()

    fun same(a: Set<String>, b: Set<String>): Boolean {
        val m = minOf(a.size, b.size)
        val n = a.count { it in b }
        return m > 0 && (n == m && n >= 2 || n >= 3 && n >= m * 0.6)
    }

    /** One item for an event: it keeps every address, those of Google (closed by a redirect) last. */
    fun merge(l: List<NItem>): List<NItem> {
        val out = ArrayList<Pair<Set<String>, NItem>>()
        for (x in l) {
            val s = stems(x.title)
            val k = out.indexOfFirst { (o, y) -> y.id == x.id || same(o, s) }
            if (k < 0) { out += s to x; continue }
            val y = out[k].second
            val lead = if (googleId(y.url) != null && googleId(x.url) == null) x.copy(id = y.id) else y
            val urls = (listOf(lead.url) + y.urls + x.urls).distinct().sortedBy { if (googleId(it) != null) 1 else 0 }.take(8)
            out[k] = out[k].first to lead.copy(urls = urls, at = maxOf(x.at, y.at), from = (y.from + x.from).distinct(), met = x.met + y.met,
                summary = listOf(y.summary, x.summary).maxByOrNull { it.length }!!, image = lead.image.ifEmpty { x.image }.ifEmpty { y.image })
        }
        return out.map { it.second }
    }

    /** Fresh, without stop words and not offered before ([seen] — ids, [titles] — their titles). */
    fun fresh(l: List<NItem>, since: Long, stop: List<String>, seen: Set<String>, titles: List<Set<String>>): List<NItem> = l.filter { x ->
        val s = stems(x.title)
        (x.at == 0L || x.at >= since) && x.id !in seen && (x.title + " " + x.source + " " + x.summary).lowercase().let { w -> stop.none { it in w } } && titles.none { same(it, s) }
    }

    /** The list for Gemini: one of every source in turn, those many write about first. */
    fun mix(l: List<NItem>, n: Int = TO_PICK): List<NItem> {
        val g = l.sortedWith(compareByDescending<NItem> { it.met }.thenByDescending { it.at }).groupBy { it.from.first() }.values.map { ArrayDeque(it) }
        val out = ArrayList<NItem>()
        while (out.size < n && g.any { it.isNotEmpty() }) for (q in g) q.removeFirstOrNull()?.let { if (out.size < n) out += it }
        return out
    }

    /** The new list of a theme: fresh first, then those ticked, never looked at, or already in work. */
    fun list(old: NList, fresh: List<NItem>, now: Long, report: List<Pair<String, String>>): NList {
        val have = fresh.map { it.id }.toSet()
        val keep = old.items.filter { it.id !in have && (old.viewedAt < old.at || it.id in old.picked || it.state.isNotEmpty()) }
        return old.copy(items = (fresh + keep).take(KEEP), at = now, report = report)
    }

    // ---------- Gemini ----------

    fun ui(): String = if (Settings.lang == "ru") "русский" else "английский"

    val QUERY_SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"queries":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"lang":{"type":"STRING"},"q":{"type":"STRING"}},"required":["lang","q"]}}},"required":["queries"]}""")
    val PICK_SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"news":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"n":{"type":"INTEGER"},"title":{"type":"STRING"},"why":{"type":"STRING"}},"required":["n","title","why"]}}},"required":["news"]}""")
    val BRIEF_SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"title":{"type":"STRING"},"facts":{"type":"ARRAY","items":{"type":"STRING"}},"subject":{"type":"STRING"},"queries":{"type":"ARRAY","items":{"type":"STRING"}}},"required":["title","facts","subject","queries"]}""")

    private fun obj(answer: String): JSONObject? = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() }

    fun queryPrompt(template: String, t: NTopic): String = template
        .replace("{langs}", if (t.langs.isEmpty()) "выбери сам до 3 языков, на которых об этой теме пишут больше всего (обычно en и ru)" else t.langs.joinToString(", "))
        .replace("{request}", t.request.ifBlank { t.name }.trim())

    /** Queries of the answer in the wanted languages; every language has at least the request itself. */
    fun queries(answer: String, t: NTopic): List<NQuery> {
        val got = obj(answer)?.optJSONArray("queries").objects().map { NQuery(VideoLang.code(it.optString("lang")), it.optString("q").replace("\"", "").trim()) }
            .filter { it.lang.matches(Regex("[a-z]{2,3}")) && it.q.length in 2..80 && (t.langs.isEmpty() || it.lang in t.langs) }.distinctBy { it.lang + it.q.lowercase() }
        val need = t.langs.ifEmpty { if (got.isEmpty()) listOf("ru", "en") else emptyList() }.filter { l -> got.none { it.lang == l } }
        return got.groupBy { it.lang }.values.flatMap { it.take(4) }.take(16) + need.map { NQuery(it, t.request.ifBlank { t.name }.trim().take(80)) }
    }

    fun pickPrompt(template: String, t: NTopic, l: List<NItem>, ui: String = ui()): String = template.replace("{count}", t.count.toString()).replace("{ui}", ui)
        .replace("{list}", l.withIndex().joinToString("\n") { (i, x) -> "${i + 1}. ${x.title.take(160)} — ${x.source.take(40)}" + (if (x.met > 1) " — пишут: ${x.met}" else "") + if (x.summary.isNotEmpty()) " — ${x.summary.take(120)}" else "" })
        .replace("{request}", t.request.ifBlank { t.name }.trim())

    fun picked(answer: String, l: List<NItem>, count: Int): List<NItem> = obj(answer)?.optJSONArray("news").objects().mapNotNull { o ->
        l.getOrNull(o.optInt("n") - 1)?.copy(tr = o.optString("title").trim().take(200), why = o.optString("why").trim().take(300))
    }.distinctBy { it.id }.take(count)

    fun briefPrompt(template: String, title: String, source: String, text: String, ui: String = ui()): String =
        template.replace("{ui}", ui).replace("{title}", title).replace("{source}", source.ifBlank { "—" }).replace("{text}", text)

    fun brief(answer: String): NBrief? = obj(answer)?.let { o ->
        NBrief(o.optString("title").trim(), o.optJSONArray("facts").strings().map { it.take(300) }.take(14), o.optString("subject").trim().take(200), o.optJSONArray("queries").strings().map { it.replace("\"", "") }.filter { it.length in 2..90 }.distinctBy { it.lowercase() }.take(6))
    }?.takeIf { it.facts.isNotEmpty() }

    /** The task of the video: the facts of the news and how to tell it. */
    fun sayPrompt(template: String, x: NItem, wish: String): String = template.replace("{wish}", wish.trim()).replace("{source}", x.source.ifBlank { "—" }).replace("{title}", x.name)
        .replace("{facts}", x.facts.joinToString("\n") { "— $it" }).trim()

    /** Footage in the order of choice: the wanted shape, no texts on the picture, then as Gemini put them. */
    fun order(l: List<RFound>, shape: String, clean: Boolean): List<RFound> = l.withIndex().sortedWith(
        compareBy<IndexedValue<RFound>> { if (TopicLogic.shapeOk(shape, it.value.shape)) 0 else if (it.value.shape == Shape.UNKNOWN) 1 else 2 }.thenBy { if (clean) maxOf(0, it.value.text) else 0 }.thenBy { it.index }).map { it.value }

    // ---------- storage ----------

    private fun make(prompt: String, opt: ROptions) = Remake.itemJson(RItem("x", "", 0, prompt, opt))

    fun topicJson(t: NTopic): JSONObject = JSONObject().put("id", t.id).put("name", t.name).put("request", t.request).put("count", t.count).put("sources", JSONArray(t.sources))
        .put("feeds", t.feeds).put("subs", t.subs).put("langs", JSONArray(t.langs)).put("hours", t.hours).put("stop", t.stop).put("on", t.on).put("shape", t.shape).put("maxSec", t.maxSec)
        .put("clean", t.clean).put("auto", t.auto).put("make", make(t.prompt, t.opt)).put("queriesFor", t.queriesFor).put("lastDay", t.lastDay)
        .put("queries", JSONArray().apply { t.queries.forEach { put(JSONObject().put("lang", it.lang).put("q", it.q)) } })

    fun topicFrom(o: JSONObject): NTopic? {
        val id = o.optString("id").takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() } } ?: return null
        val m = o.optJSONObject("make")?.let { Remake.itemFrom(it) }
        return NTopic(id, o.optString("name"), o.optString("request"), o.optInt("count", 20).coerceIn(1, MAX_COUNT), o.optJSONArray("sources").strings().filter { it in SOURCES }, o.optString("feeds"), o.optString("subs"),
            o.optJSONArray("langs").strings(), o.optInt("hours", 48), o.optString("stop"), o.optBoolean("on", true), o.optString("shape", "v"), o.optInt("maxSec", 90), o.optBoolean("clean", true), o.optBoolean("auto", true),
            m?.prompt.orEmpty(), m?.opt ?: ROptions(mode = Remake.BY_TOPIC), o.optJSONArray("queries").objects().map { NQuery(it.optString("lang"), it.optString("q")) }, o.optString("queriesFor"), o.optString("lastDay"))
    }

    fun topicsJson(l: List<NTopic>): String = JSONArray().apply { l.forEach { put(topicJson(it)) } }.toString()
    fun topicsFrom(s: String): List<NTopic> = runCatching { JSONArray(s).objects().mapNotNull { topicFrom(it) } }.getOrDefault(emptyList())

    fun listJson(l: NList): String = JSONObject().put("at", l.at).put("viewedAt", l.viewedAt).put("picked", JSONArray(l.picked.toList()))
        .put("report", JSONArray().apply { l.report.forEach { put(JSONArray().put(it.first).put(it.second)) } })
        .put("items", JSONArray().apply {
            l.items.forEach { x ->
                put(JSONObject().put("id", x.id).put("title", x.title).put("urls", JSONArray(x.urls)).put("source", x.source).put("at", x.at).put("summary", x.summary).put("image", x.image)
                    .put("from", JSONArray(x.from)).put("lang", x.lang).put("met", x.met).put("tr", x.tr).put("why", x.why).put("state", x.state).put("error", x.error).put("facts", JSONArray(x.facts))
                    .put("clips", JSONObject(RemakeFind.searchJson(RSearch(found = x.clips)))).put("clip", x.clip).put("batch", x.batch))
            }
        }).toString()

    fun listFrom(s: String): NList = runCatching {
        val o = JSONObject(s)
        NList(o.optJSONArray("items").objects().map { x ->
            NItem(x.optString("id"), x.optString("title"), x.optJSONArray("urls").strings(), x.optString("source"), x.optLong("at"), x.optString("summary"), x.optString("image"), x.optJSONArray("from").strings(), x.optString("lang"),
                x.optInt("met", 1), x.optString("tr"), x.optString("why"), x.optString("state"), x.optString("error"), x.optJSONArray("facts").strings(),
                x.optJSONObject("clips")?.let { RemakeFind.searchFrom(it.toString()).found }.orEmpty(), x.optString("clip"), x.optString("batch"))
        }, o.optJSONArray("picked").strings().toSet(), o.optLong("at"), o.optLong("viewedAt"),
            o.optJSONArray("report")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONArray(it) }.map { it.optString(0) to it.optString(1) } }.orEmpty())
    }.getOrDefault(NList())
}
