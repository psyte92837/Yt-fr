/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Collects a project in the background: the channels of its sources, their videos and playlists, and the topics the
 * authors marked in the descriptions. Everything found is stored at once, so a stopped scan goes on from where it was.
 */
object TransScan {
    private const val PREFIX = "trans:"
    private val yt get() = ServiceList.YouTube

    fun running(project: Long): BgTasks.Task? = BgTasks.running().firstOrNull { it.key == PREFIX + project }

    private fun run(ctx: Context, project: Long, title: String, work: (BgTasks.Task, (String) -> Unit) -> String) {
        if (running(project) != null) return
        val app = ctx.applicationContext
        val key = PREFIX + project
        BgTasks.run(app, key, title, Intent(app, TransProjectActivity::class.java).putExtra("id", project), { task ->
            TransDb.log(title)
            work(task) { s -> BgTasks.progress(key, s) }
        }, { e -> if (e is CancellationException) log(t("Остановлено: ", "Stopped: ") + title) else log("$title: " + YtBlock.message(e), true) }) { s -> log("$title: $s") }
    }

    private fun log(s: String, bad: Boolean = false) = Lumen.async({ TransDb.log(s, bad = bad) }) { }

    /** Finds the videos of [sources]: up to [limit] newest ones each and the list of playlists; with [topics] reads their topics too. */
    fun videos(ctx: Context, project: Long, sources: List<TransDb.Source>, limit: Int, topics: Boolean) =
        run(ctx, project, t("Поиск видео", "Looking for videos")) { task, say ->
            val stop = Stop(task)
            val done = AtomicInteger()
            val found = AtomicInteger()
            Par.each(sources, cancel = stop.flag) { _, s ->
                stop.guard(s.name) {
                    val at = if (s.url.isEmpty()) find(s) else s
                    if (at != null) found.addAndGet(list(at, limit))
                }
                say(t("Источники", "Sources") + " ${done.incrementAndGet()}/${sources.size} · " + t("новых видео: ", "new videos: ") + found.get())
            }
            stop.check()
            var tail = ""
            if (topics) {
                val ids = sources.map { it.id }.toSet()
                tail = " · " + read(TransDb.videos(project).filter { it.source in ids && it.state in listOf(TransDb.V_NEW, TransDb.V_ERROR) }, stop, say)
            }
            t("источников ${done.get()}, новых видео ${found.get()}", "${done.get()} sources, ${found.get()} new videos") + tail + stop.errors()
        }

    /** Loads the videos of playlists and reads their topics. */
    fun plists(ctx: Context, project: Long, lists: List<TransDb.Plist>, limit: Int) = run(ctx, project, t("Плейлисты", "Playlists")) { task, say ->
        val stop = Stop(task)
        for ((i, p) in lists.withIndex()) {
            stop.guard(p.title) {
                say(t("Плейлисты", "Playlists") + " ${i + 1}/${lists.size}")
                Par.gate()
                TransDb.addVideos(project, p.source, YouTube.importList(p.url, limit, SearchFilters(), stop.flag), p.id)
            }
        }
        stop.check()
        val vids = lists.flatMap { TransDb.videos(project, plist = it.id) }.distinctBy { it.id }.filter { it.state in listOf(TransDb.V_NEW, TransDb.V_ERROR) }
        read(vids, stop, say) + stop.errors()
    }

    /** Reads the topics of [videos]. */
    fun topics(ctx: Context, project: Long, videos: List<TransDb.Vid>) = run(ctx, project, t("Темы видео", "Topics of videos")) { task, say ->
        val stop = Stop(task)
        read(videos, stop, say) + stop.errors()
    }

    /** Counts failures; when YouTube refuses everything there is no point to go on. */
    private class Stop(private val task: BgTasks.Task) {
        val flag = AtomicBoolean(false)
        private val bad = AtomicInteger()
        private val inRow = AtomicInteger()
        @Volatile private var last: Exception? = null

        fun guard(what: String, onError: () -> Unit = {}, f: () -> Unit) {
            try {
                NetWait.run({ task.cancelled || flag.get() }, { s -> BgTasks.progress(task.key, s) }, f)
                inRow.set(0)
            } catch (e: Exception) {
                if (e is CancellationException || e is InterruptedException || task.cancelled) throw e
                last = e
                bad.incrementAndGet()
                TransDb.log(what.take(100) + ": " + YtBlock.message(e), bad = true)
                onError()
                if (YtBlock.isBotCheck(e) && inRow.get() >= 2 || inRow.incrementAndGet() >= 12) flag.set(true)
            }
        }

        fun check() {
            if (task.cancelled) throw CancellationException()
            if (flag.get()) throw IllegalStateException(t("YouTube перестал отвечать, собранное сохранено. ", "YouTube stopped answering, what was collected is kept. ") + last?.let { YtBlock.message(it) }.orEmpty(), last)
        }

        fun errors() = if (bad.get() > 0) t(" · ошибок: ", " · errors: ") + bad.get() else ""
    }

