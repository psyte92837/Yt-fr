/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject

/** One place to look for videos: a podcast, a channel, a playlist or a single video. */
data class TSource(
    val name: String, val url: String = "", val topic: String = "", val lang: String = "", val guests: Boolean = false, val note: String = ""
)

/** What a file of sources holds. */
data class TPack(val title: String, val note: String, val items: List<TSource>)

/**
 * The exchange of source lists (protocol lumen.sources v1): an ordinary HTML page people can read, with the same list as
 * JSON in `<script type="application/json" id="lumen-sources">`. Pages made before the protocol are read too: a list in
 * a script, links to YouTube, or plain lines. Nothing of a page is ever run or shown as HTML. Pure logic.
 */
object TransFile {
    const val PROTOCOL = "lumen.sources v1"
    const val MAX_ITEMS = 2000
    const val MAX_CHARS = 8_000_000
    private const val BLOCK = "lumen-sources"

    fun parse(raw: String): TPack? {
        val s = raw.trim().removePrefix("\uFEFF").trim()
        if (s.isEmpty() || s.length > MAX_CHARS) return null
        val own = Regex("""<script[^>]*\bid\s*=\s*["']?$BLOCK["']?[^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(s)
        if (own != null) fromJson(own.groupValues[1])?.let { return it }
        val html = Regex("""<(html|body|script|li|a|div|p)\b""", RegexOption.IGNORE_CASE).containsMatchIn(s)
        if (!html) return fromJson(unfence(s)) ?: fromLines(s)
        val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(s)?.groupValues?.get(1)?.let { line(plain(it)) }.orEmpty()
        val note = Regex("""<(\w+)[^>]*\bclass\s*=\s*["']?note\b[^>]*>(.*?)</\1>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(s)?.groupValues?.get(2)?.let { line(plain(it), 1000) }.orEmpty()
        val items = fromScript(s).ifEmpty { fromLinks(s) }
        return if (items.isEmpty()) null else TPack(title, note, items)
    }

    private fun unfence(s: String) = Regex("""^```\w*\s*(.*?)\s*```$""", RegexOption.DOT_MATCHES_ALL).find(s)?.groupValues?.get(1) ?: s

    private fun fromJson(s: String): TPack? = runCatching {
        val t = s.trim()
        if (t.startsWith("[")) return@runCatching clean(objects(JSONArray(t)).mapNotNull { source(it) }).takeIf { it.isNotEmpty() }?.let { TPack("", "", it) }
        if (!t.startsWith("{")) return@runCatching null
        val o = JSONObject(t)
        val items = clean(objects(o.optJSONArray("items")).mapNotNull { source(it) })
        if (items.isEmpty()) null else TPack(line(o.optString("title")), line(o.optString("note"), 1000), items)
    }.getOrNull()

    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    private fun first(o: JSONObject, vararg keys: String): String = keys.firstNotNullOfOrNull { k -> (o.opt(k) as? String)?.takeIf { it.isNotBlank() } }.orEmpty()

    private fun source(o: JSONObject, labels: Map<String, String> = emptyMap()): TSource? {
        val name = line(first(o, "name", "title", "n"))
        val url = link(first(o, "url", "link", "href", "u"))
        if (name.isEmpty() && url.isEmpty()) return null
        val topic = first(o, "topic", "category", "t")
        val guests = (o.opt("guests") ?: o.opt("c")).let { it == true || it is Number && it.toInt() == 1 }
        return TSource(name.ifEmpty { url }, url, line(labels[topic] ?: topic, 60), lang(first(o, "lang", "language", "l")), guests, line(first(o, "note"), 300))
    }

    /** The longest list of named things in the scripts of a page; short marks of its topics are replaced by their labels. */
    private fun fromScript(s: String): List<TSource> {
        val labels = HashMap<String, String>()
        Regex("""["']?([A-Za-z_]\w*)["']?\s*:\s*'([^'\n]{2,60})'""").findAll(s).forEach { labels.putIfAbsent(it.groupValues[1], it.groupValues[2]) }
        var best = emptyList<TSource>()
        var at = Regex("""\[\s*\{""").find(s)
        while (at != null) {
            val end = close(s, at.range.first)
            if (end > 0) {
                val list = runCatching { objects(JSONArray(s.substring(at.range.first, end + 1))).mapNotNull { source(it, labels) } }.getOrDefault(emptyList())
                if (list.size > best.size) best = list
            }
            at = Regex("""\[\s*\{""").find(s, maxOf(end, at.range.last) + 1)
        }
        return clean(best)
    }

    /** Index of the bracket that closes the one at [from], strings skipped; −1 when there is none. */
    private fun close(s: String, from: Int): Int {
        var depth = 0
        var quote = ' '
        var i = from
        while (i < s.length) {
            val c = s[i]
            if (quote != ' ') {
                if (c == '\\') i++ else if (c == quote) quote = ' '
            } else when (c) {
                '"', '\'' -> quote = c
                '[' -> depth++
                ']' -> if (--depth == 0) return i
            }
            i++
        }
        return -1
    }

    private fun fromLinks(s: String): List<TSource> = clean(
        Regex("""<a\b[^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(s).mapNotNull { m ->
            link(plain(m.groupValues[1])).takeIf { it.isNotEmpty() }?.let { TSource(line(plain(m.groupValues[2])).ifEmpty { it }, it) }
        }.toList())

    private fun fromLines(s: String): TPack? = clean(s.lines().mapNotNull { l ->
        val url = link(l)
        val name = line(l.replace(Regex("""https?://\S+"""), " ").trim().trimStart('-', '*', '•', '·', ' ').replace(Regex("""^\d{1,3}[.)]\s+"""), "").trim(' ', '-', '—', '–', ':', '|'))
        if (name.length !in 2..120 && url.isEmpty()) null else TSource(name.ifEmpty { url }, url)
    }).takeIf { it.isNotEmpty() }?.let { TPack("", "", it) }

    private fun clean(l: List<TSource>): List<TSource> = l.distinctBy { it.url.ifEmpty { it.name.lowercase() } }.take(MAX_ITEMS)

    private fun link(s: String): String = YtLink.classify(s).let { if (it.type == "unknown") "" else it.url }

    private fun line(s: String, max: Int = 200) = s.replace(Regex("""\s+"""), " ").trim().take(max)

    private fun lang(s: String): String = s.trim().lowercase().takeIf { Regex("""[a-z]{2,3}(-[a-z]{2,4})?""").matches(it) }.orEmpty()

    /** Text of an HTML fragment: line breaks kept, tags dropped, entities read. */
    fun plain(s: String): String = Regex("""&(#x?[0-9a-fA-F]+|\w+);""").replace(
        s.replace(Regex("""<br\s*/?>|</p>|</div>|</li>""", RegexOption.IGNORE_CASE), "\n").replace(Regex("""<[^>]*>"""), "")) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x", true) -> e.drop(2).toIntOrNull(16)?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) } ?: m.value
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) } ?: m.value
            else -> when (e) { "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "; else -> m.value }
        }
    }

    // ---------- writing ----------

    fun json(p: TPack): String = JSONObject().put("protocol", PROTOCOL).put("title", p.title).put("note", p.note).put("items", JSONArray().apply {
        p.items.forEach { i ->
            put(JSONObject().put("name", i.name).put("url", i.url).put("topic", i.topic).put("lang", i.lang).put("guests", i.guests).put("note", i.note))
        }
    }).toString(1)

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** A page with the list for people and for Lumen; [parse] reads it back without losses. */
    fun html(p: TPack): String = buildString {
        append("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n<title>").append(esc(p.title)).append("</title>\n")
        append("<style>:root{color-scheme:light dark}body{font:16px/1.5 system-ui,sans-serif;max-width:640px;margin:0 auto;padding:16px}li{margin:10px 0}small{opacity:.7}</style>\n</head><body>\n")
        append("<h1>").append(esc(p.title)).append("</h1>\n")
        if (p.note.isNotBlank()) append("<p class=\"note\">").append(esc(p.note)).append("</p>\n")
        append("<ol>\n")
        for (i in p.items) {
            append("<li>").append(if (i.url.isEmpty()) esc(i.name) else "<a href=\"${esc(i.url)}\">${esc(i.name)}</a>")
            listOf(i.topic, i.lang, i.note).filter { it.isNotBlank() }.joinToString(" · ").takeIf { it.isNotEmpty() }?.let { append("<br><small>").append(esc(it)).append("</small>") }
            append("</li>\n")
        }
        append("</ol>\n<script type=\"application/json\" id=\"").append(BLOCK).append("\">\n").append(json(p).replace("</", "<\\/").replace("<!--", "<\\u0021--")).append("\n</script>\n</body></html>\n")
    }

    /** What to send to any AI to get such a file; [request] — what to look for. */
    fun prompt(request: String): String = t(
        "Составь список источников видео на YouTube и верни его одним HTML-файлом формата $PROTOCOL. Файл откроет человек и загрузит приложение Lumen.",
        "Make a list of YouTube video sources and return it as one HTML file in the $PROTOCOL format. A person opens the file and the Lumen app loads it.") + "\n\n" +
        t("ЧТО НАЙТИ: ", "WHAT TO FIND: ") + request.ifBlank { t("[опишите темы, языки, сколько источников, что исключить]", "[describe topics, languages, how many sources, what to exclude]") } + "\n\n" +
        t("ПРАВИЛА\n" +
            "1. Источник — канал, плейлист или отдельное видео YouTube. Бери только те, которые проверил поиском.\n" +
            "2. url — точная ссылка вида https://www.youtube.com/@имя, /channel/…, /playlist?list=… или /watch?v=…. Не уверен в ссылке — оставь пустую строку, Lumen найдёт канал по названию. Ссылки не выдумывай.\n" +
            "3. Предпочитай каналы, где автор пишет в описании видео таймкоды тем: по ним Lumen ищет и режет видео.\n" +
            "4. name — точное название на YouTube, без пояснений. topic — короткая тема на русском. lang — код языка речи: en, es, de… guests — true, только если в источнике подтверждены беседы с гостями. note — важное об источнике или пустая строка.\n" +
            "5. Без повторов. В общем note напиши, что известно о разрешении на перевод и публикацию.\n" +
            "6. Блок <script> с id=\"$BLOCK\" обязателен, внутри — строгий JSON: двойные кавычки, без комментариев и лишних запятых, вместо </ пиши <\\/. Список на странице и в JSON одинаковый. Другие скрипты и внешние файлы не нужны.\n" +
            "7. Верни весь файл целиком, без сокращений вроде «и так далее».",
            "RULES\n" +
                "1. A source is a YouTube channel, a playlist or a single video. Take only those you checked by search.\n" +
                "2. url is the exact link like https://www.youtube.com/@name, /channel/…, /playlist?list=… or /watch?v=…. Not sure of a link — leave an empty string, Lumen finds the channel by its name. Do not invent links.\n" +
                "3. Prefer channels whose authors write timecodes of the topics in the descriptions: Lumen searches and cuts by them.\n" +
                "4. name is the exact name on YouTube, without comments. topic is a short topic. lang is the code of the spoken language: en, es, de… guests is true only when the source is confirmed to have talks with guests. note is something important about the source or an empty string.\n" +
                "5. No repeats. In the common note say what is known about the permission to translate and publish.\n" +
                "6. The <script> block with id=\"$BLOCK\" is required, inside is strict JSON: double quotes, no comments or trailing commas, <\\/ instead of </. The list on the page and in the JSON is the same. No other scripts or external files.\n" +
                "7. Return the whole file, without shortcuts like \"and so on\".") + "\n\n" +
        t("ОБРАЗЕЦ ФАЙЛА", "SAMPLE FILE") + "\n" + html(TPack(t("Название списка", "Name of the list"), t("Что известно о разрешении на перевод", "What is known about the permission to translate"), listOf(
            TSource(t("Название канала", "Name of a channel"), "https://www.youtube.com/@name", t("Психология", "Psychology"), "en", true, ""),
            TSource(t("Канал без точной ссылки", "A channel without an exact link"), "", "IT", "es", false, t("ссылку не удалось проверить", "the link could not be checked")))))
}

