/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.util.concurrent.CancellationException

/** Songs of YouTube for [musicPicker]: by a link, by name or from the Shorts chart. Lumen Studio has a stub with the same names. */
object MusicWeb {
    const val FULL = true
    private const val MAX_MS = 10 * 60_000L

    class Song(val url: String, val title: String, val artist: String, val sec: Long)

    fun message(e: Throwable): String = YtBlock.message(e)

    private fun info(url: String) = StreamInfo.getInfo(ServiceList.YouTube, url)

    /** Link of the sound alone, to play at once. */
    fun stream(url: String): String = info(url).let { i ->
        (BiteLoad.pickAudio(i.audioStreams, small = true)?.content ?: BiteLoad.pickMuxed(i.videoStreams)?.content) ?: error(t("YouTube не отдал звук этого видео", "YouTube gives no sound for this video"))
    }

    fun find(s: String): List<Song> {
        YtLink.extractUrl(s)?.let { u -> return info(u).let { listOf(Song(u, it.name.orEmpty(), it.uploaderName.orEmpty().removeSuffix(" - Topic"), it.duration)) } }
        return YouTube.search(listOf(s), SearchFilters(limit = 15)).map { Song(it.url, it.title, it.channel.removeSuffix(" - Topic"), it.duration) }
    }

    /** The chart last chosen on its screen, today's copy when there is one. */
    fun chart(): Pair<String, List<Song>> {
        val weekly = Lumen.prefs.getBoolean("charts_weekly", false)
        val place = Lumen.prefs.getString("charts_place", "").orEmpty().ifEmpty { ShortsChart.GLOBAL }
        val old = ShortsCharts.saved(place, weekly)
        val s = old?.takeIf { System.currentTimeMillis() - it.at < ShortsCharts.FRESH_MS }
            ?: try { ShortsCharts.load(place, weekly) } catch (e: java.io.IOException) { old ?: throw e }
        return ShortsChart.label(place, t("ru", "en"), t("🌍 Весь мир", "🌍 Whole world")) + " · " + (if (weekly) t("за неделю", "weekly") else t("за день", "daily")) to
            s.tracks.map { Song(it.url, it.title, it.artist, it.durSec) }
    }

    /** The sound of a song (its first 10 minutes at most) into the library; worker thread of a task. */
    fun load(s: Song, say: (String) -> Unit): MusicLib.Track = try {
        StudioCutsLoad.patient(s.url, ::stopped, say) { n -> once(s, n, say) }
    } catch (e: Exception) {
        if (e is CancellationException || !Remake.loadAgain(e.message)) throw e
        throw IllegalStateException(t("YouTube не отдал эту песню (${e.message}). Попробуйте позже или возьмите другую запись этой песни из поиска.",
            "YouTube did not give this song (${e.message}). Try later or take another upload of it from the search."), e)
    }

    private fun stopped(): Boolean {
        BgTasks.checkpoint()
        return false
    }

    private fun once(s: Song, attempt: Int, say: (String) -> Unit): MusicLib.Track {
        val ms = StudioCutsLoad.durationMs(s.url)
        if (ms <= 0) error(t("У этого видео нет длины: прямой эфир не подходит", "This video has no length: a live stream does not fit"))
        val dir = File(Lumen.app.cacheDir, "music_web").apply { deleteRecursively(); mkdirs() }
        try {
            val r = BiteLoad.bite(s.url, 0, minOf(ms, MAX_MS), true, 0, Bite.AUDIO_BEST, dir, ::stopped, spare = attempt > 0, progress = say)
            return MusicLib.add(r.file, s.title.ifBlank { r.title } + if (s.artist.isNotBlank() && !s.title.contains(s.artist, true)) " — " + s.artist else "", web = true)
        } finally {
            dir.deleteRecursively()
        }
    }
}
