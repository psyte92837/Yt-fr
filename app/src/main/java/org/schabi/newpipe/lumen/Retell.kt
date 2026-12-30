/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URL
import java.net.URLDecoder
import kotlin.math.max

/** A picture of the article kept on the phone: [file] in the folder of the video, [alt] — its caption on the page. */
data class RtPic(val file: String, val alt: String, val w: Int, val h: Int)

/** The news read from its page. */
data class RtArticle(val title: String, val text: String, val source: String, val url: String, val pics: List<RtPic> = emptyList())

/** One picture on the screen; [again] — how many times it was shown before. */
data class RtSlide(val fromMs: Long, val toMs: Long, val pic: Int, val again: Int)

/**
 * "Retelling of a news": an article by its link becomes a vertical short of a chosen length — a voice, subtitles and the
 * pictures of the article itself. Pure part: links, pictures of the page, the request, the answer, the pictures on the timeline.
 */
object Retell {
    const val TASK = "remake_retell"
    /** [EBlock.ask] of everything this section puts into the project. */
    const val MARK = "retell"
    const val SEC = 30
    const val MIN_SEC = 10
    const val MAX_SEC = 180
    val SECS = listOf(15, 30, 45, 60, 90)
    const val MAX_PICS = 9
    /** Letters a second of a Gemini voice whose long pauses are cut out ([RetellMotion.tight]). */
    private const val PACE = 15.0
    private const val FADE_MS = 400L

    // ---------- links ----------