/** A topic of a video as its author marked it in the description. */
data class TTopic(val fromMs: Long, val toMs: Long, val title: String)

/** Reads the timecodes of a description. Pure logic. */
object Timecodes {
    private val STAMP = Regex("""(?<![\d:.])(?:(\d{1,2}):)?(\d{1,3}):([0-5]\d)(?![\d:])""")
    private const val EDGE = " \t-–—−:|•·●▪►▶➤→*~_.,;()[]{}<>«»\"'"

    private fun ms(m: MatchResult): Long? {
        val h = m.groupValues[1].toIntOrNull()
        val min = m.groupValues[2].toInt()
        if (h != null && min > 59) return null
        return ((h ?: 0) * 3600L + min * 60 + m.groupValues[3].toInt()) * 1000
    }

    /** [description] — HTML or text; [durMs] — length of the video (0 = unknown). Empty when there are fewer than two topics. */
    fun parse(description: String, durMs: Long): List<TTopic> {
        val found = ArrayList<Pair<Long, String>>()
        var waiting: Long? = null
        for (raw in TransFile.plain(description).lines()) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            val at = STAMP.findAll(l).filter { ms(it) != null }.toList()
            if (at.isEmpty()) {
                // "0:00" alone, its title on the next line
                waiting?.let { w -> title(l)?.let { found += w to it } }
                waiting = null
                continue
            }
            waiting = null
            val lead = l.take(at[0].range.first)
            when {
                // "0:00 One 1:20 Two 5:30 Three" in one line
                at.size >= 3 && !letters(lead) -> at.forEachIndexed { i, m ->
                    title(l.substring(m.range.last + 1, at.getOrNull(i + 1)?.range?.first ?: l.length))?.let { found += ms(m)!! to it }
                }
                !letters(lead) -> {
                    var rest = l.substring(at[0].range.last + 1)
                    // "0:00 - 2:15 Title": the end is known from the next topic anyway
                    at.getOrNull(1)?.let { b -> if (l.substring(at[0].range.last + 1, b.range.first).none { it.isLetterOrDigit() }) rest = l.substring(b.range.last + 1) }
                    val name = title(rest)
                    if (name == null) waiting = ms(at[0]) else found += ms(at[0])!! to name
                }
                // "Title 12:30"
                !letters(l.substring(at.last().range.last + 1)) && at.size <= 2 -> title(lead)?.let { found += ms(at[0])!! to it }
            }
        }
        val fit = rising(found.filter { durMs <= 0 || it.first < durMs })
        if (fit.size < 2) return emptyList()
        return fit.mapIndexed { i, (from, name) ->
            val to = fit.getOrNull(i + 1)?.first ?: if (durMs > from) durMs else from + 60_000
            TTopic(from, to, name)
        }
    }

    private fun letters(s: String) = s.any { it.isLetter() }

    private fun title(s: String): String? = s.replace(Regex("""https?://\S+"""), " ").replace(Regex("""\s+"""), " ").trim { it in EDGE }.take(200).takeIf { letters(it) || it.any { c -> c.isDigit() } && it.length > 1 }

    /** The longest run of topics that go forward in time: prices, clock times and links to other videos fall out. */
    private fun rising(l: List<Pair<Long, String>>): List<Pair<Long, String>> {
        val s = l.take(600)
        if (s.isEmpty()) return s
        val len = IntArray(s.size) { 1 }
        val prev = IntArray(s.size) { -1 }
        for (i in s.indices) for (j in 0 until i) if (s[j].first < s[i].first && len[j] + 1 > len[i]) { len[i] = len[j] + 1; prev[i] = j }
        var i = len.indices.maxByOrNull { len[it] }!!
        val out = ArrayList<Pair<Long, String>>()
        while (i >= 0) { out += s[i]; i = prev[i] }
        return out.reversed()
    }

    /** Every word of [query] as a beginning of a word; "" when there is nothing to search. Lower case keeps OR / NOT plain words. */
    fun ftsQuery(query: String): String = words(query).joinToString(" ") { "$it*" }

    fun words(query: String): List<String> = query.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }.take(12)
}

