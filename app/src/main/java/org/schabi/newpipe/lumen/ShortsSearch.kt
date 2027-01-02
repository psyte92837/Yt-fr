/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import com.grack.nanojson.JsonWriter
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** Cards of Shorts in an answer of YouTube's search, wherever they lie in it (pure). */
object ShortsCards {
    data class Card(val id: String, val title: String, val views: Long)

    /** Every object under one of [keys], in the order of the page. */
    fun all(o: Any?, keys: Set<String>, out: MutableList<Pair<String, Map<*, *>>> = ArrayList()): List<Pair<String, Map<*, *>>> {
        when (o) {
            is Map<*, *> -> for ((k, v) in o) if (k in keys && v is Map<*, *>) out += (k as String) to v else all(v, keys, out)
            is List<*> -> o.forEach { all(it, keys, out) }
        }
        return out
    }

    private fun at(o: Any?, vararg path: String): Any? = path.fold(o) { x, k -> (x as? Map<*, *>)?.get(k) }

    private fun words(o: Any?): String = when (o) {
        is String -> o
        is Map<*, *> -> (o["content"] ?: o["simpleText"])?.toString() ?: (o["runs"] as? List<*>).orEmpty().joinToString("") { at(it, "text")?.toString().orEmpty() }
        else -> ""
    }

    /** Title out of the text for screen readers: "Title, 6.8 million views - play Short". */
    private fun spoken(s: String) = s.replace(Regex(""",\s*(\d[\d.,]*(\s+\p{L}+)?|No)\s+views?\s+-\s+play Short$""", RegexOption.IGNORE_CASE), "").trim()

    fun cards(answer: Any?): List<Card> = all(answer, setOf("shortsLockupViewModel", "reelItemRenderer", "videoRenderer")).mapNotNull { (k, o) ->
        when (k) {
            "shortsLockupViewModel" -> {
                val id = at(o, "onTap", "innertubeCommand", "reelWatchEndpoint", "videoId") ?: at(o, "inlinePlayerData", "onVisible", "innertubeCommand", "watchEndpoint", "videoId")
                    ?: o["entityId"]?.toString()?.takeIf { it.startsWith("shorts-shelf-item-") }?.removePrefix("shorts-shelf-item-")
                val seen = words(at(o, "overlayMetadata", "secondaryText")).ifBlank {
                    // cards of a sound's page
                    val parts = at(o, "overlayMetadata", "secondRow", "metadataParts") as? List<*>
                    parts.orEmpty().joinToString(" ") { words(at(it, "text")) }
                }
                Card(id?.toString() ?: return@mapNotNull null, words(at(o, "overlayMetadata", "primaryText")).ifBlank { spoken(o["accessibilityText"]?.toString().orEmpty()) }, views(seen))
            }
            "reelItemRenderer" -> Card(o["videoId"]?.toString() ?: return@mapNotNull null, words(o["headline"]), views(words(o["viewCountText"])))
            // an ordinary card counts only when it opens the Shorts player
            else -> if (at(o, "navigationEndpoint", "reelWatchEndpoint") == null) null else Card(o["videoId"]?.toString() ?: return@mapNotNull null, words(o["title"]), views(words(o["shortViewCountText"])))
        }
    }.filter { it.id.length == 11 }.distinctBy { it.id }

    /** Token of the next page: the last one, the earlier ones belong to shelves. */
    fun next(answer: Any?): String? = all(answer, setOf("continuationItemRenderer", "continuationItemViewModel"))
        .mapNotNull { (_, o) -> all(o, setOf("continuationCommand")).firstNotNullOfOrNull { it.second["token"]?.toString() } }.lastOrNull()

    /** "1.2M views", "1,2 млн просмотров", "12 345 views"; −1 — cannot tell. */
    fun views(s: String): Long {
        val m = Regex("""(\d[\d\s.,\u00a0\u202f]*)\s*(\p{L}*)""").find(s) ?: return -1
        val unit = m.groupValues[2].lowercase()
        val by = when {
            unit == "k" || unit.startsWith("тыс") || unit == "thousand" -> 1_000.0
            unit == "m" || unit.startsWith("млн") || unit == "million" -> 1_000_000.0
            unit == "b" || unit.startsWith("млрд") || unit == "billion" -> 1_000_000_000.0
            else -> return m.groupValues[1].filter { it.isDigit() }.toLongOrNull() ?: -1
        }
        return m.groupValues[1].filterNot { it.isWhitespace() }.trimEnd('.', ',').replace(',', '.').toDoubleOrNull()?.let { Math.round(it * by) } ?: -1
    }