    /** The link to a page in [text]; null for YouTube and Instagram: those are videos. */
    fun link(text: String): String? = YtLink.extractUrl(text)?.trimEnd('»', '"', '>', '…')
        ?.takeIf { !Regex("https?://([a-z0-9-]+\\.)*(youtube\\.com|youtu\\.be|instagram\\.com)([/?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(it) }

    private fun host(url: String): String = runCatching { URL(url).host.lowercase().removePrefix("www.") }.getOrDefault("")
    fun source(url: String): String = host(url)
    private fun google(h: String) = Regex("(^|\\.)google\\.[a-z.]{2,6}$").containsMatchIn(h) || h == "share.google" || h == "g.co"

    /** Where a page that only leads further goes ("Share" of Google, a redirect without HTTP); null — this is the page itself. */
    fun hop(html: String, url: String): String? {
        val g = google(host(url)) && !host(url).startsWith("blog.")
        fun ok(s: String?): String? = s?.trim()?.trim('\'', '"')?.let { runCatching { URL(URL(url), it).toString() }.getOrNull() }
            ?.takeIf { it.startsWith("http") && it != url && !(g && google(host(it)) && "/url?" !in it) }
        if (g) Regex("[?&](?:q|url)=(https?[^&#]+)").find(url)?.let { m -> ok(runCatching { URLDecoder.decode(m.groupValues[1], "UTF-8") }.getOrNull())?.let { return it } }
        val d = Jsoup.parse(html, url)
        val meta = d.select("meta[http-equiv]").firstOrNull { it.attr("http-equiv").equals("refresh", true) && !it.parents().`is`("noscript") }
            ?.let { Regex("^\\s*(\\d+)[^;]*;\\s*url\\s*=\\s*(.+)", RegexOption.IGNORE_CASE).find(it.attr("content")) }
        // a page that reloads itself every few minutes is not a redirect
        if (meta != null && (meta.groupValues[1].toIntOrNull() ?: 0) <= 5) ok(meta.groupValues[2])?.let { return it }
        val short = d.body().text().length < News.MIN_TEXT
        if (g || short) d.select("script").firstNotNullOfOrNull { s ->
            Regex("location(?:\\.href)?\\s*(?:=|\\.replace\\(|\\.assign\\()\\s*[\"'](https?:[^\"']+)").find(s.data())?.groupValues?.get(1)
        }?.replace("\\/", "/")?.replace("\\x3d", "=")?.replace("\\x26", "&")?.let { ok(it) }?.let { return it }
        return if (!g) null else d.select("a[href]").firstNotNullOfOrNull { a ->
            ok(a.attr("href"))?.takeIf { !Regex("(gstatic|googleapis|youtube|schema|w3)\\.(com|org)").containsMatchIn(host(it)) }
        }
    }

    /** An address that only leads further: short links and "Share" of Google. */
    fun leads(url: String): Boolean = host(url).let { h -> google(h) || h in SHORT }
    private val SHORT = setOf("t.co", "bit.ly", "clck.ru", "goo.su", "tinyurl.com", "vk.cc", "is.gd", "ow.ly", "buff.ly", "dlvr.it", "fb.me", "lnkd.in")

    /** [url] without the marks of where it was shared. */
    fun clean(url: String): String = runCatching {
        val q = url.indexOf('?').takeIf { it >= 0 } ?: return url
        val hash = url.indexOf('#', q).let { if (it < 0) "" else url.substring(it) }
        val kept = url.substring(q + 1).removeSuffix(hash).split('&').filterNot { Regex("(shem|utm_[a-z]+|fbclid|gclid|yclid|ysclid|igshid)(=.*)?").matches(it) }
        url.substring(0, q) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + hash
    }.getOrDefault(url)

    // ---------- posts of X ----------

    fun postId(url: String): String? = Regex("^https?://(?:www\\.|mobile\\.)?(?:x|twitter)\\.com/[^/]+/status(?:es)?/(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)

    /** The post as JSON, from the service behind posts shown inside other sites (no key). */
    fun postUrl(id: String): String = "https://cdn.syndication.twimg.com/tweet-result?id=$id&lang=ru&token=" +
        ((id.toDoubleOrNull() ?: 0.0) / 1e15 * Math.PI).let { v -> (v.toLong().toString(36) + (v % 1).let { f -> var x = f; (1..8).joinToString("") { x *= 36; val d = x.toInt(); x -= d; d.toString(36) } }).replace("0", "") }

    /** Text and pictures of the post in [json]; [RtPic.file] is still an address there. */
    fun post(json: String, url: String): RtArticle? = runCatching {
        val o = JSONObject(json)
        fun body(x: JSONObject): String {
            var s = x.optString("text")
            // links to its own pictures at the end say nothing
            s = s.replace(Regex("https://t\\.co/\\w+"), "")
            return Jsoup.parse(s.replace("\n", "<br>")).wholeText().replace(Regex("[ \\t]+"), " ").trim()
        }
        fun photos(x: JSONObject): List<RtPic> {
            val a = x.optJSONArray("mediaDetails") ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { m -> m.optString("media_url_https").takeIf { it.startsWith("http") }?.let { RtPic(it, m.optString("ext_alt_text"), 0, 0) } }
        }
        val own = body(o)
        val quoted = o.optJSONObject("quoted_tweet")
        val text = listOfNotNull(own, quoted?.let { q -> body(q).takeIf { it.isNotEmpty() }?.let { "Цитата, ${q.optJSONObject("user")?.optString("name").orEmpty()}: $it" } }).filter { it.isNotEmpty() }.joinToString("\n")
        if (text.count { it.isLetter() } < 25) return null
        val who = o.optJSONObject("user")?.optString("name").orEmpty()
        RtArticle(text.lineSequence().first().take(120), text, if (who.isEmpty()) "x.com" else "$who · X", url, photos(o) + quoted?.let { photos(it) }.orEmpty())
    }.getOrNull()

    // ---------- pictures of the page ----------

    // "share/publication" — a card with the headline that Habr draws for social networks
    private val NOT_PHOTO = Regex("/share/publication/|\\.(svg|gif|ico)([?#]|$)|(^|[/_.-])(logo|icons?|avatars?|pixel|counter|sprite|emoji|badge|placeholder|blank|spacer|1x1)([/_.-]|\\d|$)", RegexOption.IGNORE_CASE)
    private const val ASIDE = "script, style, nav, footer, aside, form, [class*=comment], [id*=comment], [class*=related], [class*=recommend], [class*=read-also], [class*=subscribe], " +
        "[class*=author], [class*=avatar], [class*=logo], [class*=banner], [class*=advert], [class*=sidebar], [class*=promo], [class*=widget], [class*=share], [class*=social]"

    /** The largest picture of "a.jpg 320w, b.jpg 1280w" that is not over 2000 px. */
    fun fromSet(set: String): String? = set.trim().split(Regex(",\\s+|(?<=\\d[wx]),")).mapNotNull { x ->
        val p = x.trim().split(Regex("\\s+"))
        val n = p.getOrNull(1)?.let { s -> s.dropLast(1).toDoubleOrNull()?.let { if (s.endsWith("x")) it * 700 else it } } ?: 1.0
        p[0].trim(',').takeIf { it.isNotEmpty() && !it.startsWith("data:") }?.let { it to n }
    }.let { l -> l.filter { it.second <= 2000 }.maxByOrNull { it.second } ?: l.minByOrNull { it.second } }?.first

    /** One picture in different sizes has one key. */
    private fun key(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        return if (Regex("\\.(jpe?g|png|webp|avif)$", RegexOption.IGNORE_CASE).containsMatchIn(path)) path.substringAfter("://").replace(Regex("[-_/](\\d{2,4}x\\d{0,4}|w\\d{3,4}|scaled)(?=[-_./])"), "") else url
    }

    /** Pictures of the article (address, caption), the main one first; no logos, ads and pictures of other articles. */
    fun images(html: String, url: String): List<Pair<String, String>> {
        val d = Jsoup.parse(html, url)
        val base = d.select("base[href]").firstOrNull()?.absUrl("href")?.ifEmpty { null } ?: url
        val out = LinkedHashMap<String, Pair<String, String>>()
        fun put(src: String?, alt: String) {
            val s = src?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("data:") } ?: return
            val u = runCatching { URL(URL(base), s.replace(" ", "%20")).toString() }.getOrNull()?.takeIf { it.startsWith("http") } ?: return
            if (NOT_PHOTO.containsMatchIn("/" + u.substringAfter("://").substringAfter('/'))) return
            val k = key(u)
            val had = out[k]
            if (had == null) out[k] = u to alt.replace(Regex("\\s+"), " ").trim().take(200) else if (had.second.isEmpty() && alt.isNotBlank()) out[k] = had.first to alt.trim().take(200)
        }
        for (k in listOf("og:image", "og:image:url", "twitter:image", "twitter:image:src"))
            d.select("meta[property=$k], meta[name=$k]").forEach { put(it.attr("content"), d.select("meta[property=og:image:alt]").attr("content")) }
        fun own(e: Element) = e.children().filter { it.tagName() == "p" }.sumOf { it.text().length }
        fun words(e: Element) = e.select("p").sumOf { it.text().length }
        // a wrapper of the whole page may carry such a class as well
        d.select(ASIDE).forEach { if (it.tagName() in setOf("script", "style") || words(it) < 600 && it.tagName() !in setOf("body", "main", "article")) it.remove() }
        val best = d.select("[itemprop=articleBody], article, main, section, div, td").maxByOrNull { own(it) }?.takeIf { own(it) > 0 }
        val box = best?.let { b -> b.closest("article") ?: b.closest("main") ?: b.parent()?.takeIf { it.tagName() != "body" } ?: b } ?: return out.values.toList()
        for (i in box.select("img")) {
            if (i.attr("width").toIntOrNull()?.let { it in 1..199 } == true || i.attr("height").toIntOrNull()?.let { it in 1..119 } == true) continue
            val set = listOf(i.attr("srcset"), i.attr("data-srcset")) + (i.parent()?.takeIf { it.tagName() == "picture" }?.select("source")?.flatMap { listOf(it.attr("srcset"), it.attr("data-srcset")) } ?: emptyList())
            val src = set.filter { it.isNotBlank() }.firstNotNullOfOrNull { fromSet(it) }
                ?: listOf("data-src", "data-original", "data-lazy-src", "data-lazy", "data-url", "src").map { i.attr(it) }.firstOrNull { it.isNotBlank() && !it.startsWith("data:") }
            val alt = i.closest("figure")?.select("figcaption")?.text()?.ifBlank { null } ?: i.attr("alt").ifBlank { i.attr("title") }
            put(src, alt)
        }
        return out.values.toList()
    }

    // ---------- the request ----------

    /** How many letters and lines fit into [durMs]. */
    fun letters(durMs: Long, tail: String): Int = max(60, ((durMs - Remake.tailMs(tail, durMs) - 700) / 1000.0 * PACE).toInt())
    fun count(letters: Int): String = max(2, letters / 65).let { "от $it до ${max(it + 1, letters / 42)}" }

    /** Instead of the text of the article: Gemini opens the page by itself. */
    fun byLink(url: String): String = "Открой страницу по ссылке и прочитай статью целиком: $url"

    /** Added when Gemini reads the page itself; [plain] — the author gave no wishes. */
    fun linkRule(plain: Boolean): String = (if (plain) "\n\nПерескажи статью интересно: так, чтобы её хотелось дослушать до конца, живо и на конкретных фактах." else "") +
        "\n\nССЫЛКА: read — true, только если страница открылась и на ней есть сама статья. Не открылась, просит войти или проверить, что ты не робот, — read: false и пустой lines. По адресу и заголовку ничего не додумывай."

    /** The answer says that there was no article behind the link. */
    fun unread(answer: String): Boolean = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { it.has("read") && !it.optBoolean("read", true) } ?: false

    /** Said apart from the prompt, which the author may have changed: without the lower limit a short playful text came out twice as short. */
    fun lengthRule(durMs: Long, tail: String): String = letters(durMs, tail).let { n ->
        "\n\nДЛИНА: все text вместе — от ${n * 75 / 100} до ${n * 90 / 100} знаков (это примерно ${n * 85 / 650} слов). Посчитай перед ответом: лишнее обрежется, а слишком короткий текст оставит ролик пустым. Если фактов в статье не хватает, оставь короче."
    }

    /** [got] letters are far fewer than fit, and an article of [source] letters has more to tell. */
    fun poor(got: Int, durMs: Long, tail: String, source: Int): Boolean = letters(durMs, tail).let { got < it * 78 / 100 && source > it * 3 / 2 }

    fun more(before: String, durMs: Long, tail: String): String = letters(durMs, tail).let { n ->
        "\n\nПРОШЛЫЙ ВАРИАНТ ВЫШЕЛ КОРОТКИМ: ${before.length} знаков, а нужно ${n * 90 / 100}–$n. Напиши заново весь ответ: сохрани удачное и добавь факты из статьи, которых здесь ещё нет:\n$before"
    }

    fun prompt(template: String, a: RtArticle, durMs: Long, lang: String, wish: String, tail: String, ui: String): String {
        val n = letters(durMs, tail) * 85 / 100
        return template.replace("{dur}", (durMs / 1000).toString()).replace("{chars}", n.toString()).replace("{count}", count(n))
            .replace("{lang}", if (lang.isBlank()) ui.lowercase() else Remake.langRu(lang).lowercase()).replace("{ui}", ui.lowercase())
            .replace("{tail}", if (tail.isBlank()) "" else "После твоего текста прозвучит концовка автора: «${tail.trim()}». Подведи к ней, но не повторяй её.\n")
            .replace("{pics}", if (a.pics.isEmpty()) "картинок нет, pic всегда 0" else a.pics.withIndex().joinToString("\n") { (i, p) -> "${i + 1}. ${p.alt.ifBlank { "без подписи" }}" })
            // the words of others go in last: braces in them stay as they are
            .replace("{wish}", if (wish.isBlank()) "" else "ПОЖЕЛАНИЯ АВТОРА: ${wish.trim()}\nПорядок, акценты и тон рассказа из пожеланий важнее правила 2; длина, картинки и точность (правила 1, 3 и 5) остаются в силе.\n").replace("{source}", a.source.ifBlank { "—" }).replace("{title}", a.title.ifBlank { "—" }).replace("{text}", a.text)
    }

    val SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"title":{"type":"STRING"},"lang":{"type":"STRING"},"summary":{"type":"STRING"},"bad":{"type":"ARRAY","items":{"type":"INTEGER"}},
        "lines":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"text":{"type":"STRING"},"tr":{"type":"STRING"},"pic":{"type":"INTEGER"}},"required":["text","tr","pic"]}}},
        "required":["title","lang","summary","bad","lines"],"propertyOrdering":["title","lang","summary","bad","lines"]}""")

    // ---------- the answer ----------

    /** A picture for every line: the chosen one ([want], from 0, -1 — none), else one not shown yet, never one of [bad]. */
    fun share(want: List<Int>, pics: Int, bad: Set<Int>): List<Int> {
        val good = (0 until pics).filter { it !in bad }
        if (good.isEmpty()) return want.map { -1 }
        val used = want.filter { it in good }.toMutableSet()
        var last = -1
        return want.map { w ->
            val p = if (w in good) w else good.firstOrNull { it !in used } ?: good[(good.indexOf(last) + 1) % good.size]
            used += p
            last = p
            p
        }
    }

    /** The plan of the video in the [answer]: its lines one after another over [durMs], every one with its picture. */
    fun parse(answer: String, durMs: Long, tail: String, pics: Int): RPlan? {
        val o = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        fun objects(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        val room = durMs - Remake.tailMs(tail, durMs)
        val got = objects(o.optJSONArray("lines")).mapNotNull { l ->
            val text = Remake.oneScript(l.optString("text")).replace(Regex("\\s+"), " ").trim()
            if (text.none { it.isLetterOrDigit() }) null else RLine(0, 0, text, l.optString("tr").trim(), who = l.optString("who").trim(), say = VoiceCast.mark(l.optString("say")), pic = l.optInt("pic") - 1, emoji = emoji(l.optString("emoji")))
        }.toMutableList()
        // a text far longer than asked: the least needed lines are those before the last one
        while (got.size > 3 && Remake.speechMs(got.joinToString(" ") { it.text }) > room * 1.25) got.removeAt(got.size - 2)
        if (got.isEmpty()) return null
        val bad = o.optJSONArray("bad")?.let { a -> (0 until a.length()).map { a.optInt(it) - 1 } }.orEmpty().toSet()
        val shown = share(got.map { it.pic }, pics, bad)
        val at = Remake.layOut(got.map { it.text }, room).lines
        val lines = got.mapIndexed { k, l -> l.copy(fromMs = at[k].fromMs, toMs = at[k].toMs, pic = shown[k]) }
        return RPlan(o.optString("title").trim(), o.optString("lang").trim().lowercase().substringBefore('-'), o.optString("summary").trim(), false, o.optString("music").trim(), emptyList(), lines,
            o.optString("manner").trim(), VoiceCast.roles(o.optJSONArray("roles"), lines.map { it.who }), o.optString("plate").trim(), Endings.of(o))
    }

    /** One emoji of the answer; words and signs are not taken. */
    private fun emoji(s: String): String = s.trim().takeIf { x -> x.isNotEmpty() && x.length <= 12 && x.none { it.isLetterOrDigit() || it.isWhitespace() || it.code < 128 } }.orEmpty()

    const val EMOJI_RULE = "\n\nАНИМАЦИЯ: у каждой реплики emoji — один эмодзи по её смыслу, он выпрыгнет на экран. Если новость о смерти, беде или болезни, оставь emoji пустым. " +
        "Числа в text пиши цифрами («40%», «25 000 долларов»): они появятся крупно."

    /** [SCHEMA] with the emoji of the lines and the mood of the music. */
    fun schema(emoji: Boolean, music: Boolean, link: Boolean = false, plate: Boolean = false): JSONObject = SCHEMA.apply {
        val p = getJSONObject("properties")
        if (plate) {
            p.put("plate", JSONObject().put("type", "STRING").put("enum", JSONArray(HeadStyles.KINDS)))
            getJSONArray("propertyOrdering").put("plate")
        }
        if (link) {
            p.put("read", JSONObject().put("type", "BOOLEAN"))
            getJSONArray("required").put("read")
            put("propertyOrdering", JSONArray(listOf("read") + getJSONArray("propertyOrdering").let { a -> (0 until a.length()).map { a.getString(it) } }))
        }
        if (emoji) p.getJSONObject("lines").getJSONObject("items").getJSONObject("properties").put("emoji", JSONObject("""{"type":"STRING"}"""))
        if (music) {
            p.put("music", JSONObject().put("type", "STRING").put("enum", JSONArray(RetellTunes.GROUPS.map { it.id })))
            getJSONArray("propertyOrdering").put("music")
        }
    }

    // ---------- the pictures on the timeline ----------

    /** Pictures change where lines really begin; a line without its own keeps the one before. */
    fun slides(lines: List<RLine>, endMs: Long): List<RtSlide> {
        val out = ArrayList<RtSlide>()
        val seen = HashMap<Int, Int>()
        for (l in lines.sortedBy { it.startMs }) {
            val at = if (out.isEmpty()) 0L else l.startMs
            val prev = out.lastOrNull()
            if (l.pic < 0 && prev != null || at >= endMs || prev != null && at - prev.fromMs < StudioEdit.MIN_MS) continue
            if (prev != null) out[out.lastIndex] = prev.copy(toMs = at)
            out += RtSlide(at, endMs, l.pic, seen[l.pic] ?: 0)
            seen[l.pic] = (seen[l.pic] ?: 0) + 1
        }
        return out
    }

    fun picFile(n: Int) = "retell_$n.jpg"
    fun backFile(n: Int) = "retell_back_$n.jpg"

    /** The headline and the name of the site at the top. */
    fun heads(plan: RPlan, a: RtArticle, head: Boolean, style: String, src: Boolean, endMs: Long, mood: String, lively: Boolean): List<EBlock> {
        val st = if (style == HeadStyles.AUTO) HeadStyles.pick(plan.plate, mood, plan.title) else TextStyles.of(style)
        val come = if (lively) "drop" else "none"
        val shown = head && plan.title.isNotBlank()
        // letters the font does not have come from one that does
        val font = if (st == null) "" else Remake.fontFor(plan.title, st.id)
        return listOfNotNull(
            if (!shown) null else EBlock("", "text", 0, endMs, 0.5f, 0.115f, if (st?.plate == "band") 1f else 0.92f, if (st?.plate == "band") 0.23f else 0.25f,
                animIn = if (st == null || !lively) come else st.anim, animOut = "none", look = st?.look ?: "plate", text = plan.title, over = if (font.isEmpty()) null else BlockLook(font = font)),
            if (!src || a.source.isBlank()) null else EBlock("", "text", 0, endMs, 0.5f, if (shown) 0.21f else 0.07f, 0.6f, 0.08f, animIn = come, animOut = "none", look = "shadow", text = a.source))
    }

    /** Is [b] the headline or the source? The numbers said by the voice are the accent texts. */
    fun isHead(b: EBlock): Boolean = b.ask == MARK && b.kind == "text" && b.look != "accent"

    /** [p] with another headline and nothing else changed. */
    fun rehead(p: EProject, heads: List<EBlock>): EProject {
        val at = p.blocks.indexOfFirst { isHead(it) }.let { k -> if (k >= 0) k else p.blocks.indexOfLast { it.ask == MARK } + 1 }
        val rest = p.blocks.filterNot { isHead(it) }
        val mine = ArrayList<EBlock>()
        heads.forEach { mine += it.copy(id = StudioEdit.nextId(p.blocks + mine), ask = MARK) }
        return p.copy(blocks = rest.take(at) + mine + rest.drop(at))
    }

    /** Project [p] with the pictures under everything and the headline over them; what this section put there before is replaced. */
    fun dress(p: EProject, plan: RPlan, a: RtArticle, head: Boolean, endMs: Long, lively: Boolean = false, low: Boolean = true,
              style: String = HeadStyles.PLAIN, src: Boolean = head, mood: String = ""): EProject {
        val fr = p.h.toFloat() / p.w
        val rest = p.blocks.filter { it.ask != MARK }
        val mine = ArrayList<EBlock>()
        fun add(b: EBlock) { mine += b.copy(id = StudioEdit.nextId(rest + mine), ask = MARK) }
        val s = slides(plan.lines, endMs)
        if (lively) RetellMotion.pictures(s, a, fr).forEach { add(it) } else s.forEachIndexed { k, x ->
            val pic = a.pics.getOrNull(x.pic) ?: return@forEachIndexed
            // the old picture stays under the new one while that is coming in
            val len = (if (k < s.lastIndex) x.toMs + FADE_MS else x.toMs) - x.fromMs
            val anim = if (k == 0) "none" else "fade"
            fun block(file: String, ratio: Float, y: Float, from: EKey, to: EKey) = EBlock("", "image", x.fromMs, len, x = from.x, y = y, w = from.w, ratio = ratio, animIn = anim, animOut = "none",
                look = "plain", file = file, keys = listOf(from, to.copy(atMs = len)))
            val shape = pic.h.toFloat() / max(1, pic.w)
            val even = k % 2 == 0
            if (shape >= 1.3f) {
                // a tall picture fills the frame
                val (w0, w1) = if (even) 1f to 1.1f else 1.1f to 1f
                add(block(picFile(x.pic), fr, 0.5f, EKey(0, 0.5f, 0.5f, w0, 0f, 1f), EKey(0, 0.5f, 0.5f, w1, 0f, 1f)))
                return@forEachIndexed
            }
            add(block(backFile(x.pic), fr, 0.5f, EKey(0, 0.5f, 0.5f, 1f, 0f, 1f), EKey(0, 0.5f, 0.5f, 1.06f, 0f, 1f)))
            val ratio = max(shape, 0.7f)
            if (x.again % 2 == 0) {
                val (w0, w1) = if (even) 1f to 1.1f else 1.1f to 1f
                add(block(picFile(x.pic), ratio, PIC_Y, EKey(0, 0.5f, PIC_Y, w0, 0f, 1f), EKey(0, 0.5f, PIC_Y, w1, 0f, 1f)))
            } else {
                // shown before: closer, the look moves along it
                val (x0, x1) = if (even) 0.7f to 0.3f else 0.3f to 0.7f
                add(block(picFile(x.pic), ratio, PIC_Y, EKey(0, x0, PIC_Y, 1.45f, 0f, 1f), EKey(0, x1, PIC_Y, 1.45f, 0f, 1f)))
            }
        }
        val pics = mine.size
        if (lively) {
            RetellMotion.accents(plan.lines, endMs, low).forEach { add(it) }
            add(RetellMotion.bar(endMs))
        }
        heads(plan, a, head, style, src, endMs, mood, lively).forEach { add(it) }
        return p.copy(blocks = mine.take(pics) + rest + mine.drop(pics))
    }
    private const val PIC_Y = 0.45f

    // ---------- storage ----------

    fun json(a: RtArticle): String = JSONObject().put("title", a.title).put("text", a.text).put("source", a.source).put("url", a.url)
        .put("pics", JSONArray().apply { a.pics.forEach { put(JSONObject().put("file", it.file).put("alt", it.alt).put("w", it.w).put("h", it.h)) } }).toString()

    fun from(s: String): RtArticle? = runCatching {
        val o = JSONObject(s)
        val p = o.optJSONArray("pics") ?: JSONArray()
        RtArticle(o.optString("title"), o.getString("text"), o.optString("source"), o.optString("url"),
            (0 until p.length()).map { p.getJSONObject(it) }.map { RtPic(it.optString("file"), it.optString("alt"), it.optInt("w"), it.optInt("h")) })
    }.getOrNull()
}
