/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import com.grack.nanojson.JsonWriter
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** The pages of a channel in an English answer of YouTube (pure). */
object FeedCards {
    private fun at(o: Any?, vararg path: String): Any? = path.fold(o) { x, k -> (x as? Map<*, *>)?.get(k) }

    /** Ordinary videos; the cards of Shorts are read by [ShortsCards]. */
    fun videos(answer: Any?): List<Video> = ShortsCards.all(answer, setOf("lockupViewModel")).mapNotNull { (_, o) ->
        val id = o["contentId"]?.toString()?.takeIf { it.length == 11 } ?: return@mapNotNull null
        val meta = at(o, "metadata", "lockupMetadataViewModel")
        val rows = at(meta, "metadata", "contentMetadataViewModel", "metadataRows") as? List<*>
        val parts = rows.orEmpty().flatMap { (at(it, "metadataParts") as? List<*>).orEmpty() }.map { at(it, "text", "content")?.toString().orEmpty() }
        val length = ShortsCards.all(at(o, "contentImage"), setOf("thumbnailBadgeViewModel")).firstNotNullOfOrNull { (_, b) -> seconds(b["text"]?.toString().orEmpty()) }
        Video(id, "https://www.youtube.com/watch?v=$id", at(meta, "title", "content")?.toString().orEmpty(), views = parts.firstOrNull { it.contains(" view") }?.let { ShortsCards.views(it) } ?: -1, duration = length ?: -1)
    }.distinctBy { it.id }

    /** "8:08", "1:02:03". */
    fun seconds(s: String): Long? = s.trim().takeIf { Regex("""\d{1,3}(:\d\d){1,2}""").matches(it) }?.split(':')?.fold(0L) { a, x -> a * 60 + x.toLong() }

    /** Token of the "Popular" order, null when the channel has none (few videos). */
    fun popular(answer: Any?): String? = ShortsCards.all(answer, setOf("chipViewModel")).firstOrNull { it.second["text"]?.toString().equals("Popular", true) }
        ?.let { (_, o) -> ShortsCards.all(o, setOf("continuationCommand")).firstNotNullOfOrNull { it.second["token"]?.toString() } }
}

/** How many comments a video has: the answer of YouTube tells it in the header of the comments, rounded from a thousand up. */
object TalkCount {
    /** 0 — no comments or they are off (pure). */
    fun parse(answer: Any?): Long {
        val p = ShortsCards.all(answer, setOf("engagementPanelSectionListRenderer")).map { it.second }.firstOrNull { it["panelIdentifier"]?.toString().orEmpty().contains("comments-section") } ?: return 0
        val info = ShortsCards.all(p, setOf("engagementPanelTitleHeaderRenderer")).firstOrNull()?.second?.get("contextualInfo") as? Map<*, *> ?: return 0
        val s = info["simpleText"]?.toString() ?: (info["runs"] as? List<*>).orEmpty().joinToString("") { (it as? Map<*, *>)?.get("text")?.toString().orEmpty() }
        return maxOf(0, ShortsCards.views(s))
    }

    /** One short request; an error is thrown. */
    fun get(vid: String): Long {
        Par.gate()
        val o = ListFeed.ask("next", mapOf("videoId" to vid))
        // an answer without the page itself is not "no comments"
        if (ShortsCards.all(o, setOf("twoColumnWatchNextResults")).isEmpty()) error("no page of $vid")
        return parse(o)
    }

    /** Comments for a thousand views; a few comments under a video hardly seen do not make it a hot one. */
    fun rate(comments: Long, views: Long): Double = if (comments < 0) -1.0 else comments * 1000.0 / (maxOf(0, views) + 5_000)
}

/**
 * A channel or a playlist read page by page. The lists of a channel come from YouTube itself in the order asked for ([top] — the most
 * popular first) and with views, which the extractor does not give for Shorts. Not for the main thread, one reader at a time.
 */
class ListFeed(val url: String, private val shorts: Boolean, private val top: Boolean) {
    companion object {
        private const val SHORTS = "EgZzaG9ydHPyBgUKA5oBAA%3D%3D"
        private const val VIDEOS = "EgZ2aWRlb3PyBgQKAjoA"
        fun isPlaylist(url: String) = url.contains("list=")
        // the order is found by its English name
        private val EN = Localization("en", "US")

        internal fun ask(what: String, put: Map<String, String>): Any? {
            val b = YoutubeParsingHelper.prepareDesktopJsonBuilder(EN, ContentCountry("US"))
            put.forEach { (k, v) -> b.value(k, v) }
            return YoutubeParsingHelper.getJsonPostResponse(what, JsonWriter.string(b.done()).toByteArray(), EN)
        }
    }

    val playlist = isPlaylist(url)
    var title = ""
        private set
    var ended = false
        private set
    /** The pages really go from the most viewed down. */
    var popular = false
        private set
    private var started = false
    private var token: String? = null
    private var page: Page? = null
    private val seen = HashSet<String>()

    /** The next page; an error leaves the place where it was, so the same page can be asked for again. */
    fun next(): List<Video> {
        if (ended) return emptyList()
        Par.gate()
        val l = if (playlist) list() else channel()
        started = true
        return l.filter { seen.add(it.id) }
    }

    private fun list(): List<Video> {
        val yt = ServiceList.YouTube
        val items = if (!started) PlaylistInfo.getInfo(yt, url).let { title = it.name.orEmpty(); page = it.nextPage; it.relatedItems }
        else PlaylistInfo.getMoreItems(yt, url, page).let { m -> page = if (m.hasNextPage()) m.nextPage else null; m.items }
        val l = items.filterIsInstance<StreamInfoItem>().mapNotNull { YouTube.toVideo(it, "playlist") }
        // a mix has no end and begins to repeat itself
        ended = page == null || l.isNotEmpty() && l.all { it.id in seen }
        return l
    }

    private fun channel(): List<Video> {
        var o: Any?
        if (!started) {
            o = ask("browse", mapOf("browseId" to id(), "params" to if (shorts) SHORTS else VIDEOS))
            title = ShortsCards.all(o, setOf("channelMetadataRenderer")).firstOrNull()?.second?.get("title")?.toString().orEmpty()
            if (top) FeedCards.popular(o)?.let { t -> Par.gate(); o = ask("browse", mapOf("continuation" to t)); popular = true }
        } else o = ask("browse", mapOf("continuation" to token!!))
        val l = if (shorts) ShortsCards.cards(o).map { Video(it.id, "https://www.youtube.com/shorts/${it.id}", it.title, channel = title, views = it.views, isShort = true) }
        else FeedCards.videos(o).map { it.copy(channel = title) }
        // the page of a channel has other lists with their own next pages
        token = ShortsCards.next(ShortsCards.all(o, setOf("richGridRenderer")).firstOrNull()?.second ?: o)
        ended = token == null || l.isEmpty()
        return l
    }

    private fun id(): String {
        Regex("""/channel/(UC[A-Za-z0-9_-]{22})""").find(url)?.let { return it.groupValues[1] }
        val o = ask("navigation/resolve_url", mapOf("url" to url))
        return ShortsCards.all(o, setOf("browseEndpoint")).firstNotNullOfOrNull { (_, b) -> b["browseId"]?.toString()?.takeIf { it.startsWith("UC") } } ?: error(t("Канал не найден: ", "No channel found: ") + url)
    }
}