/** How well a found channel fits the name it was looked for by. Pure logic. */
object NameMatch {
    private val COMMON = setOf("podcast", "podcasts", "the", "show", "official", "channel", "подкаст", "канал", "with", "el", "der", "die", "das")

    fun words(s: String): Set<String> {
        val all = Timecodes.words(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), ""))
        return all.filter { it !in COMMON }.ifEmpty { all }.toSet()
    }

    /** 0..1; from [SURE] on the channel is taken without a question. */
    fun score(asked: String, found: String): Double {
        val a = words(asked)
        val b = words(found)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a.joinToString("") == b.joinToString("")) return 1.0
        return 2.0 * a.intersect(b).size / (a.size + b.size)
    }

    const val SURE = 0.8

    /** A channel that may be the one: [votes] — how many videos found by the same name are its own, [views] — of those videos. */
    class Cand(val url: String, val name: String, val subs: Long, val votes: Int, val views: Long)

    /**
     * The best of [l] and whether it needs no check. The name alone is not enough: copies and namesakes are common, and a
     * podcast is often on the channel of its host, so the channel whose videos come up by this name weighs more.
     */
    fun pick(asked: String, l: List<Cand>): Pair<Cand, Boolean>? {
        val a = words(asked)
        val whole = a.joinToString("")
        val votes = l.sumOf { it.votes }.coerceAtLeast(1)
        fun fit(c: Cand): Double = score(asked, c.name).let { if (words(c.name).containsAll(a) || whole.length >= 8 && whole in words(c.name).joinToString("")) maxOf(it, SURE) else it }
        fun rank(c: Cand): Double = fit(c) + 1.2 * c.votes / votes + 0.06 * kotlin.math.log10(1.0 + maxOf(c.subs, 0L) + c.views / 10)
        val best = l.filter { fit(it) >= 0.3 || it.votes >= 3 && it.votes * 3 >= votes }.maxByOrNull { rank(it) } ?: return null
        return best to (fit(best) >= SURE && best.votes >= 2 && l.none { it !== best && it.votes > best.votes })
    }
}