    private fun found(q: String, what: String): List<InfoItem> {
        Par.gate()
        return try {
            val ex = yt.getSearchExtractor(yt.searchQHFactory.fromQuery(q, listOf(what), ""))
            ex.fetchPage()
            ex.initialPage.items
        } catch (e: SearchExtractor.NothingFoundException) {
            emptyList()
        }
    }

    /** Channels that may be [name]: found by the name itself and by their videos. */
    fun candidates(name: String): List<NameMatch.Cand> {
        val chans = found(name, "channels").filterIsInstance<ChannelInfoItem>()
        val vids = found(name, "videos").filterIsInstance<StreamInfoItem>().filter { !it.uploaderUrl.isNullOrEmpty() }.groupBy { it.uploaderUrl }
        fun views(u: String) = vids[u].orEmpty().sumOf { maxOf(0L, it.viewCount) }
        return chans.map { NameMatch.Cand(it.url, it.name.orEmpty(), it.subscriberCount, vids[it.url]?.size ?: 0, views(it.url)) } +
            vids.filterKeys { u -> chans.none { it.url == u } }.map { (u, l) -> NameMatch.Cand(u, l[0].uploaderName.orEmpty(), -1, l.size, views(u)) }
    }

    /** Looks for the channel by the name of the source; null when there is nothing like it. */
    private fun find(s: TransDb.Source): TransDb.Source? {
        val got = try {
            NameMatch.pick(s.name, candidates(s.name))
        } catch (e: ExtractionException) {
            TransDb.setSource(s.id, "", TransDb.S_ERROR, "")
            throw e
        }
        if (got == null) {
            TransDb.setSource(s.id, "", TransDb.S_NONE, "")
            TransDb.log(s.name + ": " + t("канал не найден", "no channel found"), bad = true)
            return null
        }
        val (best, sure) = got
        val state = if (sure) TransDb.S_FOUND else TransDb.S_UNSURE
        TransDb.setSource(s.id, best.url, state, best.name)
        if (!sure) TransDb.log(s.name + ": " + t("похожий канал «${best.name}», проверьте", "a similar channel \"${best.name}\", check it"))
        return s.copy(url = best.url, state = state)
    }

    /** Stores the videos (and playlists) of a source; returns how many are new. */
    private fun list(s: TransDb.Source, limit: Int): Int {
        val link = YtLink.classify(s.url)
        Par.gate()
        if (link.type == "video") {
            val i = StreamInfo.getInfo(yt, link.url)
            val n = TransDb.addVideos(s.project, s.id, listOf(Video(id = i.id, url = link.url, title = i.name.orEmpty(), channel = i.uploaderName.orEmpty(), duration = i.duration)))
            return n
        }
        val n = TransDb.addVideos(s.project, s.id, YouTube.importList(s.url, limit, SearchFilters()))
        if (link.type != "playlist") runCatching {
            Par.gate()
            val tab = ChannelInfo.getInfo(yt, s.url).tabs.firstOrNull { it.contentFilters.contains(ChannelTabs.PLAYLISTS) } ?: return n
            TransDb.addPlists(s.id, ChannelTabInfo.getInfo(yt, tab).relatedItems.filterIsInstance<PlaylistInfoItem>().map { PlaylistRef(it.name.orEmpty(), it.url, it.streamCount) })
        }.onFailure { if (it is CancellationException) throw it else TransDb.log(s.name + ": " + t("плейлисты: ", "playlists: ") + it.message, bad = true) }
        return n
    }

    private fun read(videos: List<TransDb.Vid>, stop: Stop, say: (String) -> Unit): String {
        val done = AtomicInteger()
        val topics = AtomicInteger()
        val with = AtomicInteger()
        Par.each(videos, cancel = stop.flag) { _, v ->
            stop.guard(v.title, { TransDb.videoFailed(v.id) }) {
                Par.gate()
                val i = StreamInfo.getInfo(yt, v.url)
                val dur = i.duration * 1000L
                var l = Timecodes.parse(i.description?.content.orEmpty(), dur)
                val auto = l.isEmpty()
                if (auto) l = segments(i, dur)
                TransDb.setTopics(v.id, l, auto, dur, i.uploaderName.orEmpty())
                if (l.isNotEmpty()) with.incrementAndGet()
                topics.addAndGet(l.size)
            }
            say(t("Темы видео", "Topics of videos") + " ${done.incrementAndGet()}/${videos.size} · " + t("тем: ", "topics: ") + topics.get())
        }
        stop.check()
        return t("видео с темами ${with.get()} из ${videos.size}, тем ${topics.get()}", "${with.get()} of ${videos.size} videos have topics, ${topics.get()} topics")
    }

    /** Chapters of YouTube: for a video without a list in the description. */
    private fun segments(i: StreamInfo, durMs: Long): List<TTopic> {
        val s = i.streamSegments.orEmpty().filter { !it.title.isNullOrBlank() }.map { it.startTimeSeconds * 1000L to it.title!!.trim() }.sortedBy { it.first }
        return s.mapIndexed { k, (from, name) -> TTopic(from, s.getOrNull(k + 1)?.first ?: maxOf(durMs, from + 1000), name) }.filter { it.toMs > it.fromMs }
    }
}