    /** What an answer without Shorts consists of, for the log. */
    fun kinds(o: Any?, out: MutableMap<String, Int> = LinkedHashMap()): Map<String, Int> {
        when (o) {
            is Map<*, *> -> for ((k, v) in o) { if (k is String && (k.endsWith("Renderer") || k.endsWith("ViewModel"))) out[k] = (out[k] ?: 0) + 1; kinds(v, out) }
            is List<*> -> o.forEach { kinds(it, out) }
        }
        return out
    }
}

/**
 * Search of Shorts. NewPipe's search reads only videos, channels and playlists and passes the cards of Shorts over, so
 * YouTube is asked here directly, with the network code of the same extractor.
 */
object ShortsSearch {
    /** The "Shorts" type of YouTube's search filters. */
    private const val ONLY_SHORTS = "EgIQCQ%3D%3D"
    private const val PAGES = 12

    /** One way to ask: with the filter or among everything, with the date operator or without it. */
    private data class Way(val filter: Boolean, val dated: Boolean)

    private fun ask(put: Map<String, String>, country: String): Any? {
        Par.gate()
        val yt = ServiceList.YouTube
        val b = YoutubeParsingHelper.prepareDesktopJsonBuilder(yt.localization, if (country.isBlank()) yt.contentCountry else ContentCountry(country))
        put.forEach { (k, v) -> b.value(k, v) }
        return YoutubeParsingHelper.getJsonPostResponse("search", JsonWriter.string(b.done()).toByteArray(), yt.localization)
    }

    /** Shorts for [queries], those that [ok] takes; their length, date and channel are not in the cards. */
    fun search(queries: List<String>, f: SearchFilters, cancel: AtomicBoolean, ok: (Video) -> Boolean, onProgress: (Int, String) -> Unit): List<Video> {
        val out = LinkedHashMap<String, Video>()
        val per = maxOf(10, f.limit / maxOf(1, queries.size) + 5)
        var ways = listOf(Way(true, true), Way(true, false), Way(false, false)).let { l -> if (f.period == "any") l.filterNot { it.dated } else l }
        for (q in queries) {
            if (cancel.get() || out.size >= f.limit) break
            for (w in ways) {
                var seen = 0
                try {
                    val text = if (w.dated) YouTube.dated(q, f) else q
                    var o = ask(if (w.filter) mapOf("query" to text, "params" to ONLY_SHORTS) else mapOf("query" to text), f.country)
                    var taken = 0
                    var pages = 1
                    while (true) {
                        val l = ShortsCards.cards(o)
                        seen += l.size
                        for (c in l) {
                            val v = Video(c.id, "https://www.youtube.com/shorts/${c.id}", c.title, views = c.views, isShort = true, query = q)
                            if (c.id !in out && ok(v)) { out[c.id] = v; taken++ }
                        }
                        onProgress(out.size, q)
                        if (pages == 1 && l.isEmpty()) RemakeLog.w("", "shorts: nothing for \"$text\" filter=${w.filter}: ${ShortsCards.kinds(o).entries.joinToString { it.key + "×" + it.value }.take(600)}")
                        val next = ShortsCards.next(o)
                        if (cancel.get() || seen == 0 || taken >= per || out.size >= f.limit || next == null || pages >= PAGES) break
                        o = ask(mapOf("continuation" to next), f.country)
                        pages++
                    }
                    RemakeLog.i("", "shorts \"$text\" filter=${w.filter}: $seen cards on $pages pages, $taken new")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    RemakeLog.w("", "shorts \"$q\" filter=${w.filter}: ${e.javaClass.simpleName}: ${e.message}")
                }
                // what has worked is asked first for the other queries
                if (seen > 0) { ways = listOf(w) + (ways - w); break }
            }
        }
        return out.values.toList()
    }
}