/** A line of the subtitles. */
data class TSub(val fromMs: Long, val toMs: Long, val text: String)

object TransSubs {
    /** The file of Yandex: {"subtitles":[{"text","startMs","durationMs"}]}. */
    fun fromYandex(s: String): List<TSub> = runCatching {
        val a = JSONObject(s).optJSONArray("subtitles") ?: return emptyList()
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val text = o.optString("text").replace(Regex("""\s+"""), " ").trim()
            val from = o.optDouble("startMs", -1.0).toLong()
            val len = o.optDouble("durationMs", 0.0).toLong()
            if (text.isEmpty() || from < 0 || len <= 0) null else TSub(from, from + len, text)
        }.sortedBy { it.fromMs }
    }.getOrDefault(emptyList())

    /** What is said in [fromMs]..[toMs], counted from [fromMs] and moved by [shiftMs]. */
    fun cut(l: List<TSub>, fromMs: Long, toMs: Long, shiftMs: Long = 0): List<TSub> = l.filter { it.toMs > fromMs && it.fromMs < toMs }
        .map { TSub(maxOf(it.fromMs, fromMs) - fromMs + shiftMs, minOf(it.toMs, toMs) - fromMs + shiftMs, it.text) }.filter { it.toMs - it.fromMs >= 100 }

    fun words(l: List<TSub>): List<SWord> = l.flatMap { s ->
        val w = Studio.tokens(s.text)
        if (w.isEmpty()) emptyList() else Studio.spread(w, w.map { Studio.spokenWeight(it) }, listOf(Span(s.fromMs, maxOf(s.fromMs + 300, s.toMs))))
    }

    fun json(l: List<TSub>): String = JSONArray().apply { l.forEach { put(JSONArray().put(it.fromMs).put(it.toMs).put(it.text)) } }.toString()

    fun from(s: String): List<TSub> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { TSub(it.getLong(0), it.getLong(1), it.getString(2)) } }
    }.getOrDefault(emptyList())

    private fun stamp(ms: Long) = "%02d:%02d:%02d,%03d".format(java.util.Locale.US, ms / 3600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

    fun srt(l: List<TSub>): String = l.mapIndexed { i, s -> "${i + 1}\n${stamp(s.fromMs)} --> ${stamp(s.toMs)}\n${s.text}\n" }.joinToString("\n")

    /** Cuts line [i] in two at the word nearest to its middle, the time by the length of the halves. */
    fun split(l: List<TSub>, i: Int): List<TSub> {
        val s = l.getOrNull(i) ?: return l
        val w = s.text.split(' ')
        if (w.size < 2) return l
        var n = 1
        while (n < w.size - 1 && w.take(n).sumOf { it.length + 1 } < s.text.length / 2) n++
        val a = w.take(n).joinToString(" ")
        val mid = s.fromMs + (s.toMs - s.fromMs) * a.length / s.text.length.coerceAtLeast(1)
        return l.take(i) + TSub(s.fromMs, mid, a) + TSub(mid, s.toMs, w.drop(n).joinToString(" ")) + l.drop(i + 1)
    }

    fun merge(l: List<TSub>, i: Int): List<TSub> {
        val a = l.getOrNull(i) ?: return l
        val b = l.getOrNull(i + 1) ?: return l
        return l.take(i) + TSub(a.fromMs, maxOf(a.toMs, b.toMs), a.text + " " + b.text) + l.drop(i + 2)
    }

    /** Moves every line by [byMs]; what leaves the start of the video is dropped. */
    fun shift(l: List<TSub>, byMs: Long): List<TSub> = l.map { it.copy(fromMs = maxOf(0, it.fromMs + byMs), toMs = it.toMs + byMs) }.filter { it.toMs > it.fromMs }
}

/** A saved look of subtitles: style of the Studio, the height on the frame and the size of the text (1 — as in the style). */
data class TLook(val name: String, val style: String, val y: Float, val size: Float = 1f) {
    fun clean() = copy(name = name.trim().take(40), style = style.takeIf { TextStyles.of(it) != null } ?: "pod_clean", y = if (y.isNaN()) 0.85f else y.coerceIn(0.1f, 0.92f),
        size = if (size.isNaN()) 1f else size.coerceIn(0.5f, 1.8f))
}

object TransLooks {
    fun builtIn(): List<TLook> = listOf(
        TLook(t("Подкаст", "Podcast"), "pod_clean", 0.85f), TLook(t("На плашке", "On a plate"), "pod_glass", 0.85f), TLook(t("Кино", "Film"), "cine_subs", 0.9f),
        TLook(t("Документальное", "Documentary"), "cine_doc", 0.88f), TLook(t("Новости", "News"), "news_white", 0.86f), TLook("Shorts", "viral_yellow", 0.7f)
    )

    fun json(l: List<TLook>): String = JSONArray().apply { l.forEach { put(JSONObject().put("name", it.name).put("style", it.style).put("y", it.y.toDouble()).put("size", it.size.toDouble())) } }.toString()

    fun from(s: String): List<TLook> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { TLook(it.optString("name"), it.optString("style"), it.optDouble("y", 0.85).toFloat(), it.optDouble("size", 1.0).toFloat()).clean() } }.filter { it.name.isNotEmpty() }
    }.getOrDefault(emptyList())
}

/**
 * Everything the quick editor changes in a finished translation. Files are always made from the clean picture and the
 * separate sounds of the translation [base], so an edit of an edit loses nothing.
 */
data class TEdit(
    val base: Long = 0,
    /** Loudness of the original and of the translation, %. */
    val under: Int = 20, val gain: Int = 150,
    /** The original comes back in the pauses of the voice. */
    val duck: Boolean = true,
    val subs: Boolean = false, val look: TLook = TLook("", "pod_clean", 0.85f), val areas: List<RArea> = emptyList()
) {
    fun clean(durMs: Long) = copy(under = under.coerceIn(0, MAX_UNDER), gain = gain.coerceIn(0, MAX_GAIN), look = look.clean(),
        areas = areas.filter { durMs <= 0 || it.fromMs < durMs }.take(MAX_AREAS).map { if (durMs > 0) BlurAreas.clean(it, durMs) else it })

    fun sameSound(o: TEdit) = under == o.under && gain == o.gain && (duck == o.duck || under == 100)

    companion object {
        const val MAX_UNDER = 150
        const val MAX_GAIN = 300
        const val MAX_AREAS = 12

        /** What a file made by the translation itself has in it. */
        fun of(id: Long, o: Dub.Opt) = TEdit(id, if (o.sound == Dub.SOUND_OVER) o.under else 0, o.gain, o.duck, o.burn, TLook("", o.style, o.subY).clean())

        fun from(s: String): TEdit? = runCatching {
            val o = JSONObject(s)
            TEdit(o.getLong("base"), o.getInt("under"), o.getInt("gain"), o.optBoolean("duck", true), o.optBoolean("subs"),
                TLook("", o.optString("style"), o.optDouble("y", 0.85).toFloat(), o.optDouble("size", 1.0).toFloat()).clean(), BlurAreas.from(o.optJSONArray("areas")?.toString()))
        }.getOrNull()
    }

    fun json(): JSONObject = JSONObject().put("base", base).put("under", under).put("gain", gain).put("duck", duck).put("subs", subs)
        .put("style", look.style).put("y", look.y.toDouble()).put("size", look.size.toDouble()).put("areas", JSONArray(BlurAreas.json(areas)))
}

/** A named set of everything in [TEdit], put on any finished video. */
data class TTemplate(val name: String, val edit: TEdit)

object TransTemplates {
    /** "To the end of the video", whatever its length. */
    const val END = Long.MAX_VALUE / 4

    private fun area(l: Float, t: Float, r: Float, b: Float, k: Float = 0.8f) = RArea(l, t, r, b, 0, END, k)

    /** Ready places to blur: name and area. */
    fun places(): List<Pair<String, RArea>> = listOf(
        t("Старые субтитры", "Old subtitles") to area(0.04f, 0.76f, 0.96f, 0.95f),
        t("Логотип слева вверху", "Logo at the top left") to area(0.02f, 0.03f, 0.22f, 0.16f), t("Справа вверху", "Top right") to area(0.78f, 0.03f, 0.98f, 0.16f),
        t("Слева внизу", "Bottom left") to area(0.02f, 0.84f, 0.22f, 0.97f), t("Справа внизу", "Bottom right") to area(0.78f, 0.84f, 0.98f, 0.97f)
    )

    fun builtIn(): List<TTemplate> = listOf(
        TTemplate(t("Закадровый перевод", "Voice-over"), TEdit(under = 20, gain = 150)),
        TTemplate(t("Подкаст с субтитрами", "Podcast with subtitles"), TEdit(under = 15, gain = 150, subs = true)),
        TTemplate(t("Кино", "Film"), TEdit(under = 40, gain = 130, subs = true, look = TLook("", "cine_subs", 0.9f))),
        TTemplate("Shorts", TEdit(under = 10, gain = 160, subs = true, look = TLook("", "viral_yellow", 0.7f))),
        TTemplate(t("Закрыть старые субтитры новыми", "Cover the old subtitles with new ones"), TEdit(subs = true, look = TLook("", "pod_clean", 0.855f), areas = listOf(places()[0].second))),
        TTemplate(t("Только голос перевода", "The translation voice only"), TEdit(under = 0, gain = 150, duck = false)),
        TTemplate(t("Оригинал с субтитрами", "The original with subtitles"), TEdit(under = 100, gain = 0, duck = false, subs = true))
    )

    /** [e] as a template: areas up to the end of a [durMs] long video go to the end of any other. */
    fun make(name: String, e: TEdit, durMs: Long) = TTemplate(name.trim().take(40), e.copy(base = 0, areas = e.areas.map { if (it.toMs >= durMs - 200) it.copy(toMs = END) else it }))

    fun put(x: TTemplate, now: TEdit, durMs: Long): TEdit = x.edit.copy(base = now.base).clean(durMs)

    fun json(l: List<TTemplate>): String = JSONArray().apply { l.forEach { put(it.edit.json().put("name", it.name)) } }.toString()

    fun from(s: String): List<TTemplate> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o -> TEdit.from(o.toString())?.let { TTemplate(o.optString("name"), it.clean(0)) } } }.filter { it.name.isNotEmpty() }
    }.getOrDefault(emptyList())
}

/** Where [fromMs]..[toMs] of a YouTube video lies in a finished file: from [atMs] on. */
data class TSpan(val fromMs: Long, val toMs: Long, val atMs: Long)

object TransSpans {
    fun json(l: List<TSpan>): String = JSONArray().apply { l.forEach { put(JSONArray().put(it.fromMs).put(it.toMs).put(it.atMs)) } }.toString()

    fun from(s: String): List<TSpan> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { TSpan(it.getLong(0), it.getLong(1), it.getLong(2)) } }
    }.getOrDefault(emptyList())

    /** Subtitles of the whole video laid over the finished file. */
    fun place(subs: List<TSub>, spans: List<TSpan>): List<TSub> = spans.flatMap { TransSubs.cut(subs, it.fromMs, it.toMs, it.atMs) }.sortedBy { it.fromMs }
}

/** What YouTube said about the source video at [at]; numbers are -1 when it does not tell them. */
data class TMeta(
    val title: String, val channel: String, val channelUrl: String, val subs: Long, val views: Long, val likes: Long, val date: String,
    val durMs: Long, val langs: List<String>, val category: String, val tags: List<String>, val about: String, val at: Long
) {
    fun json(): String = JSONObject().put("title", title).put("channel", channel).put("channelUrl", channelUrl).put("subs", subs).put("views", views).put("likes", likes)
        .put("date", date).put("dur", durMs).put("langs", JSONArray(langs)).put("category", category).put("tags", JSONArray(tags)).put("about", about).put("at", at).toString()

    companion object {
        fun from(s: String): TMeta? = runCatching {
            val o = JSONObject(s)
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            TMeta(o.getString("title"), o.optString("channel"), o.optString("channelUrl"), o.optLong("subs", -1), o.optLong("views", -1), o.optLong("likes", -1), o.optString("date"),
                o.optLong("dur"), list("langs"), o.optString("category"), list("tags"), o.optString("about"), o.optLong("at"))
        }.getOrNull()

        /** "1 234 567": the exact number, unlike the short one on the screen. */
        fun exact(n: Long): String = n.toString().reversed().chunked(3).joinToString(" ").reversed()
    }
}

/** One line of the card about a video: [copy] is what a tap copies, [open] — a link that can be opened (""). */
data class TFact(val symbol: String, val name: String, val show: String, val copy: String = show, val open: String = "")

object TransFacts {
    /** The address of the video at the start of its piece. */
    fun link(vid: String, fromMs: Long): String = "https://www.youtube.com/watch?v=$vid" + if (fromMs >= 1000) "&t=${fromMs / 1000}s" else ""

    /** [lang] names a language by its code, [num] shortens a number. Unknown things are left out. */
    fun source(m: TMeta, vid: String, lang: (String) -> String, num: (Long) -> String): List<TFact> {
        fun count(symbol: String, name: String, n: Long) = if (n < 0) null else TFact(symbol, name, if (n < 1000) "$n" else num(n) + " (" + TMeta.exact(n) + ")", "$n")
        return listOfNotNull(
            TFact("movie", t("Название", "Title"), m.title),
            TFact("link", t("Ссылка", "Link"), link(vid, 0), open = link(vid, 0)),
            TFact("person", t("Канал", "Channel"), m.channel, open = m.channelUrl).takeIf { m.channel.isNotBlank() },
            TFact("link", t("Ссылка на канал", "Link to the channel"), m.channelUrl, open = m.channelUrl).takeIf { m.channelUrl.isNotBlank() },
            count("group", t("Подписчики канала", "Subscribers of the channel"), m.subs),
            count("visibility", t("Просмотры", "Views"), m.views),
            count("thumb_up", t("Лайки", "Likes"), m.likes),
            TFact("schedule", t("Дата выхода", "Published"), m.date).takeIf { m.date.isNotBlank() },
            TFact("timer", t("Длительность оригинала", "Length of the original"), StudioCuts.stamp(m.durMs)).takeIf { m.durMs > 0 },
            m.langs.joinToString(", ", transform = lang).takeIf { it.isNotBlank() }?.let { TFact("language", t("Язык оригинала", "Language of the original"), it) },
            TFact("folder", t("Категория", "Category"), m.category).takeIf { m.category.isNotBlank() },
            TFact("sell", t("Теги", "Tags"), m.tags.joinToString(", ")).takeIf { m.tags.isNotEmpty() }
        )
    }

    fun text(l: List<TFact>): String = l.joinToString("\n") { it.name + ": " + it.show }
}

/** A piece of a video to translate; the whole video when [toMs] is 0. */
data class TCut(val fromMs: Long, val toMs: Long, val title: String) {
    val lenMs get() = toMs - fromMs
}

object TransCuts {
    fun json(l: List<TCut>): String = JSONArray().apply { l.forEach { put(JSONArray().put(it.fromMs).put(it.toMs).put(it.title)) } }.toString()

    fun from(s: String): List<TCut> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { TCut(it.getLong(0), it.getLong(1), it.getString(2)) } }
    }.getOrDefault(emptyList())

    /** Topics that go one after another become one piece: no seam and no key frame twice. */
    fun joined(l: List<TCut>): List<TCut> {
        val out = ArrayList<TCut>()
        for (c in l.sortedBy { it.fromMs }) {
            val p = out.lastOrNull()
            if (p != null && c.fromMs <= p.toMs + 500) out[out.size - 1] = TCut(p.fromMs, maxOf(p.toMs, c.toMs), (p.title + " + " + c.title).take(200)) else out += c
        }
        return out
    }
}

/**
 * Cuts a piece out of an MP3 by its frames, without decoding: a voice of hours is cut in a moment and to the exact frame,
 * which a jump of the player does not promise. Pure logic over a file.
 */
object Mp3Cut {
    private val RATES = intArrayOf(44_100, 48_000, 32_000)
    private val V1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val V2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    /** Frames before the piece the decoder needs to start clean. */
    private const val WARM = 12

    private class Frame(val size: Int, val samples: Int, val rate: Int)

    private fun frame(h: Int): Frame? {
        if (h ushr 21 != 0x7FF) return null
        val ver = h ushr 19 and 3
        val bit = h ushr 12 and 15
        val sr = h ushr 10 and 3
        if (ver == 1 || h ushr 17 and 3 != 1 || bit == 0 || bit == 15 || sr == 3) return null
        val rate = RATES[sr] / when (ver) { 3 -> 1; 2 -> 2; else -> 4 }
        val samples = if (ver == 3) 1152 else 576
        return Frame(samples / 8 * (if (ver == 3) V1 else V2)[bit] * 1000 / rate + (h ushr 9 and 1), samples, rate)
    }

    /**
     * Writes [fromMs]..[toMs] of [src] into [dst]; returns how much of [dst] is before [fromMs], ms. Null when [src]
     * ends before the piece; throws when it is not a plain MP3.
     */
    fun cut(src: java.io.File, dst: java.io.File, fromMs: Long, toMs: Long): Long? {
        val buffered = java.io.BufferedInputStream(src.inputStream(), 1 shl 16)
        java.io.DataInputStream(buffered).use { inp ->
            require(src.length() > 100) { "not an MP3" }
            val head = ByteArray(10)
            buffered.mark(10)
            inp.readFully(head)
            if (String(head, 0, 3, Charsets.ISO_8859_1) == "ID3") {
                var left = (6..9).fold(0L) { a, i -> a shl 7 or (head[i].toLong() and 0x7F) }
                while (left > 0) { val n = inp.skip(left); require(n > 0) { "not an MP3" }; left -= n }
            } else buffered.reset()
            var h = inp.readInt()
            require(frame(h) != null) { "not an MP3" }
            var samples = 0L
            val warm = ArrayDeque<Pair<Long, ByteArray>>()
            var start = -1L
            var first = true
            var rate = 1
            dst.outputStream().buffered(1 shl 16).use { out ->
                while (true) {
                    val f = frame(h) ?: break
                    rate = f.rate
                    val b = ByteArray(f.size)
                    for (i in 0..3) b[i] = (h ushr (24 - 8 * i)).toByte()
                    try { inp.readFully(b, 4, f.size - 4) } catch (e: java.io.EOFException) { break }
                    // the first frame may be a table of the encoder, not sound
                    val info = first && String(b, 0, minOf(b.size, 64), Charsets.ISO_8859_1).let { "Xing" in it || "Info" in it }
                    first = false
                    if (!info) {
                        val at = samples * 1000 / f.rate
                        samples += f.samples
                        val end = samples * 1000 / f.rate
                        if (at >= toMs) break
                        if (end <= fromMs) {
                            warm += at to b
                            if (warm.size > WARM) warm.removeFirst()
                        } else {
                            if (start < 0) {
                                start = warm.firstOrNull()?.first ?: at
                                warm.forEach { out.write(it.second) }
                                warm.clear()
                            }
                            out.write(b)
                        }
                    }
                    h = try { inp.readInt() } catch (e: java.io.EOFException) { break }
                }
            }
            return if (start < 0) null else (fromMs - start).coerceAtLeast(0)
        }
    }
}
